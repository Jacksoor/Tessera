package app.tessera.logic.folder

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.PI

/** A cell on the folder's square lattice, relative to the folder origin: the first two apps sit at (0,0) and (1,0). y grows down. */
data class Cell(val x: Int, val y: Int)

/**
 * Screen room for a folder panel, in whole cells.
 *
 * - [cols]×[rows]: the capacity of the usable area (screen minus margins, system bars, panel padding
 *   and header). The panel may shift to stay on screen, so any layout whose bounding box is at most
 *   [cols]×[rows] fits ([fits]). This is the one rule for manual drops and automatic placement.
 * - [left]/[right]/[up]/[down]: how far the panel reaches from the origin pair without shifting, with
 *   the origin pair centred on the anchor ([allows]: x in [-left, 1 + right], y in [-up, down]). Only a
 *   preference for the growth order, so a folder near an edge grows away from it.
 */
data class Room(
    val left: Int,
    val right: Int,
    val up: Int,
    val down: Int,
    val cols: Int = left + right + 2,
    val rows: Int = up + down + 1,
) {
    fun allows(c: Cell) = c.x >= -left && c.x <= 1 + right && c.y >= -up && c.y <= down

    /** True if a panel holding [cells] (bounding box) fits the usable area. */
    fun fits(cells: Collection<Cell>): Boolean {
        if (cells.isEmpty()) return true
        return cells.maxOf { it.x } - cells.minOf { it.x } + 1 <= cols && cells.maxOf { it.y } - cells.minOf { it.y } + 1 <= rows
    }

    /** True if [occupied] plus [c] still fits. */
    fun fitsWith(occupied: Collection<Cell>, c: Cell): Boolean = fits(occupied + c)

    companion object {
        /** No screen information: grow evenly. */
        val UNLIMITED = Room(64, 64, 64, 64)
    }
}

/** Panel layout in px; [cells] maps each cell to its top-left inside the panel. [originX]/[originY]: the point between (0,0) and (1,0). */
data class LatticeLayout(
    val width: Float,
    val height: Float,
    val cells: Map<Cell, CellOffset>,
    val originX: Float,
    val originY: Float,
)

/**
 * Where the panel goes: top-left in container px and a scale (< 1 only when it can't fit).
 * [padLeft]: for a panel wider than its cells (a minimum width), how much of the extra width lies left
 * of the cells; the rest lies right.
 */
data class LatticePlacement(val left: Float, val top: Float, val scale: Float, val padLeft: Float = 0f)

/**
 * The home grid columns an open folder lines up with: column 0 starts at [left] px, each of the [cols]
 * columns is [colW] px wide and holds [split] folder cells (1, or more on wide screens where a home
 * column is far wider than an icon). Folder cell boundaries include every home column boundary.
 */
data class ColumnGrid(val left: Float, val colW: Float, val cols: Int, val split: Int = 1) {
    val cellW: Float get() = colW / split
    /** Folder cells across the grid: the folder's horizontal capacity. */
    val cells: Int get() = cols * split
    val right: Float get() = left + cols * colW

    /**
     * This grid as it rests on a page of a pager [containerW] px wide: itself when it lies inside the
     * container, else (measured mid-swipe, shifted by part of a page) the same grid centred, as home
     * pages have the same padding on both sides. Keeps a panel placed on it on screen.
     */
    fun settledIn(containerW: Float): ColumnGrid =
        if (left >= -0.5f && right <= containerW + 0.5f) this else copy(left = (containerW - cols * colW) / 2)

    companion object {
        /**
         * The grid [width] px wide from [left], with [cols] columns. A column is split into as many
         * cells as needed to get below [maxCellW], but never below [minCellW]; a narrow column stays
         * one cell (as narrow as the home grid itself).
         */
        fun of(left: Float, width: Float, cols: Int, minCellW: Float, maxCellW: Float): ColumnGrid {
            val n = cols.coerceAtLeast(1)
            val colW = width / n
            val split = min(ceil(colW / maxCellW - 1e-3f).toInt(), floor(colW / minCellW + 1e-3f).toInt()).coerceAtLeast(1)
            return ColumnGrid(left, colW, n, split)
        }
    }
}

/**
 * Square-only folder layout that grows toward any edge with room.
 *
 * - Slots are lattice [Cell]s, persisted in the existing `slotIndex` Int via [encode] (no schema change).
 * - Existing cells never move. A new app takes the first free cell in [ringOrder] (rings around the
 *   origin pair, clockwise from the right) that keeps the folder within the screen ([Room.fits]),
 *   preferring cells that need no shift ([Room.allows]): a folder near the bottom-left grows up and
 *   right, one in the middle spreads evenly, and once a side is used up it grows on the other side.
 * - Dragging offers the same cells ([dropCandidates]): whatever fits the screen, whatever side.
 * - When a layout no longer fits around its anchor (folder moved), [place] shifts the panel and, if
 *   that's not enough, scales it down; cells are never rearranged.
 */
object FolderLattice {
    private const val BASE = 1 shl 24
    private const val OFF = 2048
    /** Rings considered for growth (a phone fits far fewer). */
    private const val MAX_RING = 13

    fun encode(c: Cell): Int = BASE + ((c.x + OFF) shl 12) + (c.y + OFF)

    fun decode(slot: Int): Cell = Cell(((slot - BASE) shr 12) - OFF, ((slot - BASE) and 0xfff) - OFF)

    /** True for slots written by this lattice (legacy spiral slots are small indices). */
    fun isLattice(slot: Int): Boolean = slot >= BASE

    /** Ring index: Chebyshev distance to the origin pair. */
    fun ring(c: Cell): Int = max(min(abs(c.x), abs(c.x - 1)), abs(c.y))

    private fun angle(c: Cell): Double {
        var a = atan2(c.y.toDouble(), c.x - 0.5)
        if (a < -1e-9) a += 2 * PI
        return max(a, 0.0)
    }

    /** Cells of rings 0..[maxRing] in growth order: by ring, then clockwise from the right (y down). */
    fun ringOrder(maxRing: Int): List<Cell> {
        val out = ArrayList<Cell>()
        for (r in 0..maxRing) {
            val ringCells = ArrayList<Cell>()
            for (x in -r..r + 1) for (y in -r..r) {
                val c = Cell(x, y)
                if (ring(c) == r) ringCells += c
            }
            out += if (r == 0) ringCells.sortedBy { it.x } else ringCells.sortedWith(compareBy({ angle(it) }, { abs(it.x - 0.5) + abs(it.y) }))
        }
        return out
    }

    private val rankCache: Map<Cell, Int> by lazy { ringOrder(MAX_RING + 8).withIndex().associate { it.value to it.index } }

    /** Position of [c] in ring order (for previews: first apps = innermost, clockwise). */
    fun rank(c: Cell): Int = rankCache[c] ?: Int.MAX_VALUE

    /**
     * Next cell for a new app: the first free cell in ring order that fits ([Room.fits]), preferring
     * one that needs no shift ([Room.allows]). Only when no free cell fits at all (the folder already
     * fills the screen), the first free one anywhere ([place] then scales the panel down).
     */
    fun nextCell(occupied: Set<Cell>, room: Room = Room.UNLIMITED): Cell {
        val order = ringOrder(MAX_RING)
        order.firstOrNull { it !in occupied && room.allows(it) && room.fitsWith(occupied, it) }?.let { return it }
        order.firstOrNull { it !in occupied && room.fitsWith(occupied, it) }?.let { return it }
        return ringOrder(MAX_RING + 8).first { it !in occupied }
    }

    /** Cells for [count] new apps in order (e.g. an import or the legacy conversion). */
    fun cellsFor(count: Int, room: Room = Room.UNLIMITED): List<Cell> {
        val taken = LinkedHashSet<Cell>()
        repeat(count) { taken += nextCell(taken, room) }
        return taken.toList()
    }

    /**
     * Empty cells offered while dragging inside an open folder: every empty cell within the current
     * bounds grown by one row/column on each edge, as long as the folder still fits the screen
     * ([Room.fits]; the panel may shift to make room). Same rule as [nextCell].
     *
     * The panel shows all candidates at once, so their bounding box together must fit, not each one
     * alone: when only one more column (row) fits, only one side gets it ([grow]).
     */
    fun dropCandidates(occupied: Set<Cell>, room: Room): List<Cell> {
        if (occupied.isEmpty()) return listOf(Cell(0, 0), Cell(1, 0))
        val xs = grow(occupied.minOf { it.x }, occupied.maxOf { it.x }, room.cols, -room.left, 1 + room.right, origin = 0.5f)
        val ys = grow(occupied.minOf { it.y }, occupied.maxOf { it.y }, room.rows, -room.up, room.down, origin = 0f)
        val out = ArrayList<Cell>()
        for (y in ys) for (x in xs) {
            val c = Cell(x, y)
            if (c !in occupied) out += c
        }
        return out
    }

    /**
     * Lines [min]..[max] of one axis grown by one at each end, as far as at most [capacity] lines
     * result. When only one end can grow: the one inside [lo]..[hi] (reachable without a shift), else
     * the one needing the smaller shift, else the one nearer [origin] (as [nextCell]'s ring order
     * would), else the far end (right, down).
     */
    private fun grow(min: Int, max: Int, capacity: Int, lo: Int, hi: Int, origin: Float): IntRange {
        val n = max - min + 1
        if (n + 2 <= capacity) return (min - 1)..(max + 1)
        if (n + 1 > capacity) return min..max
        val shiftBefore = max(0, lo - (min - 1))
        val shiftAfter = max(0, (max + 1) - hi)
        val before = when {
            shiftBefore != shiftAfter -> shiftBefore < shiftAfter
            else -> abs(min - 1 - origin) < abs(max + 1 - origin)
        }
        return if (before) (min - 1)..max else min..(max + 1)
    }

    /**
     * Room around an anchor (the folder icon centre) on a container of [containerW]×[containerH] px,
     * for cells of [cellW]×[cellH] px, panel padding [pad] ([padX] left and right), a header of
     * [header] above the cells and a screen margin [margin] ([marginX] left and right). The side limits
     * assume the origin pair centred on the anchor; the capacity ([Room.cols]/[Room.rows]) is the whole
     * container, where the panel may shift.
     */
    fun room(
        anchorX: Float, anchorY: Float, containerW: Float, containerH: Float, cellW: Float, cellH: Float,
        pad: Float, header: Float, margin: Float, padX: Float = pad, marginX: Float = margin,
    ): Room {
        // origin pair spans [anchorX - cellW, anchorX + cellW] horizontally, one cell high around anchorY
        val leftSpace = anchorX - cellW - padX - marginX
        val rightSpace = containerW - (anchorX + cellW) - padX - marginX
        val upSpace = anchorY - cellH / 2 - pad - header - margin
        val downSpace = containerH - (anchorY + cellH / 2) - pad - margin
        // small tolerance: a cell width derived from the width itself (the home grid) must fit exactly
        fun n(space: Float, size: Float) = floor(space / size + 1e-3f).toInt().coerceAtLeast(0)
        val cols = n(containerW - 2 * marginX - 2 * padX, cellW).coerceAtLeast(2)
        val rows = n(containerH - 2 * margin - 2 * pad - header, cellH).coerceAtLeast(1)
        return Room(n(leftSpace, cellW), n(rightSpace, cellW), n(upSpace, cellH), n(downSpace, cellH), cols, rows)
    }

    /** Panel geometry for [cells] (bounding box + padding, [padX] left and right; header above the cells). */
    fun layout(cells: Collection<Cell>, cellW: Float, cellH: Float, pad: Float, header: Float, padX: Float = pad): LatticeLayout {
        val used = cells.ifEmpty { listOf(Cell(0, 0), Cell(1, 0)) }
        val minX = used.minOf { it.x }
        val maxX = used.maxOf { it.x }
        val minY = used.minOf { it.y }
        val maxY = used.maxOf { it.y }
        val width = (maxX - minX + 1) * cellW + 2 * padX
        val height = (maxY - minY + 1) * cellH + 2 * pad + header
        val offsets = used.associateWith { c -> CellOffset(padX + (c.x - minX) * cellW, header + pad + (c.y - minY) * cellH) }
        // origin point: between the centres of (0,0) and (1,0)
        val originX = padX + (0 - minX) * cellW + cellW // centre of (0,0) is +cellW/2, of (1,0) +1.5 cellW → mean +cellW
        val originY = header + pad + (0 - minY) * cellH + cellH / 2
        return LatticeLayout(width, height, offsets, originX, originY)
    }

    /**
     * Places [l] with its origin on the anchor; if it overflows, shifts it into the container; if it is
     * larger than the container (minus margins), scales it down (never rearranges cells). [scale]
     * fixes the scale instead (an open folder keeps its scale while dragging).
     */
    fun place(l: LatticeLayout, anchorX: Float, anchorY: Float, containerW: Float, containerH: Float, margin: Float, scale: Float? = null): LatticePlacement {
        val availW = containerW - 2 * margin
        val availH = containerH - 2 * margin
        val k = scale ?: min(1f, min(availW / l.width, availH / l.height))
        val w = l.width * k
        val h = l.height * k
        fun clamp(v: Float, size: Float, total: Float) = min(max(v, margin), total - margin - size)
        val left = clamp(anchorX - l.originX * k, w, containerW)
        val top = clamp(anchorY - l.originY * k, h, containerH)
        return LatticePlacement(left, top, k)
    }

    /**
     * Places the cells of [l] (laid out without horizontal padding, cells [ColumnGrid.cellW] wide) so
     * their columns sit exactly on [grid]'s columns: the origin goes to the grid boundary nearest to
     * [anchorX] (ties: the panel centred closer to the anchor), shifted by whole columns to stay inside
     * the grid. Vertically free, like [place] (margin [marginY]). A panel narrower than [minWidth] gets
     * the extra width beside its cells, split evenly where the grid's edges allow
     * ([LatticePlacement.padLeft]). Null when the cells don't fit at full size ([place] then shifts and
     * scales freely).
     */
    fun placeOnGrid(l: LatticeLayout, grid: ColumnGrid, anchorX: Float, anchorY: Float, containerH: Float, marginY: Float, minWidth: Float = 0f): LatticePlacement? {
        val cellW = grid.cellW
        val w = (l.width / cellW + 1e-3f).toInt() // cells across
        if (w > grid.cells || l.height > containerH - 2 * marginY + 1e-3f) return null
        val originCol = l.originX / cellW // a whole number: the origin sits on a cell boundary
        var best = 0
        var bestScore = Float.MAX_VALUE
        for (j in 0..grid.cells - w) {
            val origin = grid.left + (j + originCol) * cellW
            val centre = grid.left + (j + w / 2f) * cellW
            val score = abs(origin - anchorX) + 0.01f * abs(centre - anchorX)
            if (score < bestScore - 1e-3f) { bestScore = score; best = j }
        }
        val cellsLeft = grid.left + best * cellW
        val panelW = max(l.width, minWidth)
        val extra = panelW - l.width
        // keep the wider panel within the grid's edges (like the home grid's), as far as it is narrower
        val lower = max(0f, cellsLeft + panelW - grid.right)
        val upper = max(lower, min(extra, cellsLeft - grid.left))
        val padLeft = (extra / 2).coerceIn(lower, upper)
        val top = min(max(anchorY - l.originY, marginY), containerH - marginY - l.height)
        return LatticePlacement(cellsLeft - padLeft, top, 1f, padLeft)
    }

    /**
     * The open folder's panel for the cells in [l] (laid out without horizontal padding): lined up with
     * [grid] when it fits at full size ([placeOnGrid]), else placed freely and scaled ([place]; [scale]
     * fixes the scale, as while dragging). Returns the panel layout (at least [minWidth] wide, its
     * origin including the extra width left of the cells, which [LatticePlacement.padLeft] gives) and
     * where it goes, in container px. This is what the popup draws.
     */
    fun panel(
        l: LatticeLayout, grid: ColumnGrid, anchorX: Float, anchorY: Float, containerW: Float, containerH: Float,
        margin: Float, minWidth: Float, scale: Float? = null,
    ): Pair<LatticeLayout, LatticePlacement> {
        val onGrid = if (scale == null || scale == 1f) placeOnGrid(l, grid, anchorX, anchorY, containerH, margin, minWidth) else null
        val panelW = max(l.width, minWidth)
        val extraX = onGrid?.padLeft ?: ((panelW - l.width) / 2)
        val panel = LatticeLayout(panelW, l.height, l.cells, l.originX + extraX, l.originY)
        val placement = onGrid ?: place(panel, anchorX, anchorY, containerW, containerH, margin, scale).copy(padLeft = extraX)
        return panel to placement
    }

    /**
     * [room] for a panel lined up with [grid] whose origin is at ([originX], [originY]) (container px):
     * the side limits are the whole free cells between the panel and the grid's edges, the capacity is
     * the grid's cells across and the rows that fit [containerH].
     */
    fun roomOnGrid(grid: ColumnGrid, originX: Float, originY: Float, containerH: Float, cellH: Float, pad: Float, header: Float, margin: Float): Room =
        // a container as wide as the grid plus its left edge on both sides: the right limit is the grid's right edge
        room(originX, originY, grid.left + grid.right, containerH, grid.cellW, cellH, pad, header, margin, padX = 0f, marginX = grid.left)
            .copy(cols = grid.cells)

    /**
     * One-time conversion of legacy slots (spiral indices of the removed CIRCLE/HEXAGON/SQUARE shapes).
     * Square folders keep their exact positions (the old square spiral was this lattice, shifted by
     * half a cell); circle/hexagon folders keep their order (by old slot index) and are re-laid in
     * [ringOrder]. Already-converted slots are kept as they are.
     */
    fun <K> convertLegacy(slots: Map<K, Int>, wasSquare: Boolean): Map<K, Cell> {
        val out = LinkedHashMap<K, Cell>()
        slots.filterValues { isLattice(it) }.forEach { (k, s) -> out[k] = decode(s) }
        val legacy = slots.filterValues { !isLattice(it) }.entries.sortedBy { it.value }
        if (wasSquare) {
            for ((k, s) in legacy) {
                val p = LegacySquare.position(s)
                val c = Cell((p.first + 0.5).toInt(), p.second)
                out[k] = if (c in out.values) nextCell(out.values.toSet()) else c
            }
        } else {
            for ((k, _) in legacy) out[k] = nextCell(out.values.toSet())
        }
        return out
    }

    /** The removed square spiral (needed only to convert old folders exactly). */
    private object LegacySquare {
        private val order: List<Pair<Double, Int>> by lazy {
            ringOrder(16).map { (it.x - 0.5) to it.y } // same lattice, same ring/angle order as the old SQUARE spiral
        }

        fun position(slot: Int): Pair<Double, Int> = order[slot]
    }
}
