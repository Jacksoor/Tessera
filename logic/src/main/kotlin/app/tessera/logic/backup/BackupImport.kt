package app.tessera.logic.backup

/** An app on this phone: flattened component and profile serial. */
data class AppId(val component: String, val user: Long)

/** What an [AppRef] of the backup is on this phone. */
sealed interface Resolution {
    /** Installed: the same activity, or the package's main one when the activity changed. */
    data class Installed(val id: AppId) : Resolution
    /** Not installed; [id] keeps the backup's component in this phone's matching profile. */
    data class NotInstalled(val id: AppId) : Resolution
    /** A work-profile app, and this phone has no work profile. */
    data object NoProfile : Resolution
}

/** Why an entry of the backup was left out, besides apps that aren't installed ([ImportPlan.missing]); the app words it. */
sealed interface ImportSkip {
    data class Folder(val name: String) : ImportSkip
    data class OutsideGrid(val page: Int) : ImportSkip
    data object WorkProfileMissing : ImportSkip
}

/**
 * The backup mapped onto this phone, ready to be written in one transaction.
 *
 * Decisions (see docs/ARCHITECTURE.md, "Backup"):
 *  - Home, dock and folder entries of apps that aren't installed are skipped and listed, like an
 *    uninstall drops them; a folder left without apps goes too. Pages always stay, with their grid.
 *  - Tab memberships of apps that aren't installed are kept: tabs remember apps, so an app
 *    installed later lands in its tabs. Per-app choices (name, icon, hidden) are kept as well.
 *  - Widgets keep their place and size whether or not the provider is installed; the app binds
 *    them again where Android allows, else they wait as "Tap to add" placeholders.
 */
data class ImportPlan(
    val pages: List<Page>,
    val homePage: Int?,
    val dock: List<Item>,
    val folders: List<Folder>,
    val tabs: List<Tab>,
    val apps: List<App>,
    /** Components skipped from home, dock and folders because they aren't installed (sorted). */
    val missing: List<String>,
    /** Apps in tabs that aren't installed yet; they join their tabs when installed. */
    val rememberedInTabs: List<AppId>,
    val skipped: List<ImportSkip>,
) {
    data class Page(val rows: Int, val cols: Int, val items: List<Item>)

    data class Item(
        val type: String,
        val x: Int, val y: Int, val spanX: Int, val spanY: Int,
        val app: AppId? = null,
        /** Index into [folders]. */
        val folder: Int? = null,
        val widget: Widget? = null,
        val shortcutId: String? = null,
        val shortcutPackage: String? = null,
        val label: String? = null,
    )

    data class Widget(val provider: String, val user: Long, val paddingDp: Int, val scale: Float?)

    data class Folder(val source: BackupFolder, val slots: List<Slot>)

    data class Slot(val x: Int, val y: Int, val type: String, val app: AppId, val shortcutId: String?)

    data class Tab(val source: BackupTab, val members: List<Member>)

    data class Member(val app: AppId, val position: Int?, val installed: Boolean)

    data class App(val app: AppId, val label: String?, val icon: String?, val hidden: Boolean, val themeParams: String?)

    val widgetCount: Int get() = (pages.flatMap { it.items } + dock).count { it.type == ItemKind.WIDGET }
}

object BackupImport {
    const val MAX_GRID = 20
    /** Folder cells further out than this are dropped (the lattice ranks rings up to 21; FolderLattice.encode wraps far beyond). */
    const val MAX_FOLDER_CELL = 21

    /**
     * Maps [content] onto this phone. [resolve] tells what an app of the backup is here;
     * [profile] maps a widget's profile (null: no such profile here).
     */
    fun plan(content: BackupContent, resolve: (AppRef) -> Resolution, profile: (user: Long, work: Boolean) -> Long?): ImportPlan {
        val missing = sortedSetOf<String>()
        val skipped = ArrayList<ImportSkip>()
        var noProfile = false

        fun installed(ref: AppRef?): AppId? = when (val r = ref?.let(resolve)) {
            is Resolution.Installed -> r.id
            is Resolution.NotInstalled -> { missing += ref.component; null }
            Resolution.NoProfile -> { noProfile = true; null }
            null -> null
        }

        // folders: only those an item uses, each once; slots of apps that aren't here go
        val folderIndex = HashMap<Int, Int>()
        val folders = ArrayList<ImportPlan.Folder>()
        fun folder(i: Int?): Int? {
            val src = content.folders.getOrNull(i ?: return null) ?: return null
            folderIndex[i]?.let { return it }
            val seenCells = HashSet<Pair<Int, Int>>()
            val seenApps = HashSet<Pair<AppId, String?>>()
            val slots = src.slots.mapNotNull { s ->
                val type = if (s.type == ItemKind.SHORTCUT && s.shortcutId != null) ItemKind.SHORTCUT else ItemKind.APP
                if (maxOf(kotlin.math.abs(s.x), kotlin.math.abs(s.y)) > MAX_FOLDER_CELL) return@mapNotNull null
                val id = installed(s.app) ?: return@mapNotNull null
                val shortcut = s.shortcutId.takeIf { type == ItemKind.SHORTCUT }
                if (!seenCells.add(s.x to s.y) || !seenApps.add(id to shortcut)) return@mapNotNull null
                ImportPlan.Slot(s.x, s.y, type, id, shortcut)
            }
            if (slots.isEmpty()) { skipped += ImportSkip.Folder(src.name); return null }
            folders += ImportPlan.Folder(src, slots)
            return (folders.size - 1).also { folderIndex[i] = it }
        }

        fun item(it: BackupItem): ImportPlan.Item? {
            val base = ImportPlan.Item(it.type, it.x, it.y, it.spanX.coerceAtLeast(1), it.spanY.coerceAtLeast(1))
            return when (it.type) {
                ItemKind.APP -> installed(it.app)?.let { id -> base.copy(app = id, spanX = 1, spanY = 1) }
                ItemKind.SHORTCUT -> {
                    if (it.shortcutId == null || it.shortcutPackage == null) null
                    else installed(it.app)?.let { id ->
                        base.copy(app = id, shortcutId = it.shortcutId, shortcutPackage = it.shortcutPackage, label = it.label, spanX = 1, spanY = 1)
                    }
                }
                ItemKind.FOLDER -> folder(it.folder)?.let { f -> base.copy(folder = f, label = folders[f].source.name, spanX = 1, spanY = 1) }
                ItemKind.WIDGET -> it.widget?.let { w ->
                    val user = profile(w.user, w.work)
                    if (user == null) { noProfile = true; null }
                    else base.copy(widget = ImportPlan.Widget(w.provider, user, w.paddingDp, w.scale))
                }
                else -> null // a kind from a later version
            }
        }

        val pages = content.pages.mapIndexed { index, p ->
            val rows = p.rows.coerceIn(1, MAX_GRID)
            val cols = p.cols.coerceIn(1, MAX_GRID)
            var outside = false
            val items = p.items.mapNotNull { src ->
                val i = item(src) ?: return@mapNotNull null
                if (i.x < 0 || i.y < 0 || i.x + i.spanX > cols || i.y + i.spanY > rows) { outside = true; null } else i
            }
            if (outside) skipped += ImportSkip.OutsideGrid(index)
            ImportPlan.Page(rows, cols, items)
        }
        val dock = content.dock.mapNotNull { src -> item(src)?.takeIf { it.type != ItemKind.WIDGET && it.x >= 0 } }
            .distinctBy { it.x }

        val remembered = LinkedHashSet<AppId>()
        val tabs = content.tabs.map { t ->
            val members = t.apps.mapNotNull { m ->
                when (val r = resolve(m.app)) {
                    is Resolution.Installed -> ImportPlan.Member(r.id, m.position, true)
                    is Resolution.NotInstalled -> ImportPlan.Member(r.id, m.position, false).also { remembered += r.id }
                    Resolution.NoProfile -> { noProfile = true; null }
                }
            }.distinctBy { it.app }
            ImportPlan.Tab(t, members)
        }

        val apps = content.apps.mapNotNull { a ->
            val id = when (val r = resolve(a.app)) {
                is Resolution.Installed -> r.id
                is Resolution.NotInstalled -> r.id
                Resolution.NoProfile -> { noProfile = true; return@mapNotNull null }
            }
            ImportPlan.App(id, a.label, a.icon, a.hidden, a.themeParams)
        }.distinctBy { it.app }

        if (noProfile) skipped += ImportSkip.WorkProfileMissing
        return ImportPlan(
            pages = pages,
            homePage = content.homePage?.takeIf { it in pages.indices },
            dock = dock,
            folders = folders,
            tabs = tabs,
            apps = apps,
            missing = missing.toList(),
            rememberedInTabs = remembered.toList(),
            skipped = skipped,
        )
    }
}

/** Counts for the import preview. */
data class BackupSummary(
    val pages: Int,
    val firstGrid: Pair<Int, Int>?,
    val dock: Int,
    val folders: Int,
    val widgets: Int,
    val tabs: Int,
    val hiddenTabs: Int,
    val hiddenApps: Int,
    val customLabels: Int,
    val customIcons: Int,
    val settings: Int,
) {
    companion object {
        fun of(c: BackupContent) = BackupSummary(
            pages = c.pages.size,
            firstGrid = c.pages.firstOrNull()?.let { it.cols to it.rows },
            dock = c.dock.size,
            folders = (c.pages.flatMap { it.items } + c.dock).count { it.type == ItemKind.FOLDER },
            widgets = c.pages.sumOf { p -> p.items.count { it.type == ItemKind.WIDGET } },
            tabs = c.tabs.size,
            hiddenTabs = c.tabs.count { it.sensitive },
            hiddenApps = c.apps.count { it.hidden },
            customLabels = c.apps.count { it.label != null },
            customIcons = c.apps.count { it.icon != null },
            settings = c.settings.size,
        )
    }
}
