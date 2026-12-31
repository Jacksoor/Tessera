package app.tessera.logic.tabs

/**
 * Drawer tabs remember the apps sorted into them, also while an app is uninstalled: its
 * membership rows stay, the drawer shows only installed apps, and a reinstall lands the app back in
 * its tabs (without the "new" dot, as the package is known).
 *
 * A reinstalled version may launch through another activity than before. [remap] moves rows
 * of the package whose activity no longer exists to the package's activity, so the app still
 * finds its tab.
 */
object RememberedMembers {
    /** One membership row of the reinstalled package (same user profile). */
    data class Row(val tabId: Long, val componentKey: String, val position: Int?)

    data class Remap(
        /** Rows to delete (their activity is gone). */
        val remove: List<Row>,
        /** Rows to insert instead (same tab and position, the package's activity). */
        val add: List<Row>,
    ) {
        val isEmpty: Boolean get() = remove.isEmpty() && add.isEmpty()
    }

    /**
     * [rows]: the package's membership rows; [launchable]: its launchable activities now
     * (flattened component names, the main one first). A row whose activity is still launchable is
     * kept. A stale row moves to the first launchable activity, unless that tab already holds it,
     * then it is only removed. Nothing changes while the package has no launchable activity.
     */
    fun remap(rows: List<Row>, launchable: List<String>): Remap {
        val target = launchable.firstOrNull() ?: return Remap(emptyList(), emptyList())
        val live = launchable.toSet()
        val stale = rows.filter { it.componentKey !in live }
        if (stale.isEmpty()) return Remap(emptyList(), emptyList())
        val taken = rows.filter { it.componentKey == target }.map { it.tabId }.toMutableSet()
        val add = stale.filter { taken.add(it.tabId) }.map { it.copy(componentKey = target) }
        return Remap(stale, add)
    }
}
