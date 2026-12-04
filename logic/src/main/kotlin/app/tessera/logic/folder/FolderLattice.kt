package app.tessera.logic.folder

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.PI

/** A cell on the folder's square lattice, relative to the folder origin: the first two apps sit at (0,0) and (1,0). y grows down. */
data class Cell(val x: Int, val y: Int)

/**
 * How far (in whole cells) the panel may extend from the origin pair in each direction while staying
 * on screen around the folder's anchor. Allowed cells: x in [-left, 1 + right], y in [-up, down].
 */
data class Room(val left: Int, val right: Int, val up: Int, val down: Int) {
    fun allows(c: Cell) = c.x >= -left && c.x <= 1 + right && c.y >= -up && c.y <= down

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

/** Where the panel goes: top-left in container px and a scale (< 1 only when it can't fit). */
data class LatticePlacement(val left: Float, val top: Float, val scale: Float)

/**
 * Square-only folder layout that grows toward any edge with room.
 *
 * - Slots are lattice [Cell]s, persisted in the existing `slotIndex` Int via [encode] (no schema change).
 * - Existing cells never move. A new app takes the first free cell in [ringOrder] (rings around the
 *   origin pair, clockwise from the right) that [Room] allows, so a folder near the bottom-left grows
 *   up and right, one in the middle spreads evenly.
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

    /** Next cell for a new app: first free allowed cell in ring order; if the screen is full, the first free one anywhere. */
    fun nextCell(occupied: Set<Cell>, room: Room = Room.UNLIMITED): Cell {
        ringOrder(MAX_RING).firstOrNull { it !in occupied && room.allows(it) }?.let { return it }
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
     * bounds grown by one row/column on each edge, as far as [room] allows.
     */
    fun dropCandidates(occupied: Set<Cell>, room: Room): List<Cell> {
        if (occupied.isEmpty()) return listOf(Cell(0, 0), Cell(1, 0))
        val minX = occupied.minOf { it.x } - 1
        val maxX = occupied.maxOf { it.x } + 1
        val minY = occupied.minOf { it.y } - 1
        val maxY = occupied.maxOf { it.y } + 1
        val out = ArrayList<Cell>()
        for (y in minY..maxY) for (x in minX..maxX) {
            val c = Cell(x, y)
            if (c !in occupied && room.allows(c)) out += c
        }
        return out
    }

    /**
     * Room around an anchor (the folder icon centre) on a container of [containerW]×[containerH] px,
     * for cells of [cellW]×[cellH] px, panel padding [pad], a header of [header] above the cells and
     * a screen margin [margin]. The origin pair is centred on the anchor.
     */
    fun room(anchorX: Float, anchorY: Float, containerW: Float, containerH: Float, cellW: Float, cellH: Float, pad: Float, header: Float, margin: Float): Room {
        // origin pair spans [anchorX - cellW, anchorX + cellW] horizontally, one cell high around anchorY
        val leftSpace = anchorX - cellW - pad - margin
        val rightSpace = containerW - (anchorX + cellW) - pad - margin
        val upSpace = anchorY - cellH / 2 - pad - header - margin
        val downSpace = containerH - (anchorY + cellH / 2) - pad - margin
        fun n(space: Float, size: Float) = floor(space / size).toInt().coerceAtLeast(0)
        return Room(n(leftSpace, cellW), n(rightSpace, cellW), n(upSpace, cellH), n(downSpace, cellH))
    }

    /** Panel geometry for [cells] (bounding box + padding; header above the cells). */
    fun layout(cells: Collection<Cell>, cellW: Float, cellH: Float, pad: Float, header: Float): LatticeLayout {
        val used = cells.ifEmpty { listOf(Cell(0, 0), Cell(1, 0)) }
        val minX = used.minOf { it.x }
        val maxX = used.maxOf { it.x }
        val minY = used.minOf { it.y }
        val maxY = used.maxOf { it.y }
        val width = (maxX - minX + 1) * cellW + 2 * pad
        val height = (maxY - minY + 1) * cellH + 2 * pad + header
        val offsets = used.associateWith { c -> CellOffset(pad + (c.x - minX) * cellW, header + pad + (c.y - minY) * cellH) }
        // origin point: between the centres of (0,0) and (1,0)
        val originX = pad + (0 - minX) * cellW + cellW // centre of (0,0) is +cellW/2, of (1,0) +1.5 cellW → mean +cellW
        val originY = header + pad + (0 - minY) * cellH + cellH / 2
        return LatticeLayout(width, height, offsets, originX, originY)
    }

    /**
     * Places [l] with its origin on the anchor; if it overflows, shifts it into the container; if it is
     * larger than the container (minus margins), scales it down (never rearranges cells).
     */
    fun place(l: LatticeLayout, anchorX: Float, anchorY: Float, containerW: Float, containerH: Float, margin: Float): LatticePlacement {
        val availW = containerW - 2 * margin
        val availH = containerH - 2 * margin
        val scale = min(1f, min(availW / l.width, availH / l.height))
        val w = l.width * scale
        val h = l.height * scale
        fun clamp(v: Float, size: Float, total: Float) = min(max(v, margin), total - margin - size)
        val left = clamp(anchorX - l.originX * scale, w, containerW)
        val top = clamp(anchorY - l.originY * scale, h, containerH)
        return LatticePlacement(left, top, scale)
    }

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
