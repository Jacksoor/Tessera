package app.tessera.logic.neo

import app.tessera.logic.neo.NeoFavoriteRow.Companion.CONTAINER_DESKTOP
import app.tessera.logic.neo.NeoFavoriteRow.Companion.CONTAINER_HOTSEAT
import app.tessera.logic.util.MiniJson

/** Maps a parsed NeoLauncher backup to Tessera's neutral [ImportedLayout]. Pure, no Android. */
object NeoImportMapper {

    const val DEFAULT_ROWS = 5
    const val DEFAULT_COLUMNS = 4
    const val DEFAULT_DOCK = 4

    private val DB_NAME = Regex("""launcher_(\d+)_(\d+)_(\d+)\.db""")

    /**
     * Chooses which workspace DB of the zip is the active one:
     * 1. the file named after the grid in prefs (`launcher_<rows>_<cols>_<dock>.db`);
     * 2. else the most recently modified one ([lastModified] = `max(modified)` of its favorites) —
     *    real backups show the name can be stale after a grid change;
     * 3. else the one with most rows ([rowCounts]).
     */
    fun chooseDatabase(
        dbNames: Collection<String>,
        prefs: Map<String, Any>,
        rowCounts: Map<String, Int> = emptyMap(),
        lastModified: Map<String, Long> = emptyMap(),
    ): String? {
        val candidates = dbNames.filter { DB_NAME.matches(it) }
        if (candidates.isEmpty()) return dbNames.firstOrNull { it == "launcher.db" }
        val rows = prefs.int("desktop_grid_rows") ?: DEFAULT_ROWS
        val cols = prefs.int("desktop_grid_columns") ?: DEFAULT_COLUMNS
        val dock = prefs.int("dock_columns") ?: DEFAULT_DOCK
        val active = "launcher_${rows}_${cols}_$dock.db"
        if (active in candidates) return active
        return candidates.maxWithOrNull(compareBy({ lastModified[it] ?: 0L }, { rowCounts[it] ?: 0 }))
    }

    fun map(backup: NeoBackup): ImportedLayout {
        val prefs = backup.prefs
        val legacy = backup.legacyPrefs
        val skipped = ArrayList<ImportNote>()
        val rows = backup.favorites

        // grid size: prefs, else derived from content
        val desktopRows = rows.filter { it.container == CONTAINER_DESKTOP }
        val cols = prefs.int("desktop_grid_columns")
            ?: maxOf(DEFAULT_COLUMNS, desktopRows.maxOfOrNull { it.cellX + it.spanX } ?: 0)
        val gridRows = prefs.int("desktop_grid_rows")
            ?: maxOf(DEFAULT_ROWS, desktopRows.maxOfOrNull { it.cellY + it.spanY } ?: 0)
        val dockCols = prefs.int("dock_columns")
            ?: maxOf(DEFAULT_DOCK, rows.filter { it.container == CONTAINER_HOTSEAT }.size)

        val children = rows.filter { it.container > 0 }.groupBy { it.container }
        val folderIds = rows.filter { it.itemType == NeoFavoriteRow.TYPE_FOLDER }.map { it.id }.toSet()
        children.keys.filter { it !in folderIds }.forEach { skipped += ImportNote.UnknownContainer(children.getValue(it).size, it) }

        fun convert(row: NeoFavoriteRow, inFolder: Boolean): ImportedItem? {
            val label = row.title?.takeIf { it.isNotBlank() }
            return when (row.itemType) {
                NeoFavoriteRow.TYPE_APP -> {
                    val c = row.intent?.let { NeoStrings.intentComponent(it, row.profileId) }
                    if (c == null) { skipped += ImportNote.AppWithoutComponent(label ?: row.id.toString()); null } else ImportedItem.App(c)
                }
                NeoFavoriteRow.TYPE_DEEP_SHORTCUT -> {
                    val ex = row.intent?.let(NeoStrings::intentExtras).orEmpty()
                    val pkg = ex["package"] ?: ex["component"]?.substringBefore('/')
                    val id = ex["S.shortcut_id"]
                    if (pkg == null || id == null) { skipped += ImportNote.ShortcutWithoutId(label ?: row.id.toString()); null }
                    else ImportedItem.DeepShortcut(pkg, id, label, row.profileId)
                }
                NeoFavoriteRow.TYPE_SHORTCUT -> row.intent?.let { ImportedItem.LegacyShortcut(it, label, row.profileId) }
                NeoFavoriteRow.TYPE_FOLDER -> {
                    if (inFolder) { skipped += ImportNote.NestedFolder(label ?: row.id.toString()); return null }
                    val kids = children[row.id].orEmpty()
                        .sortedWith(compareBy({ it.rank }, { it.cellY }, { it.cellX }, { it.id }))
                        .mapNotNull { convert(it, inFolder = true) }
                    if (kids.isEmpty()) { skipped += ImportNote.EmptyFolder(label ?: row.id.toString()); null }
                    else ImportedItem.Folder(label ?: "", kids)
                }
                NeoFavoriteRow.TYPE_APPWIDGET, NeoFavoriteRow.TYPE_CUSTOM_APPWIDGET -> {
                    if (inFolder) return null
                    val p = row.appWidgetProvider?.let { NeoStrings.parseComponent(it, row.profileId) }
                    if (p == null) { skipped += ImportNote.WidgetWithoutProvider; null } else ImportedItem.Widget(p)
                }
                NeoFavoriteRow.TYPE_APP_PAIR -> { skipped += ImportNote.AppPair(label ?: row.id.toString()); null }
                else -> { skipped += ImportNote.UnsupportedItem(row.itemType, label ?: row.id.toString()); null }
            }
        }

        val screenIds = desktopRows.map { it.screen }.distinct().sorted()
        val keptScreenIds = ArrayList<Long>()
        val pages = screenIds.mapIndexed { index, sid ->
            val items = desktopRows.filter { it.screen == sid }
                .sortedWith(compareBy({ it.cellY }, { it.cellX }))
                .mapNotNull { r ->
                    convert(r, false)?.let {
                        ImportedPlacement(it, r.cellX, r.cellY, r.spanX.coerceAtLeast(1), r.spanY.coerceAtLeast(1))
                    }
                }
            ImportedPage(index, cols, gridRows, items).also { if (items.isNotEmpty()) keptScreenIds += sid }
        }.filter { it.items.isNotEmpty() }.mapIndexed { i, p -> p.copy(index = i) }
        // Neo's default page is a workspace index (screens in id order)
        val homePageIndex = prefs.int("desktop_default_page")?.let { i -> screenIds.getOrNull(i) }
            ?.let { sid -> keptScreenIds.indexOf(sid).takeIf { it >= 0 } }

        val dock = rows.filter { it.container == CONTAINER_HOTSEAT }
            .sortedWith(compareBy({ it.screen }, { it.cellX }, { it.rank }))
            .mapNotNull { convert(it, false) }
            .filter {
                if (it is ImportedItem.Widget) { skipped += ImportNote.WidgetInDock; false } else true
            }

        rows.filter { it.container < 0 && it.container != CONTAINER_DESKTOP && it.container != CONTAINER_HOTSEAT }
            .takeIf { it.isNotEmpty() }?.let { skipped += ImportNote.OtherContainers(it.size) }

        // drawer tabs
        val tabs = ArrayList<ImportedTab>()
        val tabsJson = prefs.string("pref_drawer_tabs") ?: legacy.string("pref_drawer_tabs")
        tabs += parseGroups(tabsJson, ImportedTabOrigin.CUSTOM_TAB, skipped)
        val foldersJson = prefs.string("pref_drawer_folders") ?: legacy.string("pref_drawer_folders")
        tabs += parseGroups(foldersJson, ImportedTabOrigin.DRAWER_FOLDER, skipped)

        val hidden = (prefs.stringSet("drawer_hidden_apps") ?: legacy.stringSet("drawer_hidden_apps")).orEmpty()
            .mapNotNull(NeoStrings::parseComponentKey).toSet()
        val protected = (prefs.stringSet("drawer_protected_apps") ?: legacy.stringSet("drawer_protected_apps")).orEmpty()
            .mapNotNull(NeoStrings::parseComponentKey).sortedBy { it.flattened }
        if (protected.isNotEmpty()) {
            tabs += ImportedTab(
                name = "", apps = protected, hideFromAllApps = true, sensitive = true,
                origin = ImportedTabOrigin.PROTECTED_APPS, selectedByDefault = false,
            )
        }

        val labels = LinkedHashMap<NeoComponent, String>()
        (legacy.string("app_name_map") ?: prefs.string("app_name_map"))?.let { json ->
            runCatching { MiniJson.parse(json) as Map<*, *> }.getOrNull()?.forEach { (k, v) ->
                val c = (k as? String)?.let(NeoStrings::parseComponentKey)
                if (c != null && v is String && v.isNotBlank()) labels[c] = v
            }
        }

        return ImportedLayout(
            pages = pages,
            dock = dock,
            dockColumns = dockCols,
            drawerColumns = prefs.int("drawer_grid_columns"),
            tabs = tabs,
            hiddenApps = hidden,
            customLabels = labels,
            hideDesktopLabels = prefs["desktop_labels_hide"] as? Boolean,
            hideDrawerLabels = prefs["drawer_labels_hide"] as? Boolean,
            skipped = skipped,
            tabConflicts = resolveTabConflicts(tabs).second,
            homePageIndex = homePageIndex,
        )
    }

    /**
     * Makes tab membership exclusive: an app stays in the first tab (list order = Neo's tab order)
     * and is removed from later ones. Returns the cleaned tabs and the conflicts.
     */
    fun resolveTabConflicts(tabs: List<ImportedTab>): Pair<List<ImportedTab>, List<TabConflict>> {
        val firstTab = LinkedHashMap<NeoComponent, String>()
        val removed = LinkedHashMap<NeoComponent, MutableList<String>>()
        val cleaned = tabs.map { t ->
            t.copy(apps = t.apps.filter { c ->
                val owner = firstTab[c]
                if (owner == null) { firstTab[c] = t.name; true } else { removed.getOrPut(c) { mutableListOf() } += t.name; false }
            })
        }
        return cleaned to removed.map { (c, from) -> TabConflict(c, firstTab.getValue(c), from) }
    }

    /**
     * Gives untitled tabs (see [ImportedTab.isUntitled]) a name from [nameFor], e.g. a translated
     * "Folder", "Tab" or "Private" by origin, and works out the tab conflicts again with those names.
     */
    fun nameUntitled(layout: ImportedLayout, nameFor: (ImportedTabOrigin) -> String): ImportedLayout {
        if (layout.tabs.none { it.isUntitled }) return layout
        val tabs = layout.tabs.map { if (it.isUntitled) it.copy(name = nameFor(it.origin)) else it }
        return layout.copy(tabs = tabs, tabConflicts = resolveTabConflicts(tabs).second)
    }

    /** Parses Neo's AppGroups JSON (`{"version":2,"tabs":[…]}`). */
    fun parseGroups(json: String?, origin: ImportedTabOrigin, skipped: MutableList<ImportNote> = ArrayList()): List<ImportedTab> {
        if (json.isNullOrBlank()) return emptyList()
        val root = runCatching { MiniJson.parse(json) as? Map<*, *> }.getOrNull() ?: run {
            skipped += ImportNote.UnreadableDrawerGroups
            return emptyList()
        }
        val groups = root["tabs"] as? List<*> ?: return emptyList()
        return groups.mapNotNull { g ->
            val m = g as? Map<*, *> ?: return@mapNotNull null
            val type = m["type"]?.toString() ?: "-1"
            val title = m["title"] as? String
            when {
                type == "2" || type == "-1" || (origin == ImportedTabOrigin.DRAWER_FOLDER && type == "0") -> {
                    val apps = (m["items"] as? List<*>).orEmpty().mapNotNull { (it as? String)?.let(NeoStrings::parseComponentKey) }
                        .distinct().sortedBy { it.flattened }
                    ImportedTab(
                        name = title.orEmpty(),
                        apps = apps,
                        color = m["color"] as? String,
                        hideFromAllApps = m["hideFromAllApps"] as? Boolean ?: true,
                        origin = origin,
                    )
                }
                type == "4" -> ImportedTab(
                    name = title ?: (m["potName"] as? String).orEmpty(),
                    apps = emptyList(),
                    color = m["color"] as? String,
                    hideFromAllApps = false,
                    origin = ImportedTabOrigin.FLOWERPOT,
                )
                else -> null // profile / all apps / personal / work → Tessera built-in tabs
            }
        }
    }

    private fun Map<String, Any>.int(key: String): Int? = when (val v = this[key]) {
        is Int -> v
        is Long -> v.toInt()
        is String -> v.toIntOrNull()
        else -> null
    }

    private fun Map<String, Any>.string(key: String): String? = this[key] as? String

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any>.stringSet(key: String): Set<String>? = this[key] as? Set<String>
}
