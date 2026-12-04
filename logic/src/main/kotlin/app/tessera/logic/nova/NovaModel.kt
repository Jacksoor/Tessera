package app.tessera.logic.nova

// ---------- raw, as read from a Nova Launcher backup (see docs/nova-import.md) ----------

/** One row of Nova's `favorites` table (desktop, dock, folder children, drawer-group members). */
data class NovaFavoriteRow(
    val id: Long,
    val title: String?,
    val intent: String?,
    val container: Long,
    val screen: Long,
    val cellX: Int,
    val cellY: Int,
    val spanX: Int = 1,
    val spanY: Int = 1,
    val itemType: Int,
    val appWidgetProvider: String? = null,
    /** Android user id of the item's profile; Nova writes -1 for the main user (normalised to 0). */
    val profileId: Long = 0,
    /** Order inside a folder; -1 when the column is missing. */
    val rank: Int = -1,
    /** Bits: 1 custom icon, 2 custom title, 4 swipe to open. */
    val novaFlags: Int = 0,
    /** True when Nova stored a half-cell position or span (sub-grid); cells above are floored, spans rounded up. */
    val halfCell: Boolean = false,
) {
    val hasCustomTitle: Boolean get() = novaFlags and FLAG_CUSTOM_TITLE != 0

    companion object {
        const val CONTAINER_DESKTOP = -100L
        const val CONTAINER_DOCK = -101L
        /** Containers `<= -200` hold the members of drawer group `-200 - container`. */
        const val CONTAINER_DRAWER_GROUP_BASE = -200L
        const val TYPE_APP = 0
        const val TYPE_SHORTCUT = 1
        const val TYPE_FOLDER = 2
        const val TYPE_APPWIDGET = 4
        const val TYPE_DEEP_SHORTCUT = 6
        const val FLAG_CUSTOM_TITLE = 2
    }
}

/** A drawer tab or drawer folder (`drawer_groups`). */
data class NovaDrawerGroup(
    val id: Long,
    val title: String?,
    /** e.g. `TAB_APP_GROUP`, `FOLDER_APP_GROUP` (kept verbatim). */
    val groupType: String?,
    val tabOrder: Int,
    /** 1 = hide the group's apps from the main (all apps) list. */
    val hideApps: Boolean,
)

/** Membership row of `appgroups`: `component` like `pkg/cls#-1`. */
data class NovaAppGroupRow(val groupId: Long, val component: String)

/** Row of `allapps` (Nova's drawer cache; `title` may be a user-set label). */
data class NovaAllAppsRow(val component: String, val profileId: Long, val title: String?, val hidden: Boolean? = null)

/** Everything read from the backup. Any part may be missing (empty). */
data class NovaBackup(
    val favorites: List<NovaFavoriteRow>,
    /** Legacy `workspaceScreens`: screen ids in page order; null when the table is absent. */
    val screenOrder: List<Long>? = null,
    val drawerGroups: List<NovaDrawerGroup> = emptyList(),
    val appGroups: List<NovaAppGroupRow> = emptyList(),
    val allApps: List<NovaAllAppsRow> = emptyList(),
    /** Parsed shared-prefs XML (`nova.xml` / `com.teslacoilsw.launcher_preferences.xml`). */
    val prefs: Map<String, Any> = emptyMap(),
    /** Table names present in the DB, for the summary and diagnostics. */
    val tables: Set<String> = emptySet(),
)
