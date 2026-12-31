package app.tessera.launcher.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Apps are identified everywhere by [componentKey] (`ComponentName.flattenToString()`)
 * plus [userSerial] (`UserManager.getSerialNumberForUser`) — see [app.tessera.launcher.data.apps.AppKey].
 */

/** One home screen page. Each screen has its own grid size. */
@Entity(tableName = "screens")
data class ScreenEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Ordering of pages, 0 = leftmost. */
    val position: Int,
    val rows: Int = 6,
    val cols: Int = 4,
)

enum class ItemType { APP, FOLDER, WIDGET, SHORTCUT }

/**
 * An item on a home screen or in the dock.
 * [container] is a [ScreenEntity.id] or [CONTAINER_DOCK]. In the dock, [cellX] is the position.
 */
@Entity(
    tableName = "home_items",
    indices = [Index("container"), Index("folderId")],
)
data class HomeItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val container: Long,
    val type: ItemType,
    val cellX: Int,
    val cellY: Int,
    val spanX: Int = 1,
    val spanY: Int = 1,
    /** APP / SHORTCUT: target component (shortcut: its package's activity or package name). */
    val componentKey: String? = null,
    val userSerial: Long = 0,
    /** FOLDER: id in [FolderEntity]. */
    val folderId: Long? = null,
    /** WIDGET: bound AppWidgetHost id. */
    val appWidgetId: Int? = null,
    /** WIDGET: provider component (for re-binding after restore/import). */
    val widgetProvider: String? = null,
    /** WIDGET: inner padding in dp (free, independent of provider). */
    val widgetPaddingDp: Int = 0,
    /** SHORTCUT: pinned deep shortcut id + package. */
    val shortcutId: String? = null,
    val shortcutPackage: String? = null,
    /** Optional per-item label (shortcuts); apps use [AppOverrideEntity]. */
    val label: String? = null,
) {
    companion object {
        const val CONTAINER_DOCK = -100L
    }
}

enum class FolderShape { CIRCLE, HEXAGON, SQUARE }

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val shape: FolderShape = FolderShape.CIRCLE,
    /** How many app icons the closed folder icon previews (configurable). */
    val previewCount: Int = 4,
    /** Free-form preview layout id owned by the features module (e.g. "grid", "stack"). */
    val previewLayout: String = "grid",
    /**
     * Top-left lattice cell of the window the Exact preview shows, chosen by the user; null = automatic.
     * Both set or both null. A window that no longer holds an app falls back to automatic for display.
     */
    val previewWindowX: Int? = null,
    val previewWindowY: Int? = null,
)

/**
 * Persisted folder slot: an app occupies [slotIndex] of the folder's stable spiral layout.
 * Adding apps never moves existing slots.
 */
@Entity(
    tableName = "folder_slots",
    primaryKeys = ["folderId", "slotIndex"],
    foreignKeys = [ForeignKey(
        entity = FolderEntity::class,
        parentColumns = ["id"],
        childColumns = ["folderId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("folderId")],
)
data class FolderSlotEntity(
    val folderId: Long,
    val slotIndex: Int,
    val type: ItemType = ItemType.APP,
    val componentKey: String,
    val userSerial: Long = 0,
    val shortcutId: String? = null,
)

@Entity(tableName = "drawer_tabs")
data class DrawerTabEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val position: Int,
    /** Hidden until the secret gesture is drawn. */
    val sensitive: Boolean = false,
    /** Gesture shape id (e.g. "Z", "DIAMOND", "N"); interpretation owned by :logic. */
    val gesture: String? = null,
    /** Optional accent/icon name. */
    val icon: String? = null,
)

@Entity(
    tableName = "tab_membership",
    primaryKeys = ["tabId", "componentKey", "userSerial"],
    foreignKeys = [ForeignKey(
        entity = DrawerTabEntity::class,
        parentColumns = ["id"],
        childColumns = ["tabId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("tabId"), Index(value = ["componentKey", "userSerial"])],
)
data class TabMembershipEntity(
    val tabId: Long,
    val componentKey: String,
    val userSerial: Long = 0,
    /** Manual sort order within the tab; null = alphabetical. */
    val position: Int? = null,
)

@Entity(tableName = "app_overrides", primaryKeys = ["componentKey", "userSerial"])
data class AppOverrideEntity(
    val componentKey: String,
    val userSerial: Long = 0,
    val customLabel: String? = null,
    /**
     * Custom icon image: "local:<file>" in filesDir/custom_icons (since 0.1.59, see CustomIconRefs),
     * or a picked content:// uri from older versions until the start-up migration copies it.
     */
    val customIconUri: String? = null,
    /** Hidden from the drawer entirely. */
    val hidden: Boolean = false,
    /** Unused since v3 (was: Auto/Themed/Original). Kept so the v2->v3 migration stays additive. */
    val iconStyle: String? = null,
    /** Per-app themed-icon parameters (ThemeParams.encode()); null = auto-tuned. (schema v3) */
    val themeParams: String? = null,
)

/**
 * "New / uncategorized" marker. Present while the app has not been sorted into a tab
 * by the user. [suggestedTabId] is filled by the categorization heuristics.
 */
@Entity(tableName = "new_apps", primaryKeys = ["componentKey", "userSerial"])
data class NewAppEntity(
    val componentKey: String,
    val userSerial: Long = 0,
    val detectedAt: Long = System.currentTimeMillis(),
    val suggestedTabId: Long? = null,
)
