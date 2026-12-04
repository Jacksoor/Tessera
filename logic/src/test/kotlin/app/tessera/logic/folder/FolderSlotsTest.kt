package app.tessera.logic.folder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderSlotsTest {

    // ------------------------------------------------------------------ generic slot maps

    @Test
    fun moveSwapsAndCompactKeepsOrder() {
        val slots = mapOf("a" to 0, "b" to 1, "c" to 2)
        assertEquals(mapOf("a" to 2, "b" to 1, "c" to 0), FolderSlots.move(slots, "a", 2))
        assertEquals(mapOf("a" to 7, "b" to 1, "c" to 2), FolderSlots.move(slots, "a", 7))
        assertEquals(mapOf("a" to 0, "b" to 1, "c" to 2), FolderSlots.compact(mapOf("a" to 0, "b" to 4, "c" to 9)))
    }

    // ------------------------------------------------------------------ lattice basics

    @Test
    fun encodeRoundTripAndLegacyDetection() {
        for (x in -20..20) for (y in -20..20) {
            val c = Cell(x, y)
            assertEquals(c, FolderLattice.decode(FolderLattice.encode(c)))
            assertTrue(FolderLattice.isLattice(FolderLattice.encode(c)))
        }
        assertFalse(FolderLattice.isLattice(0))
        assertFalse(FolderLattice.isLattice(500))
    }

    @Test
    fun ringOrderStartsWithTheOriginPairThenClockwiseFromTheRight() {
        val o = FolderLattice.ringOrder(1)
        assertEquals(listOf(Cell(0, 0), Cell(1, 0), Cell(2, 0), Cell(2, 1)), o.take(4))
        assertEquals(12, o.size)
        assertEquals(o.size, o.toSet().size)
    }

    // ------------------------------------------------------------------ stability

    @Test
    fun addingNeverMovesExistingAndGapsAreFilled() {
        val room = Room(2, 2, 3, 3)
        var cells = linkedMapOf<String, Cell>()
        repeat(20) { i ->
            val before = cells.toMap()
            cells[i.toString()] = FolderLattice.nextCell(cells.values.toSet(), room)
            before.forEach { (k, v) -> assertEquals(v, cells[k]) }
        }
        assertEquals(20, cells.values.toSet().size)
        assertTrue(cells.values.all { room.allows(it) })
        // remove one: the next app fills that gap (first free in ring order), nothing else moves
        val gap = cells.remove("3")!!
        val snapshot = cells.toMap()
        val next = FolderLattice.nextCell(cells.values.toSet(), room)
        assertEquals(gap, next)
        assertEquals(snapshot, cells)
    }

    // ------------------------------------------------------------------ edge-aware growth

    private fun grow(room: Room, n: Int) = FolderLattice.cellsFor(n, room)

    @Test
    fun middleSpreadsEvenly() {
        val cells = grow(Room(3, 3, 4, 4), 12)
        assertEquals(FolderLattice.ringOrder(1), cells) // full first ring around the pair
        assertTrue(cells.any { it.x < 0 } && cells.any { it.x > 1 } && cells.any { it.y < 0 } && cells.any { it.y > 0 })
    }

    @Test
    fun bottomLeftGrowsUpAndRight() {
        val cells = grow(Room(left = 0, right = 3, up = 6, down = 0), 10)
        assertTrue(cells.all { it.x >= 0 && it.y <= 0 })
        assertTrue(cells.any { it.y < 0 } && cells.any { it.x > 1 })
    }

    @Test
    fun bottomRightGrowsUpAndLeft() {
        val cells = grow(Room(left = 3, right = 0, up = 6, down = 0), 10)
        assertTrue(cells.all { it.x <= 1 && it.y <= 0 })
        assertTrue(cells.any { it.x < 0 })
    }

    @Test
    fun topCornersGrowDown() {
        val tl = grow(Room(left = 0, right = 3, up = 0, down = 6), 10)
        assertTrue(tl.all { it.x >= 0 && it.y >= 0 })
        val tr = grow(Room(left = 3, right = 0, up = 0, down = 6), 10)
        assertTrue(tr.all { it.x <= 1 && it.y >= 0 })
    }

    @Test
    fun edgesGrowAwayFromTheEdge() {
        // dock / bottom edge: only upwards, spreading sideways
        val bottom = grow(Room(2, 2, 5, 0), 9)
        assertTrue(bottom.all { it.y <= 0 })
        assertTrue(bottom.any { it.x < 0 } && bottom.any { it.x > 1 })
        // left edge: no cells left of the origin
        assertTrue(grow(Room(0, 3, 3, 3), 9).all { it.x >= 0 })
        // right edge
        assertTrue(grow(Room(3, 0, 3, 3), 9).all { it.x <= 1 })
        // top edge
        assertTrue(grow(Room(2, 2, 0, 5), 9).all { it.y >= 0 })
    }

    @Test
    fun fullScreenFallsBackToAnyFreeCell() {
        val room = Room(0, 0, 0, 0) // only the origin pair fits
        val cells = grow(room, 3)
        assertEquals(listOf(Cell(0, 0), Cell(1, 0)), cells.take(2))
        assertEquals(3, cells.toSet().size) // the third goes somewhere; place() will shift/scale
    }

    @Test
    fun dropCandidatesOnEveryEdgeWithRoom() {
        val occupied = setOf(Cell(0, 0), Cell(1, 0), Cell(2, 0))
        val all = FolderLattice.dropCandidates(occupied, Room(5, 5, 5, 5))
        // one more row above and below, one more column left and right
        assertTrue(Cell(-1, 0) in all && Cell(3, 0) in all && Cell(1, -1) in all && Cell(1, 1) in all)
        assertTrue(all.none { it in occupied })
        // bottom-left: nothing left or below
        val bl = FolderLattice.dropCandidates(occupied, Room(0, 5, 5, 0))
        assertTrue(bl.none { it.x < 0 || it.y > 0 })
        assertTrue(Cell(3, 0) in bl && Cell(0, -1) in bl)
    }

    // ------------------------------------------------------------------ geometry

    @Test
    fun roomFromAnchor() {
        // 1080x2000 container, 200x220 cells, 20 pad, 100 header, 30 margin; anchor near bottom-left
        val r = FolderLattice.room(250f, 1800f, 1080f, 2000f, 200f, 220f, 20f, 100f, 30f)
        assertEquals(0, r.left)
        assertTrue(r.right >= 2)
        assertEquals(0, r.down)
        assertTrue(r.up >= 5)
        val mid = FolderLattice.room(540f, 1000f, 1080f, 2000f, 200f, 220f, 20f, 100f, 30f)
        assertEquals(mid.left, mid.right)
    }

    @Test
    fun layoutAndPlacementKeepOriginOnAnchorShiftOrScale() {
        val cells = listOf(Cell(0, 0), Cell(1, 0), Cell(1, -1), Cell(2, -1))
        val l = FolderLattice.layout(cells, 100f, 120f, 10f, 40f)
        assertEquals(3 * 100f + 20f, l.width, 0.01f)
        assertEquals(2 * 120f + 20f + 40f, l.height, 0.01f)
        // origin between (0,0) and (1,0)
        val c0 = l.cells.getValue(Cell(0, 0))
        val c1 = l.cells.getValue(Cell(1, 0))
        assertEquals((c0.x + c1.x) / 2 + 50f, l.originX, 0.01f)
        assertEquals(c0.y + 60f, l.originY, 0.01f)
        // fits: origin exactly on the anchor
        val p = FolderLattice.place(l, 500f, 900f, 1080f, 2000f, 16f)
        assertEquals(1f, p.scale, 0.0001f)
        assertEquals(500f, p.left + l.originX, 0.01f)
        // anchor at the left edge: shifted in, not rearranged
        val e = FolderLattice.place(l, 20f, 900f, 1080f, 2000f, 16f)
        assertEquals(16f, e.left, 0.01f)
        // too big for the container: scaled down
        val s = FolderLattice.place(l, 100f, 100f, 200f, 200f, 10f)
        assertTrue(s.scale < 1f)
        assertTrue(s.left >= 10f - 0.01f && s.top >= 10f - 0.01f)
    }

    // ------------------------------------------------------------------ conversion

    @Test
    fun legacySquareKeepsExactPositions() {
        val legacy = (0 until 12).associate { "app$it" to it }
        val out = FolderLattice.convertLegacy(legacy, wasSquare = true)
        // the old square spiral is this lattice shifted by half a cell
        assertEquals(FolderLattice.ringOrder(1), (0 until 12).map { out.getValue("app$it") })
    }

    @Test
    fun legacyCircleAndHexKeepOrderAndAreIdempotent() {
        val legacy = mapOf("c" to 5, "a" to 0, "b" to 2) // gap at 1, 3, 4
        val out = FolderLattice.convertLegacy(legacy, wasSquare = false)
        assertEquals(Cell(0, 0), out["a"])
        assertEquals(Cell(1, 0), out["b"])
        assertEquals(Cell(2, 0), out["c"])
        // converting again (already lattice) changes nothing
        val again = FolderLattice.convertLegacy(out.mapValues { FolderLattice.encode(it.value) }, wasSquare = false)
        assertEquals(out, again)
    }

    @Test
    fun previews() {
        assertEquals(4, FolderPreview.layout(FolderPreviewStyle.GRID, 4).size)
        assertEquals(9, FolderPreview.layout(FolderPreviewStyle.GRID, 9).size)
        assertEquals(3, FolderPreview.layout(FolderPreviewStyle.STACK, 3).size)
    }
}
