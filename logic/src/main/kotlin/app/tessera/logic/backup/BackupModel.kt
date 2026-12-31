package app.tessera.logic.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * Tessera's own backup (Settings › Backup): one zip file with
 *   manifest.json  – [BackupManifest]
 *   content.json   – [BackupContent]
 *   icons/<name>   – images of custom icons, referenced by [BackupApp.icon]
 *
 * The JSON is Tessera's own, stable description of the layout, not a copy of the database, so a
 * backup imports into later versions whatever their schema. Rules for changing it:
 *  - Adding a field (with a default) keeps [BackupFile.FORMAT]: older readers ignore unknown fields.
 *  - Removing or changing the meaning of a field raises [BackupFile.FORMAT]; readers refuse newer
 *    formats with a clear message, and every later version still reads all older formats.
 *
 * Apps are named by their flattened component plus the user profile ([AppRef]). Item kinds and
 * setting types are strings, so an older reader skips values it doesn't know instead of failing.
 */

@Serializable
data class BackupManifest(
    /** [BackupFile.FORMAT] of the writer. */
    val format: Int,
    val app: String = BackupFile.APP_ID,
    val appVersionName: String = "",
    val appVersionCode: Long = 0,
    /** ISO-8601 instant in UTC, e.g. 2026-12-31T10:15:30Z. */
    val createdAt: String = "",
    /** Room schema version of the database the backup was made from (for diagnosis only). */
    val dbSchemaVersion: Int = 0,
)

/** An app: flattened component name and user profile. */
@Serializable
data class AppRef(
    val component: String,
    /** Profile serial on the phone the backup was made on. */
    val user: Long = 0,
    /** True for work-profile apps: on import they go to this phone's work profile, whatever its serial. */
    val work: Boolean = false,
) {
    val packageName: String get() = component.substringBefore('/')
}

@Serializable
data class BackupContent(
    /** Home pages, leftmost first. */
    val pages: List<BackupPage> = emptyList(),
    /** Index into [pages] of the page Home goes to; null = the first. */
    val homePage: Int? = null,
    /** Dock items; [BackupItem.x] is the position. */
    val dock: List<BackupItem> = emptyList(),
    /** Folders, referenced by index from [BackupItem.folder]. */
    val folders: List<BackupFolder> = emptyList(),
    /** Drawer tabs in their stored order (position = index). */
    val tabs: List<BackupTab> = emptyList(),
    /** Per-app choices: custom name and icon, hidden, themed-icon edits. */
    val apps: List<BackupApp> = emptyList(),
    /** Settings, by their storage key. */
    val settings: List<BackupSetting> = emptyList(),
    /** Hand edits the icon theming no longer learns from ("Reset" in Settings › Icons). */
    val iconBiasExcluded: List<String> = emptyList(),
)

@Serializable
data class BackupPage(
    val rows: Int,
    val cols: Int,
    val items: List<BackupItem> = emptyList(),
)

@Serializable
data class BackupItem(
    /** [ItemKind] value. */
    val type: String,
    val x: Int,
    val y: Int,
    val spanX: Int = 1,
    val spanY: Int = 1,
    /** app: the app; shortcut: the activity of its package (to show and fall back to). */
    val app: AppRef? = null,
    /** folder: index into [BackupContent.folders]. */
    val folder: Int? = null,
    val widget: BackupWidget? = null,
    /** shortcut: the pinned shortcut's id and package. */
    val shortcutId: String? = null,
    val shortcutPackage: String? = null,
    /** shortcut: its label. */
    val label: String? = null,
)

object ItemKind {
    const val APP = "app"
    const val FOLDER = "folder"
    const val WIDGET = "widget"
    const val SHORTCUT = "shortcut"
}

@Serializable
data class BackupWidget(
    /** Flattened provider component. */
    val provider: String,
    val user: Long = 0,
    val work: Boolean = false,
    /** Inner padding in dp. */
    val paddingDp: Int = 0,
    /** Content scale chosen by the user; null = default. */
    val scale: Float? = null,
)

@Serializable
data class BackupFolder(
    val name: String,
    val shape: String = "SQUARE",
    val previewCount: Int = 4,
    val previewLayout: String = "grid",
    /** Top-left cell of the window the Exact preview shows; null = automatic. */
    val previewWindowX: Int? = null,
    val previewWindowY: Int? = null,
    val slots: List<BackupFolderSlot> = emptyList(),
)

/** An app in a folder at its lattice cell (x, y): the cell layout the user sees, kept exactly. */
@Serializable
data class BackupFolderSlot(
    val x: Int,
    val y: Int,
    /** [ItemKind.APP] or [ItemKind.SHORTCUT]. */
    val type: String = ItemKind.APP,
    val app: AppRef,
    val shortcutId: String? = null,
)

@Serializable
data class BackupTab(
    val name: String,
    /** Hidden until revealed. */
    val sensitive: Boolean = false,
    val gesture: String? = null,
    val icon: String? = null,
    /** Its apps don't show in All. */
    val hiddenFromAll: Boolean = false,
    /** Also apps that aren't installed: tabs remember them for a reinstall. */
    val apps: List<BackupTabApp> = emptyList(),
)

@Serializable
data class BackupTabApp(
    val app: AppRef,
    /** Manual order in the tab; null = alphabetical. */
    val position: Int? = null,
)

@Serializable
data class BackupApp(
    val app: AppRef,
    val label: String? = null,
    /** Entry name of the custom icon image in the zip (icons/...). */
    val icon: String? = null,
    val hidden: Boolean = false,
    /** Hand-edited themed icon (ThemeParams.encode()). */
    val themeParams: String? = null,
)

/** One setting: its storage key, value type ([SettingType]) and value. */
@Serializable
data class BackupSetting(
    val key: String,
    val type: String,
    val value: JsonElement,
)
