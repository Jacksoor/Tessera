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
 * 5. If the apps fit a smaller box than they span, the squarest one for their count ([box]: 4 apps
 *    in 2×2, 9 in 3×3), they move into it: the box goes where it already holds the most apps, those
 *    stay, and the cells left empty form one short outer row or column. Only the apps outside it, or
 *    in that short line, move. A 3×2 folder of 4 apps (ring order: three in a row, the fourth below
 *    the right end) becomes 2×2 with two moves; the box stays over the origin cell (0,0), see 6.
 * 6. If the result no longer touches the origin pair (the folder's anchor), everything shifts as a
 *    whole so it does, so new apps keep landing next to the block.
 *
 * A hole is an empty cell with apps on both sides of it in its row or in its column: a notch at the
 * corner or a short outer row is no hole. A folder laid out by [FolderLattice.nextCell] is tidy when
 * it also spans no more cells than its [box].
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

        // 5. shrink into the squarest box
        shrink(pos.values.toSet(), room)?.let { moves -> for ((k, c) in pos) moves[c]?.let { pos[k] = it } }

        // 6. keep the origin pair inside the folder's bounds
        val b = Bounds.of(pos.values)
        val dx = when { b.minX > 0 -> -b.minX; b.maxX < 0 -> -b.maxX; else -> 0 }
        val dy = when { b.minY > 0 -> -b.minY; b.maxY < 0 -> -b.maxY; else -> 0 }
        if (dx != 0 || dy != 0) for (k in pos.keys) pos[k] = pos.getValue(k).let { Cell(it.x + dx, it.y + dy) }

        return pos.filter { (k, c) -> cells[k] != c }
    }

    /**
     * Columns × rows of the squarest box for [count] apps, wider than tall when not square: 2 → 2×1,
     * 3–4 → 2×2, 5–6 → 3×2, 7–9 → 3×3, 10–12 → 4×3.
     */
    fun box(count: Int): Pair<Int, Int> {
        if (count <= 1) return 1 to 1
        var w = 1
        while (w * w < count) w++
        return w to (count + w - 1) / w
    }

    /**
     * Moves (from cell → to cell) that put [occupied] into its [box] when that box (either way round,
     * fitting [room]) has fewer cells than the apps' bounds; null when it hasn't. Among all places for
     * the box (over the origin cell, if the folder is) and all short lines left empty in it, the one
     * that keeps the most apps where they are wins (ties: wider than tall, then covering more of the
     * origin pair, then earlier in ring order: below and to the right, where a folder grows first).
     * The apps that move go to the nearest free cells, nearest pair first.
     */
    private fun shrink(occupied: Set<Cell>, room: Room): Map<Cell, Cell>? {
        val n = occupied.size
        if (n < 2) return null
        val b = Bounds.of(occupied)
        val (bw, bh) = box(n)
        if (bw * bh >= (b.maxX - b.minX + 1) * (b.maxY - b.minY + 1)) return null
        val overOrigin = b.contains(Cell(0, 0))
        var bestCells: Set<Cell>? = null
        var bestKey: List<Int>? = null
        for ((w, h) in listOf(bw to bh, bh to bw).distinct()) {
            if (w > room.cols || h > room.rows) continue
            val spare = w * h - n
            for (top in b.minY - h + 1..b.maxY) for (left in b.minX - w + 1..b.maxX) {
                // a folder over its origin stays over it (else 6. would shift everything back)
                if (overOrigin && (0 !in left until left + w || 0 !in top until top + h)) continue
                val all = buildSet { for (y in top until top + h) for (x in left until left + w) add(Cell(x, y)) }
                for (empty in shortLines(left, top, w, h, spare)) {
                    val filled = all - empty
                    val kept = occupied.count { it in filled }
                    val origin = listOf(Cell(0, 0), Cell(1, 0)).count { it in filled }
                    val key = listOf(-kept, if (w >= h) 0 else 1, -origin, filled.sumOf { FolderLattice.rank(it) })
                    if (bestKey == null || compareKeys(key, bestKey) < 0) { bestKey = key; bestCells = filled }
                }
            }
        }
        val filled = bestCells ?: return null
        val from = (occupied - filled).toMutableSet()
        val to = (filled - occupied).toMutableSet()
        val out = HashMap<Cell, Cell>()
        while (from.isNotEmpty()) {
            var best: Pair<Cell, Cell>? = null
            var bestScore: Score? = null
            for (f in from) for (t in to) {
                val score = Score(dist2(f, t), FolderLattice.rank(f), FolderLattice.rank(t), 0, 0)
                if (bestScore == null || score < bestScore) { best = f to t; bestScore = score }
            }
            val (f, t) = best!!
            out[f] = t
            from -= f
            to -= t
        }
        return out
    }

    /**
     * The ways to leave [spare] cells of a [w]×[h] box at ([left], [top]) empty without a hole: none
     * when it's full, else [spare] cells at either end of one of its outer rows or columns (shorter
     * than that line).
     */
    private fun shortLines(left: Int, top: Int, w: Int, h: Int, spare: Int): List<Set<Cell>> {
        if (spare == 0) return listOf(emptySet())
        val right = left + w - 1
        val bottom = top + h - 1
        val out = ArrayList<Set<Cell>>()
        if (spare < w) for (y in setOf(top, bottom)) {
            out += (left until left + spare).map { Cell(it, y) }.toSet()
            out += (right - spare + 1..right).map { Cell(it, y) }.toSet()
        }
        if (spare < h) for (x in setOf(left, right)) {
            out += (top until top + spare).map { Cell(x, it) }.toSet()
            out += (bottom - spare + 1..bottom).map { Cell(x, it) }.toSet()
        }
        return out.distinct()
    }

    private fun compareKeys(a: List<Int>, b: List<Int>): Int {
        for (i in a.indices) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return 0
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
