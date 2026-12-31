package app.tessera.logic.folder

/**
 * "Tidy up" for a folder: closes gaps with the fewest moves and keeps the arrangement the user made.
 *
 * 1. The main block is the largest group of apps connected side by side (ties: the one nearest the
 *    origin pair). Its apps never move (see 5 for the one exception).
 * 2. Fully empty rows and columns between apps collapse toward the main block; the order of the apps
 *    in every row and column stays.
 * 3. Apps still detached from the block move, nearest first: into a hole if there is one, else into
 *    the nearest free cell next to the block (ties: inside the block's bounds).
 * 4. Holes left inside the block are filled one by one, each move taking the nearest app whose
 *    departure closes a hole without opening another or splitting the block, preferring apps on the
 *    shortest partial outer row or column. An app moves at most once.
 * 5. If the result no longer touches the origin pair (the folder's anchor), everything shifts as a
 *    whole so it does, so new apps keep landing next to the block.
 *
 * A hole is an empty cell with apps on both sides of it in its row or in its column: a notch at the
 * corner or a short outer row is no hole, so a folder laid out by [FolderLattice.nextCell] is tidy.
 */
object FolderTidy {

    /** The apps of [cells] that move, with their new cells. Empty when the folder is already tidy. */
    fun <K> tidy(cells: Map<K, Cell>, room: Room = Room.UNLIMITED): Map<K, Cell> {
        if (cells.size < 2) return emptyMap()
        val pos = LinkedHashMap(cells)

        // 1. main block
        val main = components(pos.values.toSet())
            .maxWith(compareBy<Set<Cell>>({ it.size }, { -it.minOf { c -> FolderLattice.rank(c) } }))
        val anchor = main.minBy { FolderLattice.rank(it) }

        // 2. empty rows and columns collapse toward the main block (whose lines are all used)
        val xs = collapse(pos.values.map { it.x }.toSet(), main.minOf { it.x }, main.maxOf { it.x })
        val ys = collapse(pos.values.map { it.y }.toSet(), main.minOf { it.y }, main.maxOf { it.y })
        for (k in pos.keys) pos[k] = pos.getValue(k).let { Cell(xs.getValue(it.x), ys.getValue(it.y)) }

        // 3. detached apps join the block
        val moved = HashSet<K>()
        while (true) {
            val occupied = pos.values.toSet()
            val block = componentOf(anchor, occupied)
            val detached = pos.filterValues { it !in block }
            if (detached.isEmpty()) break
            val holes = holes(block)
            val bounds = Bounds.of(block)
            val targets = holes.ifEmpty { adjacentFree(block, occupied) }
            var best: Pair<K, Cell>? = null
            var bestScore: Score? = null
            for ((k, from) in detached) for (to in targets) {
                if (!room.fits(occupied - from + to)) continue
                val score = Score(0, dist2(from, to), if (bounds.contains(to)) 0 else 1, -FolderLattice.rank(from), FolderLattice.rank(to))
                if (bestScore == null || score < bestScore) { best = k to to; bestScore = score }
            }
            val (k, to) = best ?: break // nothing fits: leave the rest where they are
            pos[k] = to
            moved += k
        }

        // 4. holes inside the block
        while (true) {
            val occupied = pos.values.toSet()
            val holes = holes(occupied)
            if (holes.isEmpty()) break
            val connected = components(occupied).size == 1
            var best: Pair<K, Cell>? = null
            var bestScore: Score? = null
            for ((k, from) in pos) {
                if (k in moved) continue
                val partial = partialOuterLine(from, occupied)
                for (to in holes) {
                    val after = occupied - from + to
                    if (holes(after).size >= holes.size) continue
                    if (connected && components(after).size != 1) continue
                    val score = Score(partial, dist2(from, to), 0, -FolderLattice.rank(from), FolderLattice.rank(to))
                    if (bestScore == null || score < bestScore) { best = k to to; bestScore = score }
                }
            }
            val (k, to) = best ?: break
            pos[k] = to
            moved += k
        }

        // 5. keep the origin pair inside the folder's bounds
        val b = Bounds.of(pos.values)
        val dx = when { b.minX > 0 -> -b.minX; b.maxX < 0 -> -b.maxX; else -> 0 }
        val dy = when { b.minY > 0 -> -b.minY; b.maxY < 0 -> -b.maxY; else -> 0 }
        if (dx != 0 || dy != 0) for (k in pos.keys) pos[k] = pos.getValue(k).let { Cell(it.x + dx, it.y + dy) }

        return pos.filter { (k, c) -> cells[k] != c }
    }

    /**
     * Empty cells with apps of [occupied] on both sides in their row or in their column (within the
     * bounds of [occupied]).
     */
    fun holes(occupied: Set<Cell>): Set<Cell> {
        if (occupied.isEmpty()) return emptySet()
        val b = Bounds.of(occupied)
        val rows = occupied.groupBy { it.y }.mapValues { (_, cs) -> cs.minOf { it.x } to cs.maxOf { it.x } }
        val cols = occupied.groupBy { it.x }.mapValues { (_, cs) -> cs.minOf { it.y } to cs.maxOf { it.y } }
        val out = LinkedHashSet<Cell>()
        for (y in b.minY..b.maxY) for (x in b.minX..b.maxX) {
            val c = Cell(x, y)
            if (c in occupied) continue
            val r = rows[y]
            val col = cols[x]
            if ((r != null && r.first < x && r.second > x) || (col != null && col.first < y && col.second > y)) out += c
        }
        return out
    }

    /** Groups of cells connected side by side (not diagonally). */
    fun components(cells: Set<Cell>): List<Set<Cell>> {
        val left = cells.toMutableSet()
        val out = ArrayList<Set<Cell>>()
        while (left.isNotEmpty()) {
            val c = componentOf(left.first(), cells)
            out += c
            left -= c
        }
        return out
    }

    private fun componentOf(start: Cell, cells: Set<Cell>): Set<Cell> {
        val seen = linkedSetOf(start)
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            for (n in neighbours(queue.removeFirst())) if (n in cells && seen.add(n)) queue += n
        }
        return seen
    }

    private fun neighbours(c: Cell) = listOf(Cell(c.x + 1, c.y), Cell(c.x - 1, c.y), Cell(c.x, c.y + 1), Cell(c.x, c.y - 1))

    private fun adjacentFree(block: Set<Cell>, occupied: Set<Cell>): Set<Cell> =
        block.flatMapTo(LinkedHashSet()) { neighbours(it) }.filterTo(LinkedHashSet()) { it !in occupied }

    /** Used lines [used] mapped so that those outside [lo]..[hi] close up toward it, keeping their order. */
    private fun collapse(used: Set<Int>, lo: Int, hi: Int): Map<Int, Int> {
        val out = HashMap<Int, Int>()
        used.filter { it in lo..hi }.forEach { out[it] = it }
        used.filter { it < lo }.sortedDescending().forEachIndexed { i, v -> out[v] = lo - 1 - i }
        used.filter { it > hi }.sorted().forEachIndexed { i, v -> out[v] = hi + 1 + i }
        return out
    }

    /**
     * How many apps the emptiest partial outer row or column through [c] holds (an outer line of
     * [occupied] with an empty cell), or [Int.MAX_VALUE] if [c] lies on none: the short outer line of a
     * folder gives its apps first.
     */
    private fun partialOuterLine(c: Cell, occupied: Set<Cell>): Int {
        val b = Bounds.of(occupied)
        val w = b.maxX - b.minX + 1
        val h = b.maxY - b.minY + 1
        var best = Int.MAX_VALUE
        if (c.x == b.minX || c.x == b.maxX) occupied.count { it.x == c.x }.let { if (it < h) best = minOf(best, it) }
        if (c.y == b.minY || c.y == b.maxY) occupied.count { it.y == c.y }.let { if (it < w) best = minOf(best, it) }
        return best
    }

    private fun dist2(a: Cell, b: Cell): Int = (a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y)

    private data class Bounds(val minX: Int, val maxX: Int, val minY: Int, val maxY: Int) {
        fun contains(c: Cell) = c.x in minX..maxX && c.y in minY..maxY

        companion object {
            fun of(cells: Collection<Cell>) = Bounds(cells.minOf { it.x }, cells.maxOf { it.x }, cells.minOf { it.y }, cells.maxOf { it.y })
        }
    }

    /** Lexicographic move score, lower is better. */
    private data class Score(val a: Int, val b: Int, val c: Int, val d: Int, val e: Int) : Comparable<Score> {
        override fun compareTo(other: Score) = compareValuesBy(this, other, { it.a }, { it.b }, { it.c }, { it.d }, { it.e })
    }
}
