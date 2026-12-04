package app.tessera.logic.folder

/**
 * Stable slot assignment for folder contents. Slots are persisted with each folder item;
 * these functions never renumber existing entries.
 *
 * Rules:
 * - adding takes the smallest free slot index (fills gaps first, then spirals outwards);
 * - removing simply frees the slot (others don't move);
 * - an explicit [move] onto an occupied slot swaps the two items;
 * - [compact] is the only operation that renumbers, and is meant for an explicit user action.
 */
object FolderSlots {

    fun nextFreeSlot(occupied: Collection<Int>): Int {
        val set = occupied as? Set<Int> ?: occupied.toHashSet()
        var i = 0
        while (i in set) i++
        return i
    }

    /** Returns a new map with [key] added at the next free slot (no-op if already present). */
    fun <K> add(slots: Map<K, Int>, key: K): Map<K, Int> {
        if (key in slots) return slots
        return slots + (key to nextFreeSlot(slots.values.toHashSet()))
    }

    fun <K> addAll(slots: Map<K, Int>, keys: Iterable<K>): Map<K, Int> =
        keys.fold(slots) { acc, k -> add(acc, k) }

    fun <K> remove(slots: Map<K, Int>, key: K): Map<K, Int> = slots - key

    /** Move [key] to [target]; if another item lives there, it takes [key]'s old slot. */
    fun <K> move(slots: Map<K, Int>, key: K, target: Int): Map<K, Int> {
        require(target >= 0)
        val from = slots[key] ?: return slots
        if (from == target) return slots
        val other = slots.entries.firstOrNull { it.value == target }?.key
        val out = slots.toMutableMap()
        out[key] = target
        if (other != null) out[other] = from
        return out
    }

    /** Renumber to 0..n-1 keeping relative order. Only for explicit "tidy up". */
    fun <K> compact(slots: Map<K, Int>): Map<K, Int> =
        slots.entries.sortedBy { it.value }.mapIndexed { i, e -> e.key to i }.toMap()

    /** Keys ordered by slot (useful for previews: first N apps). */
    fun <K> ordered(slots: Map<K, Int>): List<K> = slots.entries.sortedBy { it.value }.map { it.key }
}
