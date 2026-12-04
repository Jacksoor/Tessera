package app.tessera.launcher.features.importer

import app.tessera.launcher.R
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Process
import android.os.UserManager
import androidx.room.withTransaction
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.AppOverrideEntity
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.data.db.FolderEntity
import app.tessera.launcher.data.db.FolderSlotEntity
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.data.db.ItemType
import app.tessera.launcher.data.db.ScreenEntity
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.features.tabs.TabVisibility
import app.tessera.launcher.graph
import app.tessera.logic.neo.ImportedItem
import app.tessera.logic.neo.ImportedLayout
import app.tessera.logic.neo.ImportedTab
import app.tessera.logic.neo.NeoBackup
import app.tessera.logic.neo.NeoBackupMeta
import app.tessera.logic.neo.NeoComponent
import app.tessera.logic.neo.NeoFavoriteRow
import app.tessera.logic.neo.NeoImportMapper
import app.tessera.logic.neo.NeoZip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Result of reading a backup, before anything is written. */
data class NeoImportPreview(
    val meta: NeoBackupMeta?,
    val databaseName: String?,
    val layout: ImportedLayout,
    /** Components in the backup that are not installed here (and have no fallback activity). */
    val missingApps: List<String>,
    val hasPrefs: Boolean,
    /** Apps Neo had in several tabs, for display: label, tab it stays in, tabs it leaves. */
    val tabConflicts: List<ConflictRow> = emptyList(),
    /** Launcher the backup comes from, for the preview texts. */
    val source: String = "NeoLauncher",
)

data class ConflictRow(val label: String, val keptIn: String, val removedFrom: List<String>)

data class NeoImportOptions(
    val replaceLayout: Boolean = true,
    val importTabs: Boolean = true,
    /** Indices into [ImportedLayout.tabs] to import. */
    val selectedTabs: Set<Int> = emptySet(),
    val importHidden: Boolean = true,
    val importLabels: Boolean = true,
    val importSettings: Boolean = true,
)

data class NeoImportResult(val pages: Int, val items: Int, val folders: Int, val tabs: Int, val notes: List<String>)

/**
 * Imports a NeoLauncher backup (.zbk zip) — see docs/neo-import.md.
 * Parsing/mapping lives in :logic ([NeoZip], [NeoImportMapper]); this class does the Android parts
 * (SAF stream, SQLite, resolving components/users, writing Room).
 */
class NeoImporter(private val context: Context) {

    private val graph = context.graph
    private val folderManager = app.tessera.launcher.features.folders.FolderManager(context)
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)

    suspend fun read(uri: Uri): NeoImportPreview = withContext(Dispatchers.IO) {
        val zip = context.contentResolver.openInputStream(uri)?.use { NeoZip.read(it) }
            ?: throw IllegalArgumentException(context.getString(R.string.import_error_open))
        if (zip.meta == null && zip.workspaceDbNames.isEmpty() && zip.prefs.isEmpty()) {
            throw IllegalArgumentException(context.getString(R.string.import_error_not_neo))
        }
        val dir = File(context.cacheDir, "neo-import").apply { deleteRecursively(); mkdirs() }
        val rowCounts = HashMap<String, Int>()
        val lastModified = HashMap<String, Long>()
        val dbFiles = HashMap<String, File>()
        for (name in zip.workspaceDbNames) {
            val f = File(dir, name)
            f.writeBytes(zip.databases.getValue(name))
            zip.databases["$name-wal"]?.let { File(dir, "$name-wal").writeBytes(it) }
            zip.databases["$name-shm"]?.let { File(dir, "$name-shm").writeBytes(it) }
            dbFiles[name] = f
            runCatching { readFavorites(f) }.getOrNull()?.let { rows ->
                rowCounts[name] = rows.size
                lastModified[name] = runCatching { maxModified(f) }.getOrDefault(0L)
            }
        }
        val dbName = NeoImportMapper.chooseDatabase(dbFiles.keys, zip.prefs, rowCounts, lastModified)
        val rows = dbName?.let { readFavorites(dbFiles.getValue(it)) }.orEmpty()
        val layout = NeoImportMapper.nameUntitled(NeoImportMapper.map(NeoBackup(zip.meta, rows, zip.prefs, zip.legacyPrefs))) { untitledName(context, it) }

        val missing = components(layout).filter { resolve(it) == null }.map { it.flattened }.distinct().sorted()
        val conflicts = layout.tabConflicts.map { c ->
            val label = resolve(c.component)?.let { graph.apps.find(it)?.label } ?: c.component.packageName
            ConflictRow(label, c.keptIn, c.removedFrom)
        }
        NeoImportPreview(zip.meta, dbName, layout, missing, zip.prefs.isNotEmpty() || zip.legacyPrefs.isNotEmpty(), conflicts)
    }

    private fun maxModified(file: File): Long {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            db.rawQuery("SELECT max(modified) FROM favorites", null).use { c -> return if (c.moveToFirst()) c.getLong(0) else 0L }
        } finally {
            db.close()
        }
    }

    private fun readFavorites(file: File): List<NeoFavoriteRow> {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            db.rawQuery("SELECT * FROM favorites", null).use { c ->
                fun idx(n: String) = c.getColumnIndex(n)
                val iId = idx("_id"); val iTitle = idx("title"); val iIntent = idx("intent")
                val iContainer = idx("container"); val iScreen = idx("screen")
                val iX = idx("cellX"); val iY = idx("cellY"); val iSx = idx("spanX"); val iSy = idx("spanY")
                val iType = idx("itemType"); val iProv = idx("appWidgetProvider")
                val iProfile = idx("profileId"); val iRank = idx("rank")
                val out = ArrayList<NeoFavoriteRow>()
                while (c.moveToNext()) {
                    fun int(i: Int, d: Int = 0) = if (i < 0 || c.isNull(i)) d else c.getInt(i)
                    fun long(i: Int, d: Long = 0) = if (i < 0 || c.isNull(i)) d else c.getLong(i)
                    fun str(i: Int) = if (i < 0 || c.isNull(i)) null else c.getString(i)
                    out += NeoFavoriteRow(
                        id = long(iId), title = str(iTitle), intent = str(iIntent),
                        container = long(iContainer), screen = long(iScreen),
                        cellX = int(iX), cellY = int(iY), spanX = int(iSx, 1), spanY = int(iSy, 1),
                        itemType = int(iType), appWidgetProvider = str(iProv),
                        profileId = long(iProfile), rank = int(iRank),
                    )
                }
                return out
            }
        } finally {
            db.close()
        }
    }

    // ------------------------------------------------------------------ resolving

    private val mainSerial by lazy { userManager.getSerialNumberForUser(Process.myUserHandle()) }

    /** Neo serial → serial on this device (work profile serials differ between installs). */
    private fun mapSerial(serial: Long): Long {
        if (userManager.getUserForSerialNumber(serial) != null) return serial
        if (serial == 0L) return mainSerial
        val other = userManager.userProfiles.firstOrNull { it != Process.myUserHandle() }
        return other?.let { userManager.getSerialNumberForUser(it) } ?: mainSerial
    }

    /** Resolves a Neo component to an installed launcher activity (same activity, or the package's main one). */
    fun resolve(c: NeoComponent): AppKey? {
        val serial = mapSerial(c.userSerial)
        val user = userManager.getUserForSerialNumber(serial) ?: return null
        val list = runCatching { launcherApps.getActivityList(c.packageName, user) }.getOrNull().orEmpty()
        if (list.isEmpty()) return null
        val exact = ComponentName(c.packageName, c.className)
        val hit = list.firstOrNull { it.componentName == exact } ?: list.first()
        return AppKey(hit.componentName.flattenToString(), serial)
    }

    companion object {
        /** Every app component the layout refers to (pages, folders, dock, tabs). */
        fun components(l: ImportedLayout): List<NeoComponent> {
            val out = ArrayList<NeoComponent>()
            fun add(i: ImportedItem) {
                when (i) {
                    is ImportedItem.App -> out += i.component
                    is ImportedItem.Folder -> i.children.forEach(::add)
                    else -> {}
                }
            }
            l.pages.forEach { p -> p.items.forEach { add(it.item) } }
            l.dock.forEach(::add)
            l.tabs.forEach { out += it.apps }
            return out
        }
    }

    // ------------------------------------------------------------------ writing

    suspend fun apply(preview: NeoImportPreview, options: NeoImportOptions): NeoImportResult = withContext(Dispatchers.IO) {
        val db = graph.db
        val layout = preview.layout
        val notes = ArrayList<String>()
        var pages = 0; var items = 0; var folders = 0; var tabs = 0
        val shortcutsToPin = HashMap<Pair<String, Long>, MutableSet<String>>()
        val hiddenFromAllTabs = ArrayList<Long>()
        val importedScreenIds = ArrayList<Long?>()
        // widgets of apps not installed here would be dead placeholders
        val widgetProviders = userManager.userProfiles.flatMap { graph.widgets.manager.getInstalledProvidersForProfile(it) }.map { it.provider }

        db.withTransaction {
            if (options.replaceLayout && (layout.pages.isNotEmpty() || layout.dock.isNotEmpty())) {
                db.homeItems().clear()
                db.folders().clear()
                db.screens().clear()

                suspend fun folderOf(f: ImportedItem.Folder, room: app.tessera.logic.folder.Room): Long? {
                    val slots = f.children.mapNotNull { child ->
                        when (child) {
                            is ImportedItem.App -> resolve(child.component)?.let { FolderSlotEntity(0, 0, ItemType.APP, it.componentKey, it.userSerial) }
                            is ImportedItem.DeepShortcut -> shortcutSlot(child, shortcutsToPin)
                            else -> { notes += context.getString(R.string.import_note_folder_item_skipped, f.title); null }
                        }
                    }.distinctBy { it.componentKey to it.shortcutId }
                    if (slots.isEmpty()) { notes += context.getString(R.string.import_note_folder_empty, f.title); return null }
                    val id = db.folders().insert(FolderEntity(name = f.title, shape = app.tessera.launcher.data.db.FolderShape.SQUARE))
                    // Neo rank order → square lattice cells in ring order, growing toward the sides with room
                    val cells = app.tessera.logic.folder.FolderLattice.cellsFor(slots.size, room)
                    db.folders().upsertSlots(slots.mapIndexed { i, s -> s.copy(folderId = id, slotIndex = app.tessera.logic.folder.FolderLattice.encode(cells[i])) })
                    folders++
                    return id
                }

                suspend fun entity(item: ImportedItem, container: Long, x: Int, y: Int, sx: Int, sy: Int): HomeItemEntity? = when (item) {
                    is ImportedItem.App -> resolve(item.component)?.let {
                        HomeItemEntity(container = container, type = ItemType.APP, cellX = x, cellY = y, componentKey = it.componentKey, userSerial = it.userSerial)
                    }
                    is ImportedItem.Folder -> folderOf(item, folderManager.roomAt(container == HomeItemEntity.CONTAINER_DOCK, x, y, null, null))?.let { fid ->
                        HomeItemEntity(container = container, type = ItemType.FOLDER, cellX = x, cellY = y, folderId = fid, label = item.title)
                    }
                    is ImportedItem.DeepShortcut -> shortcutSlot(item, shortcutsToPin)?.let {
                        HomeItemEntity(container = container, type = ItemType.SHORTCUT, cellX = x, cellY = y, componentKey = it.componentKey,
                            userSerial = it.userSerial, shortcutId = item.shortcutId, shortcutPackage = item.packageName, label = item.title)
                    }
                    is ImportedItem.Widget -> if (widgetProviders.none { it.packageName == item.provider.packageName }) {
                        notes += context.getString(R.string.import_note_widget_not_installed, item.provider.packageName); null
                    } else HomeItemEntity(
                        container = container, type = ItemType.WIDGET, cellX = x, cellY = y, spanX = sx, spanY = sy,
                        widgetProvider = ComponentName(item.provider.packageName, item.provider.className).flattenToString(),
                        userSerial = mapSerial(item.provider.userSerial),
                    ).also { notes += context.getString(R.string.import_note_widget_rebind, item.provider.packageName) }
                    is ImportedItem.LegacyShortcut -> { notes += context.getString(R.string.import_note_legacy_shortcut, item.title); null }
                }

                layout.pages.forEach { page ->
                    val screen = ScreenEntity(position = pages, rows = page.rows, cols = page.columns)
                    val sid = db.screens().insert(screen)
                    var placed = 0
                    page.items.forEach { p ->
                        entity(p.item, sid, p.cellX, p.cellY, p.spanX, p.spanY)?.let { db.homeItems().insert(it); items++; placed++ }
                    }
                    // a page whose apps are all missing here would stay empty: drop it
                    if (placed == 0) { db.screens().delete(screen.copy(id = sid)); importedScreenIds += null; notes += context.getString(R.string.import_note_page_skipped, page.index + 1) }
                    else { importedScreenIds += sid; pages++ }
                }
                if (pages == 0) db.screens().insert(ScreenEntity(position = 0))
                layout.dock.forEachIndexed { pos, item ->
                    entity(item, HomeItemEntity.CONTAINER_DOCK, pos, 0, 1, 1)?.let { db.homeItems().insert(it); items++ }
                }
            }

            if (options.importTabs) {
                // exclusive membership: an app goes to the first *selected* tab in Neo's order
                val chosen = NeoImportMapper.resolveTabConflicts(
                    layout.tabs.withIndex().filter { it.index in options.selectedTabs }.map { it.value },
                ).first
                if (chosen.isNotEmpty()) {
                    val existing = db.tabs().getTabs()
                    var pos = (existing.maxOfOrNull { it.position } ?: -1) + 1
                    val assigned = HashSet<AppKey>()
                    for (t in chosen) {
                        val tabId = existing.firstOrNull { it.name.equals(t.name, ignoreCase = true) }?.id
                            ?: db.tabs().insert(tabEntity(t, pos++))
                        if (t.hideFromAllApps && !t.sensitive) hiddenFromAllTabs += tabId
                        // two Neo components can resolve to the same activity here: first tab wins too
                        val members = t.apps.mapNotNull { resolve(it) }.distinct().filter { assigned.add(it) }
                        members.forEach { db.tabs().moveApp(tabId, it.componentKey, it.userSerial) }
                        members.forEach { db.newApps().clear(it.componentKey, it.userSerial) }
                        tabs++
                    }
                }
            }

            if (options.importHidden) {
                layout.hiddenApps.mapNotNull { resolve(it) }.forEach { k ->
                    val o = db.overrides().get(k.componentKey, k.userSerial) ?: AppOverrideEntity(k.componentKey, k.userSerial)
                    db.overrides().upsert(o.copy(hidden = true))
                }
            }
            if (options.importLabels) {
                layout.customLabels.forEach { (c, label) ->
                    val k = resolve(c) ?: return@forEach
                    val o = db.overrides().get(k.componentKey, k.userSerial) ?: AppOverrideEntity(k.componentKey, k.userSerial)
                    db.overrides().upsert(o.copy(customLabel = label))
                }
            }
        }

        if (hiddenFromAllTabs.isNotEmpty()) TabVisibility.addAll(context.applicationContext as Application, hiddenFromAllTabs)

        // Neo's default page -> Tessera home page (only when the layout was replaced)
        layout.homePageIndex?.let { importedScreenIds.getOrNull(it) }?.let {
            app.tessera.launcher.features.home.HomePage.set(context.applicationContext as Application, it)
        }

        if (options.importSettings) {
            val s = graph.settings
            layout.hideDesktopLabels?.let { s.set(SettingsRepository.Keys.hideAppLabels, it) }
            layout.hideDrawerLabels?.let { s.set(SettingsRepository.Keys.hideDrawerLabels, it) }
            layout.drawerColumns?.let { s.set(SettingsRepository.Keys.drawerCols, it) }
            if (options.replaceLayout) s.set(SettingsRepository.Keys.dockColumns, layout.dockColumns)
        }

        // Re-pin deep shortcuts (works only while Tessera is the default launcher).
        shortcutsToPin.forEach { (pkgUser, ids) ->
            val user = userManager.getUserForSerialNumber(pkgUser.second) ?: return@forEach
            runCatching {
                val already = launcherApps.getShortcuts(
                    LauncherApps.ShortcutQuery().setPackage(pkgUser.first).setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED), user,
                )?.map { it.id }.orEmpty()
                launcherApps.pinShortcuts(pkgUser.first, (already + ids).distinct(), user)
            }.onFailure { notes += context.getString(R.string.import_note_pin_failed, pkgUser.first) }
        }

        notes += layout.skipped.map { ImportNotes.text(context, it) }
        NeoImportResult(pages, items, folders, tabs, notes)
    }

    private fun tabEntity(t: ImportedTab, position: Int) = DrawerTabEntity(
        name = t.name, position = position, sensitive = t.sensitive,
        gesture = null, icon = t.color, // protected/sensitive tabs: revealed by the drawer's pull past the last tab
    )

    private fun shortcutSlot(s: ImportedItem.DeepShortcut, pins: MutableMap<Pair<String, Long>, MutableSet<String>>): FolderSlotEntity? {
        val serial = mapSerial(s.userSerial)
        val user = userManager.getUserForSerialNumber(serial) ?: return null
        val act = runCatching { launcherApps.getActivityList(s.packageName, user) }.getOrNull()?.firstOrNull() ?: return null
        pins.getOrPut(s.packageName to serial) { mutableSetOf() } += s.shortcutId
        return FolderSlotEntity(0, 0, ItemType.SHORTCUT, act.componentName.flattenToString(), serial, s.shortcutId)
    }
}
