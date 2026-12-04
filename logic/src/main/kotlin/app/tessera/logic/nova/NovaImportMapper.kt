package app.tessera.logic.nova

import app.tessera.logic.neo.ImportNote
import app.tessera.logic.neo.ImportedItem
import app.tessera.logic.neo.ImportedLayout
import app.tessera.logic.neo.ImportedPage
import app.tessera.logic.neo.ImportedPlacement
import app.tessera.logic.neo.ImportedTab
import app.tessera.logic.neo.ImportedTabOrigin
import app.tessera.logic.neo.NeoComponent
import app.tessera.logic.neo.NeoImportMapper
import app.tessera.logic.neo.NeoStrings
import app.tessera.logic.nova.NovaFavoriteRow.Companion.CONTAINER_DESKTOP
import app.tessera.logic.nova.NovaFavoriteRow.Companion.CONTAINER_DOCK
import app.tessera.logic.nova.NovaFavoriteRow.Companion.CONTAINER_DRAWER_GROUP_BASE

/**
 * Maps a parsed Nova Launcher backup to Tessera's neutral [ImportedLayout] (the same model as the
 * NeoLauncher import, so preview and writing are shared). Pure, no Android. See docs/nova-import.md.
 */
object NovaImportMapper {

    const val DEFAULT_ROWS = 5
    const val DEFAULT_COLUMNS = 5
    const val DEFAULT_DOCK = 5
    private const val NOVA_PACKAGE = "com.teslacoilsw.launcher"
    private val GRID = Regex("""^\s*(\d+)\s*[x×]\s*(\d+)""")

    /** Desktop grid as (columns, rows): `desktop_grid_cols`/`_rows`, else `desktop_grid` = "<rows>x<cols>[ subgrid]". */
    fun desktopGrid(prefs: Map<String, Any>): Pair<Int?, Int?> {
        val parsed = (prefs["desktop_grid"] as? String)?.let { GRID.find(it) }
        val rows = prefs.int("desktop_grid_rows") ?: parsed?.groupValues?.get(1)?.toIntOrNull()
        val cols = prefs.int("desktop_grid_cols") ?: parsed?.groupValues?.get(2)?.toIntOrNull()
        return cols to rows
    }

    fun drawerColumns(prefs: Map<String, Any>): Int? =
        prefs.int("drawer_app_grid_cols") ?: (prefs["drawer_grid"] as? String)?.let { GRID.find(it) }?.groupValues?.get(2)?.toIntOrNull()

    fun map(backup: NovaBackup): ImportedLayout {
        val prefs = backup.prefs
        val skipped = ArrayList<ImportNote>()
        val rows = backup.favorites
        val labels = LinkedHashMap<NeoComponent, String>()

        val children = rows.filter { it.container >= 0 }.groupBy { it.container }
        val folderIds = rows.filter { it.itemType == NovaFavoriteRow.TYPE_FOLDER }.map { it.id }.toSet()
        children.keys.filter { it !in folderIds }.forEach { skipped += ImportNote.UnknownContainer(children.getValue(it).size, it) }

        fun component(row: NovaFavoriteRow): NeoComponent? {
            val intent = row.intent ?: return null
            return NeoStrings.intentComponent(intent, row.profileId)?.let { it.copy(className = it.className.substringBefore('#')) }
        }

        fun isNovaAction(row: NovaFavoriteRow): Boolean {
            val i = row.intent ?: return false
            return NOVA_PACKAGE in i || "S.LAUNCHER_ACTION" in i
        }

        fun convert(row: NovaFavoriteRow, inFolder: Boolean): ImportedItem? {
            val label = row.title?.takeIf { it.isNotBlank() }
            return when {
                row.itemType == NovaFavoriteRow.TYPE_FOLDER -> {
                    if (inFolder) { skipped += ImportNote.NestedFolder(label ?: row.id.toString()); return null }
                    val kids = children[row.id].orEmpty()
                        .sortedWith(compareBy({ if (it.rank >= 0) it.rank else it.cellY * 16 + it.cellX }, { it.id }))
                        .mapNotNull { convert(it, inFolder = true) }
                    if (kids.isEmpty()) { skipped += ImportNote.EmptyFolder(label ?: row.id.toString()); null }
                    else ImportedItem.Folder(label ?: "", kids)
                }
                row.itemType == NovaFavoriteRow.TYPE_APPWIDGET || (row.appWidgetProvider != null && row.itemType != NovaFavoriteRow.TYPE_APP) -> {
                    if (inFolder) return null
                    val p = row.appWidgetProvider?.let { NeoStrings.parseComponent(it, row.profileId) }
                    if (p == null) { skipped += ImportNote.WidgetWithoutProvider; null } else ImportedItem.Widget(p)
                }
                row.itemType == NovaFavoriteRow.TYPE_DEEP_SHORTCUT ||
                    (row.itemType == NovaFavoriteRow.TYPE_SHORTCUT && row.intent?.contains("S.shortcut_id=") == true) -> {
                    val ex = row.intent?.let(NeoStrings::intentExtras).orEmpty()
                    val pkg = ex["package"] ?: ex["component"]?.substringBefore('/')
                    val id = ex["S.shortcut_id"]
                    if (pkg == null || id == null) { skipped += ImportNote.ShortcutWithoutId(label ?: row.id.toString()); null }
                    else ImportedItem.DeepShortcut(pkg, id, label, row.profileId)
                }
                row.itemType == NovaFavoriteRow.TYPE_SHORTCUT -> {
                    if (isNovaAction(row)) { skipped += ImportNote.LauncherAction(label ?: row.id.toString()); null }
                    else row.intent?.let { ImportedItem.LegacyShortcut(it, label, row.profileId) }
                }
                row.itemType == NovaFavoriteRow.TYPE_APP -> {
                    val c = component(row)
                    if (c == null) { skipped += ImportNote.AppWithoutComponent(label ?: row.id.toString()); null }
                    else {
                        if (row.hasCustomTitle && label != null) labels.putIfAbsent(c, label)
                        ImportedItem.App(c)
                    }
                }
                else -> { skipped += ImportNote.UnsupportedItem(row.itemType, label ?: row.id.toString()); null }
            }
        }

        // ---- desktop: pages in workspaceScreens order if present, else by ascending (sparse) screen id
        val desktopRows = rows.filter { it.container == CONTAINER_DESKTOP }
        val (prefCols, prefRows) = desktopGrid(prefs)
        // whole-cell items decide whether the grid must grow; half-cell (sub-grid) items are fitted in
        val whole = desktopRows.filter { !it.halfCell }
        val cols = maxOf(prefCols ?: DEFAULT_COLUMNS, whole.maxOfOrNull { it.cellX + it.spanX } ?: 0)
        val gridRows = maxOf(prefRows ?: DEFAULT_ROWS, whole.maxOfOrNull { it.cellY + it.spanY } ?: 0)
        val used = desktopRows.map { it.screen }.distinct()
        val order = backup.screenOrder
        val screenIds = if (order != null) order.filter { it in used } + used.filter { it !in order }.sorted() else used.sorted()
        val keptScreenIds = ArrayList<Long>()
        var moved = 0
        val pages = screenIds.mapNotNull { sid ->
            val placed = ArrayList<ImportedPlacement>()
            val grid = CellGrid(cols, gridRows)
            // whole-cell items keep their cells; then half-cell items take the nearest free spot
            desktopRows.filter { it.screen == sid }
                .sortedWith(compareBy({ it.halfCell }, { it.cellY }, { it.cellX }))
                .forEach { r ->
                    val item = convert(r, false) ?: return@forEach
                    val sx = r.spanX.coerceAtMost(cols)
                    val sy = r.spanY.coerceAtMost(gridRows)
                    val spot = grid.nearestFree(r.cellX.coerceIn(0, cols - sx), r.cellY.coerceIn(0, gridRows - sy), sx, sy)
                    if (spot == null) { skipped += ImportNote.NoRoomOnPage(r.title?.takeIf { it.isNotBlank() } ?: r.id.toString()); return@forEach }
                    grid.occupy(spot.first, spot.second, sx, sy)
                    if (r.halfCell || spot != r.cellX to r.cellY || sx != r.spanX || sy != r.spanY) moved++
                    placed += ImportedPlacement(item, spot.first, spot.second, sx, sy)
                }
            val items = placed.sortedWith(compareBy({ it.cellY }, { it.cellX }))
            if (items.isEmpty()) null else { keptScreenIds += sid; ImportedPage(0, cols, gridRows, items) }
        }.mapIndexed { i, p -> p.copy(index = i) }
        if (moved > 0) skipped += ImportNote.MovedToWholeCell(moved)
        if (prefCols != null && cols > prefCols || prefRows != null && gridRows > prefRows) {
            skipped += ImportNote.GridEnlarged(cols, gridRows, prefCols, prefRows)
        }
        // desktop_default_page: an index when it fits, else a screen id
        val homePageIndex = prefs.int("desktop_default_page")?.let { d ->
            val sid = if (d in screenIds.indices) screenIds[d] else d.toLong().takeIf { it in screenIds }
            sid?.let { keptScreenIds.indexOf(it).takeIf { i -> i >= 0 } }
        }

        // ---- dock: first dock page only, ordered by slot
        val dockRows = rows.filter { it.container == CONTAINER_DOCK }
        val firstDockPage = dockRows.minOfOrNull { it.screen }
        val extraDock = dockRows.count { it.screen != firstDockPage }
        if (extraDock > 0) skipped += ImportNote.FurtherDockPages(extraDock)
        val dock = dockRows.filter { it.screen == firstDockPage }
            .sortedWith(compareBy({ it.cellX }, { it.rank }, { it.id }))
            .mapNotNull { convert(it, false) }
            .filter { if (it is ImportedItem.Widget) { skipped += ImportNote.WidgetInDock; false } else true }
        val dockCols = maxOf(prefs.int("dock_grid_cols") ?: DEFAULT_DOCK, dock.size)

        // ---- drawer groups: tabs and drawer folders, in tab order; members from favorites or appgroups
        val tabs = ArrayList<ImportedTab>()
        val hidden = LinkedHashSet<NeoComponent>()
        for (g in backup.drawerGroups.sortedWith(compareBy({ it.tabOrder }, { it.id }))) {
            val fromFavorites = rows.filter { it.container == CONTAINER_DRAWER_GROUP_BASE - g.id }.mapNotNull(::component)
            val members = (fromFavorites.ifEmpty {
                backup.appGroups.filter { it.groupId == g.id }.mapNotNull { NeoStrings.parseComponentKey(it.component) }
                    .map { it.copy(userSerial = it.userSerial.coerceAtLeast(0)) }
            }).distinct().sortedBy { it.flattened }
            val type = g.groupType.orEmpty().uppercase()
            when {
                type == "TAB_APPS" -> Unit // Nova's own "Apps" tab = Tessera's built-in All
                "HIDDEN" in type -> hidden += members
                else -> tabs += ImportedTab(
                    name = g.title?.takeIf { it.isNotBlank() } ?: if ("FOLDER" in type) "Folder" else "Tab",
                    apps = members,
                    hideFromAllApps = g.hideApps,
                    origin = if ("FOLDER" in type) ImportedTabOrigin.DRAWER_FOLDER else ImportedTabOrigin.CUSTOM_TAB,
                )
            }
        }
        rows.filter { it.container <= CONTAINER_DRAWER_GROUP_BASE }.map { CONTAINER_DRAWER_GROUP_BASE - it.container }.distinct()
            .filter { gid -> backup.drawerGroups.none { it.id == gid } }
            .takeIf { it.isNotEmpty() }?.let { skipped += ImportNote.DrawerGroupsWithoutRow(it.size) }

        // ---- drawer app rows: explicit hidden flag; titles are only candidates (the app keeps those
        // that differ from the installed label)
        backup.allApps.forEach { a ->
            val c = NeoStrings.parseComponentKey(a.component)?.let { it.copy(userSerial = a.profileId.coerceAtLeast(0)) } ?: return@forEach
            if (a.hidden == true) hidden += c
            a.title?.takeIf { it.isNotBlank() }?.let { labels.putIfAbsent(c, it) }
        }

        rows.filter { it.container < 0 && it.container > CONTAINER_DRAWER_GROUP_BASE && it.container != CONTAINER_DESKTOP && it.container != CONTAINER_DOCK }
            .takeIf { it.isNotEmpty() }?.let { skipped += ImportNote.OtherContainers(it.size) }

        return ImportedLayout(
            pages = pages,
            dock = dock,
            dockColumns = dockCols,
            drawerColumns = drawerColumns(prefs),
            tabs = tabs,
            hiddenApps = hidden,
            customLabels = labels,
            hideDesktopLabels = null,
            hideDrawerLabels = null,
            skipped = skipped,
            homePageIndex = homePageIndex,
            tabConflicts = NeoImportMapper.resolveTabConflicts(tabs).second,
        )
    }

    private fun Map<String, Any>.int(key: String): Int? = when (val v = this[key]) {
        is Int -> v
        is Long -> v.toInt()
        is String -> v.toIntOrNull()
        else -> null
    }
}

/** Occupancy of one page, for fitting imported items without overlaps. */
private class CellGrid(val cols: Int, val rows: Int) {
    private val used = Array(rows) { BooleanArray(cols) }

    fun fits(x: Int, y: Int, sx: Int, sy: Int): Boolean {
        if (x < 0 || y < 0 || x + sx > cols || y + sy > rows) return false
        for (yy in y until y + sy) for (xx in x until x + sx) if (used[yy][xx]) return false
        return true
    }

    fun occupy(x: Int, y: Int, sx: Int, sy: Int) {
        for (yy in y until y + sy) for (xx in x until x + sx) used[yy][xx] = true
    }

    /** The free spot closest to (x, y) (squared distance, then reading order), or null when full. */
    fun nearestFree(x: Int, y: Int, sx: Int, sy: Int): Pair<Int, Int>? {
        if (fits(x, y, sx, sy)) return x to y
        var best: Pair<Int, Int>? = null
        var bestD = Int.MAX_VALUE
        for (yy in 0..rows - sy) for (xx in 0..cols - sx) {
            if (!fits(xx, yy, sx, sy)) continue
            val d = (xx - x) * (xx - x) + (yy - y) * (yy - y)
            if (d < bestD) { bestD = d; best = xx to yy }
        }
        return best
    }
}
