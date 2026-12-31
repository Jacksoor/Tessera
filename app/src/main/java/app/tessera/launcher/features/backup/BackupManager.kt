package app.tessera.launcher.features.backup

import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.net.Uri
import android.provider.DocumentsContract
import app.tessera.launcher.data.apps.AppKey
import kotlinx.coroutines.NonCancellable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import androidx.room.withTransaction
import app.tessera.launcher.BuildConfig
import app.tessera.launcher.data.db.AppOverrideEntity
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.data.db.FolderEntity
import app.tessera.launcher.data.db.FolderShape
import app.tessera.launcher.data.db.FolderSlotEntity
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.data.db.ItemType
import app.tessera.launcher.data.db.ScreenEntity
import app.tessera.launcher.data.db.TabMembershipEntity
import app.tessera.launcher.features.widgets.WidgetScales
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.logic.backup.AppId
import app.tessera.logic.backup.AppRef
import app.tessera.logic.backup.BackupApp
import app.tessera.logic.backup.BackupArchive
import app.tessera.logic.backup.BackupContent
import app.tessera.logic.backup.BackupFile
import app.tessera.logic.backup.BackupFolder
import app.tessera.logic.backup.BackupFolderSlot
import app.tessera.logic.backup.BackupImport
import app.tessera.logic.backup.BackupItem
import app.tessera.logic.backup.BackupManifest
import app.tessera.logic.backup.BackupPage
import app.tessera.logic.backup.BackupSettings
import app.tessera.logic.backup.BackupSummary
import app.tessera.logic.backup.BackupTab
import app.tessera.logic.backup.BackupTabApp
import app.tessera.logic.backup.BackupWidget
import app.tessera.logic.backup.ImportPlan
import app.tessera.logic.backup.ItemKind
import app.tessera.logic.backup.Resolution
import app.tessera.logic.folder.Cell
import app.tessera.logic.folder.FolderLattice
import app.tessera.logic.icons.CustomIconRefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/** A backup read from a file, mapped onto this phone, before anything is written. */
class BackupPreview(
    val archive: BackupArchive,
    val plan: ImportPlan,
    val summary: BackupSummary,
    /** Names for [ImportPlan.missing] (the backup's custom name, else the package). */
    val missingNames: List<String>,
)

/** What an import did. [widgetsToAdd]: widgets that wait as "Tap to add" placeholders. */
data class BackupImportResult(val pages: Int, val items: Int, val folders: Int, val tabs: Int, val widgetsToAdd: Int)

data class BackupExportResult(val summary: BackupSummary, val unreadableIcons: Int)

/**
 * Tessera's own backup (Settings › Backup): export everything to one file, import it again.
 * The file format and the import decisions live in :logic ([BackupFile], [BackupImport]); here the
 * Android parts: Room, DataStore, custom icon files, widget bindings, resolving apps and profiles.
 */
class BackupManager(private val context: Context) {
    private val graph = context.graph
    private val db = graph.db
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)
    private val me: UserHandle = Process.myUserHandle()
    private val mainSerial by lazy { userManager.getSerialNumberForUser(me) }

    // ------------------------------------------------------------------ export

    suspend fun export(uri: Uri): BackupExportResult = withContext(Dispatchers.IO) {
        try {
            val (archive, unreadable) = build()
            val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("cannot open the file for writing")
            out.use { BackupFile.write(archive, it) }
            BackupExportResult(BackupSummary.of(archive.content), unreadable)
        } catch (t: Throwable) {
            // don't leave a cut-off file behind where the user chose to save it
            withContext(NonCancellable) { runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) } }
            throw t
        }
    }

    private fun ref(componentKey: String, serial: Long) = AppRef(componentKey, serial, work = isWork(serial))

    /** A profile other than the main one (a profile that's gone counts as work if it wasn't the main serial). */
    private fun isWork(serial: Long): Boolean = userManager.getUserForSerialNumber(serial)?.let { it != me } ?: (serial != mainSerial)

    private suspend fun build(): Pair<BackupArchive, Int> {
        val prefs = graph.settings.raw.first().asMap().mapKeys { it.key.name }
        val screens = db.screens().getAll()
        val items = db.homeItems().getAll()
        val folderEntities = db.folders().observeAll().first().associateBy { it.id }
        val slots = db.folders().getAllSlots().groupBy { it.folderId }
        val tabs = db.tabs().getTabs()
        val members = db.tabs().getAllMembership().groupBy { it.tabId }
        val overrides = db.overrides().observeAll().first()
        val hiddenFromAll = prefs[BackupSettings.TABS_HIDDEN_FROM_ALL].toString().split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

        val folders = ArrayList<BackupFolder>()
        val folderIndex = HashMap<Long, Int>()
        fun folder(id: Long): Int? = folderIndex[id] ?: folderEntities[id]?.let { f ->
            val own = slots[f.id].orEmpty()
            val cells: Map<FolderSlotEntity, Cell> =
                if (own.all { FolderLattice.isLattice(it.slotIndex) }) own.associateWith { FolderLattice.decode(it.slotIndex) }
                else FolderLattice.convertLegacy(own.associateWith { it.slotIndex }, wasSquare = f.shape == FolderShape.SQUARE)
            folders += BackupFolder(
                name = f.name, shape = f.shape.name, previewCount = f.previewCount, previewLayout = f.previewLayout,
                previewWindowX = f.previewWindowX, previewWindowY = f.previewWindowY,
                slots = own.sortedBy { it.slotIndex }.map { s ->
                    val c = cells.getValue(s)
                    BackupFolderSlot(c.x, c.y, if (s.type == ItemType.SHORTCUT) ItemKind.SHORTCUT else ItemKind.APP, ref(s.componentKey, s.userSerial), s.shortcutId)
                },
            )
            (folders.size - 1).also { folderIndex[id] = it }
        }

        fun scaleOf(item: HomeItemEntity): Float? {
            val key = item.appWidgetId?.let { WidgetScales.keyName(it) } ?: WidgetScales.itemKeyName(item.id)
            return (prefs[key] as? String)?.toFloatOrNull()
        }

        fun item(i: HomeItemEntity): BackupItem? {
            val base = BackupItem(type = ItemKind.APP, x = i.cellX, y = i.cellY, spanX = i.spanX, spanY = i.spanY)
            return when (i.type) {
                ItemType.APP -> i.componentKey?.let { base.copy(app = ref(it, i.userSerial)) }
                ItemType.FOLDER -> i.folderId?.let(::folder)?.let { base.copy(type = ItemKind.FOLDER, folder = it) }
                ItemType.WIDGET -> i.widgetProvider?.let {
                    // a bound widget knows its profile (items added in the launcher don't store it)
                    val serial = i.appWidgetId?.let { id -> graph.widgets.info(id)?.profile?.let(userManager::getSerialNumberForUser) } ?: i.userSerial
                    base.copy(type = ItemKind.WIDGET, widget = BackupWidget(it, serial, isWork(serial), i.widgetPaddingDp, scaleOf(i)))
                }
                ItemType.SHORTCUT -> if (i.componentKey == null || i.shortcutId == null) null else base.copy(
                    type = ItemKind.SHORTCUT, app = ref(i.componentKey, i.userSerial),
                    shortcutId = i.shortcutId, shortcutPackage = i.shortcutPackage ?: i.componentKey.substringBefore('/'), label = i.label,
                )
            }
        }

        val pages = screens.map { s ->
            BackupPage(s.rows, s.cols, items.filter { it.container == s.id }.sortedWith(compareBy({ it.cellY }, { it.cellX })).mapNotNull(::item))
        }
        val dock = items.filter { it.container == HomeItemEntity.CONTAINER_DOCK }.sortedBy { it.cellX }.mapNotNull(::item)
        val homeId = (prefs[BackupSettings.HOME_SCREEN_ID] as? String)?.toLongOrNull()

        val icons = LinkedHashMap<String, ByteArray>()
        var unreadable = 0
        val apps = overrides.mapNotNull { o ->
            val icon = o.customIconUri?.let { refStr ->
                val bytes = runCatching { graph.customIcons.open(refStr)?.use { it.readBytes() } }.getOrNull()
                if (bytes == null) { unreadable++; null }
                else BackupFile.iconEntry(icons.size).also { icons[it] = bytes }
            }
            BackupApp(ref(o.componentKey, o.userSerial), o.customLabel, icon, o.hidden, o.themeParams)
                .takeIf { it.label != null || it.icon != null || it.hidden || it.themeParams != null }
        }.sortedWith(compareBy({ it.app.component }, { it.app.user }))

        val content = BackupContent(
            pages = pages,
            homePage = homeId?.let { id -> screens.indexOfFirst { it.id == id } }?.takeIf { it >= 0 },
            dock = dock,
            folders = folders,
            tabs = tabs.map { t ->
                BackupTab(
                    name = t.name, sensitive = t.sensitive, gesture = t.gesture, icon = t.icon, hiddenFromAll = t.id in hiddenFromAll,
                    apps = members[t.id].orEmpty().sortedWith(compareBy({ it.position ?: Int.MAX_VALUE }, { it.componentKey }))
                        .map { BackupTabApp(ref(it.componentKey, it.userSerial), it.position) },
                )
            },
            apps = apps,
            settings = BackupSettings.export(prefs),
            iconBiasExcluded = graph.icons.biasExcluded().sorted(),
        )
        val manifest = BackupManifest(
            format = BackupFile.FORMAT,
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE.toLong(),
            createdAt = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString(),
            dbSchemaVersion = db.openHelper.readableDatabase.version,
        )
        return BackupArchive(manifest, content, icons) to unreadable
    }

    // ------------------------------------------------------------------ reading

    /** Throws [app.tessera.logic.backup.BackupException] for files that can't be imported. */
    suspend fun read(uri: Uri): BackupPreview = withContext(Dispatchers.IO) {
        val archive = context.contentResolver.openInputStream(uri)?.use { BackupFile.read(it) }
            ?: error("cannot open the file")
        resolved.clear()
        val plan = BackupImport.plan(archive.content, ::resolve, ::profileSerial)
        val names = archive.content.apps.associate { it.app.component to it.label }
        val missingNames = plan.missing.map { c -> names[c] ?: c.substringBefore('/') }.distinct()
        BackupPreview(archive, plan, BackupSummary.of(archive.content), missingNames)
    }

    private fun workSerial(): Long? =
        userManager.userProfiles.firstOrNull { it != me }?.let { userManager.getSerialNumberForUser(it) }

    /** This phone's profile for one of the backup: main → main; work → its work profile (or none). */
    private fun profileSerial(@Suppress("UNUSED_PARAMETER") user: Long, work: Boolean): Long? = if (work) workSerial() else mainSerial

    private val resolved = HashMap<Pair<String, Long>, List<String>?>()

    private fun resolve(ref: AppRef): Resolution {
        val serial = profileSerial(ref.user, ref.work) ?: return Resolution.NoProfile
        val user = userManager.getUserForSerialNumber(serial) ?: return Resolution.NoProfile
        // a paused work profile lists no apps: keep its entries as they are
        if (user != me && runCatching { userManager.isQuietModeEnabled(user) }.getOrDefault(false)) {
            return Resolution.Installed(AppId(ref.component, serial))
        }
        val activities = resolved.getOrPut(ref.packageName to serial) {
            runCatching { launcherApps.getActivityList(ref.packageName, user) }.getOrNull()?.map { it.componentName.flattenToString() }
        }.orEmpty()
        if (activities.isEmpty()) return Resolution.NotInstalled(AppId(ref.component, serial))
        return Resolution.Installed(AppId(activities.firstOrNull { it == ref.component } ?: activities.first(), serial))
    }

    // ------------------------------------------------------------------ writing

    /**
     * Replaces the layout, tabs, per-app choices and settings with the backup's.
     *
     * Before the database transaction: icon files are written and widgets bound; if anything up to
     * the end of the transaction fails, those are removed again and nothing has changed. After the
     * commit nothing is rolled back: the settings and clean-up steps run to their end even when the
     * caller is cancelled, each on its own, so a failure there can't undo the restored layout.
     * Callers run this in the app scope, so leaving the screen doesn't stop it halfway.
     */
    suspend fun apply(preview: BackupPreview): BackupImportResult = withContext(Dispatchers.IO) {
        // map again: apps may have been installed or removed since the preview
        resolved.clear()
        val content = preview.archive.content
        val plan = BackupImport.plan(content, ::resolve, ::profileSerial)
        val iconDir = graph.customIcons.dir
        val newIconFiles = ArrayList<File>()
        val boundIds = ArrayList<Int>()
        val iconRefs = HashMap<AppId, String>()
        val widgetIds = java.util.IdentityHashMap<ImportPlan.Item, Int>()

        val oldWidgetIds = ArrayList<Int>()
        val screenIds = ArrayList<Long>()
        val tabIds = ArrayList<Long>()
        val scaleKeys = HashMap<String, Any>()
        val pins = HashMap<Pair<String, Long>, MutableSet<String>>()
        val placed = HashSet<AppId>()
        var items = 0
        var widgetsToAdd = 0

        try {
            // 1. custom icon images: only real images, downscaled like a picked one
            plan.apps.forEach { a ->
                val bytes = a.icon?.let { preview.archive.icons[it] } ?: return@forEach
                val ref = graph.customIcons.importBytes(bytes, AppKey(a.app.component, a.app.user)) ?: return@forEach
                iconRefs[a.app] = ref
                (CustomIconRefs.parse(ref) as? CustomIconRefs.Local)?.let { newIconFiles += File(iconDir, it.fileName) }
            }

            // 2. widgets: bound right away where Android allows it and no setup screen is needed
            val providers = HashMap<Long, List<AppWidgetProviderInfo>>()
            fun bind(w: ImportPlan.Widget): Int? {
                val cn = ComponentName.unflattenFromString(w.provider) ?: return null
                val user = userManager.getUserForSerialNumber(w.user) ?: return null
                val info = providers.getOrPut(w.user) { runCatching { graph.widgets.manager.getInstalledProvidersForProfile(user) }.getOrDefault(emptyList()) }
                    .firstOrNull { it.provider == cn } ?: return null
                val needsSetup = info.configure != null && (Build.VERSION.SDK_INT < 31 ||
                    (info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) == 0)
                if (needsSetup) return null
                val id = graph.widgets.allocateId()
                val ok = runCatching { graph.widgets.manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null) }.getOrDefault(false)
                return if (ok) id.also { boundIds += it } else { graph.widgets.deleteId(id); null }
            }
            plan.pages.flatMap { it.items }.filter { it.type == ItemKind.WIDGET }.forEach { i ->
                i.widget?.let(::bind)?.let { widgetIds[i] = it }
            }

            // 3. the database, in one transaction
            db.withTransaction {
                oldWidgetIds += db.homeItems().getAll().mapNotNull { it.appWidgetId }
                db.homeItems().clear()
                db.folders().clearSlots()
                db.folders().clear()
                db.screens().clear()
                db.tabs().clearMembership()
                db.tabs().clear()
                db.overrides().clearAll()

                val folderIds = plan.folders.map { f ->
                    val s = f.source
                    val id = db.folders().insert(FolderEntity(
                        name = s.name,
                        shape = runCatching { FolderShape.valueOf(s.shape) }.getOrDefault(FolderShape.SQUARE),
                        previewCount = s.previewCount, previewLayout = s.previewLayout,
                        previewWindowX = s.previewWindowX.takeIf { s.previewWindowY != null },
                        previewWindowY = s.previewWindowY.takeIf { s.previewWindowX != null },
                    ))
                    db.folders().upsertSlots(f.slots.map { sl ->
                        placed += sl.app
                        if (sl.shortcutId != null) pins.getOrPut(sl.app.component.substringBefore('/') to sl.app.user) { mutableSetOf() } += sl.shortcutId!!
                        FolderSlotEntity(id, FolderLattice.encode(Cell(sl.x, sl.y)),
                            if (sl.type == ItemKind.SHORTCUT) ItemType.SHORTCUT else ItemType.APP, sl.app.component, sl.app.user, sl.shortcutId)
                    })
                    id
                }

                suspend fun insert(i: ImportPlan.Item, container: Long) {
                    val e = when (i.type) {
                        ItemKind.APP -> HomeItemEntity(container = container, type = ItemType.APP, cellX = i.x, cellY = i.y,
                            componentKey = i.app!!.component, userSerial = i.app!!.user)
                        ItemKind.SHORTCUT -> HomeItemEntity(container = container, type = ItemType.SHORTCUT, cellX = i.x, cellY = i.y,
                            componentKey = i.app!!.component, userSerial = i.app!!.user, shortcutId = i.shortcutId,
                            shortcutPackage = i.shortcutPackage, label = i.label)
                        ItemKind.FOLDER -> HomeItemEntity(container = container, type = ItemType.FOLDER, cellX = i.x, cellY = i.y,
                            folderId = folderIds[i.folder!!], label = i.label)
                        ItemKind.WIDGET -> {
                            val w = i.widget!!
                            HomeItemEntity(container = container, type = ItemType.WIDGET, cellX = i.x, cellY = i.y, spanX = i.spanX, spanY = i.spanY,
                                appWidgetId = widgetIds[i], widgetProvider = w.provider, userSerial = w.user, widgetPaddingDp = w.paddingDp)
                        }
                        else -> return
                    }
                    val id = db.homeItems().insert(e)
                    items++
                    i.app?.let { placed += it }
                    if (i.type == ItemKind.SHORTCUT && i.shortcutPackage != null && i.shortcutId != null) {
                        pins.getOrPut(i.shortcutPackage!! to i.app!!.user) { mutableSetOf() } += i.shortcutId!!
                    }
                    if (i.type == ItemKind.WIDGET) {
                        if (e.appWidgetId == null) widgetsToAdd++
                        i.widget?.scale?.let { s ->
                            scaleKeys[e.appWidgetId?.let { WidgetScales.keyName(it) } ?: WidgetScales.itemKeyName(id)] = WidgetScales.format(s)
                        }
                    }
                }

                plan.pages.forEachIndexed { index, p ->
                    val sid = db.screens().insert(ScreenEntity(position = index, rows = p.rows, cols = p.cols))
                    screenIds += sid
                    p.items.forEach { insert(it, sid) }
                }
                if (screenIds.isEmpty()) {
                    val s = graph.settings.settings.first()
                    screenIds += db.screens().insert(ScreenEntity(position = 0, rows = s.defaultHomeRows, cols = s.defaultHomeCols))
                }
                plan.dock.forEach { insert(it, HomeItemEntity.CONTAINER_DOCK) }

                plan.tabs.forEachIndexed { index, t ->
                    val s = t.source
                    val id = db.tabs().insert(DrawerTabEntity(name = s.name, position = index, sensitive = s.sensitive, gesture = s.gesture, icon = s.icon))
                    tabIds += id
                    db.tabs().addMembers(t.members.map { TabMembershipEntity(id, it.app.component, it.app.user, it.position) })
                    t.members.forEach { placed += it.app }
                }

                plan.apps.forEach { a ->
                    db.overrides().upsert(AppOverrideEntity(
                        componentKey = a.app.component, userSerial = a.app.user, customLabel = a.label,
                        customIconUri = iconRefs[a.app], hidden = a.hidden, themeParams = a.themeParams,
                    ))
                }
                // apps the backup puts somewhere aren't "new"
                db.newApps().getAll().filter { AppId(it.componentKey, it.userSerial) in placed }
                    .forEach { db.newApps().clear(it.componentKey, it.userSerial) }
            }
        } catch (t: Throwable) {
            newIconFiles.forEach { it.delete() }
            boundIds.forEach { graph.widgets.deleteId(it) }
            throw t
        }

        // 4. committed: finish the rest whatever happens to the caller
        withContext(NonCancellable) {
            fun step(name: String, block: () -> Unit) = runCatching(block).onFailure { Log.w(TAG, "restore: $name failed (${it.javaClass.simpleName})") }
            val values = HashMap<String, Any>(BackupSettings.import(content.settings))
            plan.homePage?.let { screenIds.getOrNull(it) }?.let { values[BackupSettings.HOME_SCREEN_ID] = it.toString() }
            plan.tabs.indices.filter { plan.tabs[it].source.hiddenFromAll }.map { tabIds[it] }
                .takeIf { it.isNotEmpty() }?.let { values[BackupSettings.TABS_HIDDEN_FROM_ALL] = it.sorted().joinToString(",") }
            values += scaleKeys
            BackupSettings.MIGRATION_FLAGS.forEach { values[it] = "done" }
            runCatching { graph.settings.replaceAll({ it != BackupSettings.ONBOARDING }, values) }
                .onFailure { Log.w(TAG, "restore: settings failed (${it.javaClass.simpleName})") }

            step("icon theming") {
                graph.icons.setBiasExcluded(content.iconBiasExcluded.toSet())
                graph.icons.invalidate()
                graph.customIcons.resetUnreadable()
            }
            step("old widgets") { oldWidgetIds.forEach { graph.widgets.deleteId(it) } }
            step("old icons") {
                val keep = newIconFiles.map { it.name }.toSet()
                iconDir.listFiles()?.filter { it.isFile && it.name !in keep }?.forEach { it.delete() }
            }
            step("shortcuts") { pinShortcuts(pins) }
            withContext(Dispatchers.Main) { LauncherHooks.relockSensitiveTabs() }
        }

        BackupImportResult(plan.pages.size, items, plan.folders.size, plan.tabs.size, widgetsToAdd)
    }

    /** Pins the restored shortcuts again (works while Tessera is the default home app). */
    private fun pinShortcuts(pins: Map<Pair<String, Long>, Set<String>>) {
        pins.forEach { (pkgUser, ids) ->
            val user = userManager.getUserForSerialNumber(pkgUser.second) ?: return@forEach
            runCatching {
                if (!launcherApps.hasShortcutHostPermission()) return
                val already = launcherApps.getShortcuts(
                    LauncherApps.ShortcutQuery().setPackage(pkgUser.first).setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED), user,
                )?.map { it.id }.orEmpty()
                launcherApps.pinShortcuts(pkgUser.first, (already + ids).distinct(), user)
            }.onFailure { Log.w(TAG, "could not pin shortcuts of a restored app (${it.javaClass.simpleName})") }
        }
    }

    /** True while the backup could reveal hidden tabs that the screen lock protects. */
    suspend fun protectedSetup(): Boolean =
        graph.settings.raw.first()[app.tessera.launcher.features.sensitive.RevealLock.KEY] == "true" &&
            db.tabs().getTabs().any { it.sensitive }

    companion object {
        private const val TAG = "TesseraBackup"

        fun suggestedName(): String = BackupFile.fileName(java.time.LocalDate.now())
    }
}
