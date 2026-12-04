package app.tessera.logic.neo

// ---------- raw, as parsed from the NeoLauncher backup (see docs/neo-import.md) ----------

data class NeoBackupMeta(val version: Int, val name: String, val contents: Int, val timestamp: String) {
    val hasHomeScreen get() = contents and INCLUDE_HOME_SCREEN != 0
    val hasSettings get() = contents and INCLUDE_SETTINGS != 0

    companion object {
        const val INCLUDE_HOME_SCREEN = 1
        const val INCLUDE_SETTINGS = 2
        const val INCLUDE_WALLPAPER = 4
        const val INCLUDE_DATABASES = 8
    }
}

/** One row of Launcher3's `favorites` table. */
data class NeoFavoriteRow(
    val id: Long,
    val title: String?,
    val intent: String?,
    val container: Long,
    val screen: Long,
    val cellX: Int,
    val cellY: Int,
    val spanX: Int,
    val spanY: Int,
    val itemType: Int,
    val appWidgetProvider: String? = null,
    val profileId: Long = 0,
    val rank: Int = 0,
) {
    companion object {
        const val CONTAINER_DESKTOP = -100L
        const val CONTAINER_HOTSEAT = -101L
        const val TYPE_APP = 0
        const val TYPE_SHORTCUT = 1
        const val TYPE_FOLDER = 2
        const val TYPE_APPWIDGET = 4
        const val TYPE_CUSTOM_APPWIDGET = 5
        const val TYPE_DEEP_SHORTCUT = 6
        const val TYPE_APP_PAIR = 10
    }
}

/** Everything read from the zip. Any part may be missing. */
data class NeoBackup(
    val meta: NeoBackupMeta?,
    val favorites: List<NeoFavoriteRow>,
    /** Parsed `neo_launcher.preferences_pb`. */
    val prefs: Map<String, Any> = emptyMap(),
    /** Parsed `com.android.launcher3.prefs.xml`. */
    val legacyPrefs: Map<String, Any> = emptyMap(),
)

/** Package/class/user-serial triple (user is the profile serial number, 0 = main). */
data class NeoComponent(val packageName: String, val className: String, val userSerial: Long = 0) {
    val flattened: String get() = "$packageName/$className"
}

// ---------- neutral result model, consumed by the app's importer ----------

sealed interface ImportedItem {
    data class App(val component: NeoComponent) : ImportedItem
    data class DeepShortcut(val packageName: String, val shortcutId: String, val title: String?, val userSerial: Long) : ImportedItem
    data class LegacyShortcut(val intentUri: String, val title: String?, val userSerial: Long) : ImportedItem
    /** Children ordered by Neo rank; their index is the Tessera folder slot. */
    data class Folder(val title: String, val children: List<ImportedItem>) : ImportedItem
    data class Widget(val provider: NeoComponent) : ImportedItem
}

data class ImportedPlacement(val item: ImportedItem, val cellX: Int, val cellY: Int, val spanX: Int = 1, val spanY: Int = 1)

data class ImportedPage(val index: Int, val columns: Int, val rows: Int, val items: List<ImportedPlacement>)

enum class ImportedTabOrigin { CUSTOM_TAB, DRAWER_FOLDER, FLOWERPOT, PROTECTED_APPS }

data class ImportedTab(
    /** The tab's name from the backup; empty when it has none (the app names it, see [NeoImportMapper.nameUntitled]). */
    val name: String,
    /** In Neo the tab content is a set; we keep it sorted by component for determinism. */
    val apps: List<NeoComponent>,
    val color: String? = null,
    val hideFromAllApps: Boolean = true,
    val sensitive: Boolean = false,
    val origin: ImportedTabOrigin = ImportedTabOrigin.CUSTOM_TAB,
    /** Suggested default for the import UI checkbox. */
    val selectedByDefault: Boolean = true,
) {
    val isUntitled: Boolean get() = name.isBlank()
}

/** An app that Neo had in several tabs. Tessera membership is exclusive: it stays in [keptIn] (first by Neo order). */
data class TabConflict(val component: NeoComponent, val keptIn: String, val removedFrom: List<String>)

data class ImportedLayout(
    val pages: List<ImportedPage>,
    /** Dock items in order; index = position. */
    val dock: List<ImportedItem>,
    val dockColumns: Int,
    val drawerColumns: Int?,
    val tabs: List<ImportedTab>,
    val hiddenApps: Set<NeoComponent>,
    val customLabels: Map<NeoComponent, String>,
    val hideDesktopLabels: Boolean?,
    val hideDrawerLabels: Boolean?,
    /** Things that could not be imported as they were (the app words them). */
    val skipped: List<ImportNote>,
    /** Index into [pages] of Neo's default (home) page (`desktop_default_page`), null if unknown or empty. */
    val homePageIndex: Int? = null,
    /** Apps in more than one tab (tabs themselves are left unresolved; see [NeoImportMapper.resolveTabConflicts]). */
    val tabConflicts: List<TabConflict> = emptyList(),
)

/**
 * A note on something an import left out or changed. Plain data: the app turns it into text in the
 * user's language. [name] is the item's title from the backup, or its row id when it has none.
 */
sealed interface ImportNote {
    data class UnknownContainer(val count: Int, val container: Long) : ImportNote
    data class AppWithoutComponent(val name: String) : ImportNote
    data class ShortcutWithoutId(val name: String) : ImportNote
    data class NestedFolder(val name: String) : ImportNote
    data class EmptyFolder(val name: String) : ImportNote
    data object WidgetWithoutProvider : ImportNote
    data class AppPair(val name: String) : ImportNote
    data class UnsupportedItem(val type: Int, val name: String) : ImportNote
    data object WidgetInDock : ImportNote
    /** Items in containers Tessera has no counterpart for (Neo's predictions, Nova's others). */
    data class OtherContainers(val count: Int) : ImportNote
    data object UnreadableDrawerGroups : ImportNote
    data class LauncherAction(val name: String) : ImportNote
    data class NoRoomOnPage(val name: String) : ImportNote
    /** Items on half cells or overlapping others, moved to the nearest whole cell. */
    data class MovedToWholeCell(val count: Int) : ImportNote
    data class GridEnlarged(val columns: Int, val rows: Int, val sourceColumns: Int?, val sourceRows: Int?) : ImportNote
    data class FurtherDockPages(val count: Int) : ImportNote
    data class DrawerGroupsWithoutRow(val count: Int) : ImportNote
}
