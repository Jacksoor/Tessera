package app.tessera.logic.tabs

/**
 * Drawer tab order. "All" is not a stored tab. The stored tabs form two groups, visible
 * (non-sensitive) and sensitive, each ordered by position. The sensitive group sits on one [Side]
 * of the visible tabs: RIGHT (default) = after the last tab; LEFT = before "All". The reveal pull
 * happens on that side. A tab only moves within its own group; after a move every tab gets
 * position = its display index (positions only matter relative to the tab's own group).
 */
object TabOrder {
    data class Tab(val id: Long, val position: Int, val sensitive: Boolean)

    enum class Side {
        LEFT, RIGHT;

        val key: String get() = name.lowercase()

        companion object {
            /** Parses the stored setting ("left" | "right"); anything else is RIGHT. */
            fun fromKey(value: String?): Side = if (value?.trim()?.lowercase() == "left") LEFT else RIGHT
        }
    }

    private fun byPosition(tabs: List<Tab>) = tabs.sortedWith(compareBy<Tab>({ it.position }, { it.id }))

    /**
     * Display order of the stored tabs (left to right, "All" not included): RIGHT = visible then
     * sensitive; LEFT = sensitive then visible. Each group by position (ties by id).
     */
    fun display(tabs: List<Tab>, side: Side = Side.RIGHT): List<Tab> {
        val sorted = byPosition(tabs)
        val visible = sorted.filter { !it.sensitive }
        val hidden = sorted.filter { it.sensitive }
        return if (side == Side.LEFT) hidden + visible else visible + hidden
    }

    /**
     * The drawer pages left to right as tab ids, null standing for "All": the visible tabs follow
     * All; the sensitive tabs in [unlocked] sit after the last tab (RIGHT) or before All (LEFT).
     */
    fun pages(tabs: List<Tab>, unlocked: Set<Long>, side: Side = Side.RIGHT): List<Long?> {
        val sorted = byPosition(tabs)
        val visible = sorted.filter { !it.sensitive }.map { it.id }
        val revealed = sorted.filter { it.sensitive && it.id in unlocked }.map { it.id }
        return if (side == Side.LEFT) revealed + listOf(null) + visible else listOf(null) + visible + revealed
    }

    /**
     * The revealed tab the drawer lands on after a reveal: the sensitive tab nearest to the visible
     * ones, i.e. the first one on the RIGHT side and the last one (next to All) on the LEFT side.
     * Null when there is no sensitive tab.
     */
    fun revealLanding(tabs: List<Tab>, side: Side = Side.RIGHT): Long? {
        val hidden = byPosition(tabs).filter { it.sensitive }
        return (if (side == Side.LEFT) hidden.lastOrNull() else hidden.firstOrNull())?.id
    }

    /** Ids in display order with [id] moved one step left (-1) or right (+1) inside its group; null if it can't. */
    fun step(tabs: List<Tab>, id: Long, direction: Int, side: Side = Side.RIGHT): List<Long>? {
        val order = display(tabs, side)
        val from = order.indexOfFirst { it.id == id }
        if (from < 0) return null
        return move(tabs, from, from + direction.coerceIn(-1, 1), side)
    }

    /** True when [id] can move one step in [direction] inside its group. */
    fun canStep(tabs: List<Tab>, id: Long, direction: Int, side: Side = Side.RIGHT): Boolean =
        step(tabs, id, direction, side) != null

    /**
     * Ids in display order after moving the tab at display index [from] to [to]; null when [to] is
     * out of range, equal, or in the other group (the groups never mix).
     */
    fun move(tabs: List<Tab>, from: Int, to: Int, side: Side = Side.RIGHT): List<Long>? {
        val order = display(tabs, side)
        if (from !in order.indices || to !in order.indices || from == to) return null
        if (order[from].sensitive != order[to].sensitive) return null
        val ids = order.map { it.id }.toMutableList()
        ids.add(to, ids.removeAt(from))
        return ids
    }

    /** New positions (id → position) for [ids] in that order; only the ids whose position changes. */
    fun positions(tabs: List<Tab>, ids: List<Long>): Map<Long, Int> {
        val current = tabs.associate { it.id to it.position }
        return ids.withIndex().filter { (i, id) -> current[id] != i }.associate { (i, id) -> id to i }
    }
}
