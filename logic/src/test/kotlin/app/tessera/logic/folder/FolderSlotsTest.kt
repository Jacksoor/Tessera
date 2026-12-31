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
        // what limits them is the screen's capacity, not the side: 5 columns, 3 rows (the panel shifts)
        val roomy = FolderLattice.dropCandidates(occupied, Room(0, 5, 5, 0, cols = 5, rows = 3))
        assertTrue(Cell(-1, 0) in roomy && Cell(3, 0) in roomy && Cell(1, -1) in roomy && Cell(1, 1) in roomy)
        // 4 columns, 2 rows: all candidates show at once, so one more column and row only, on the sides
        // with room (right, up)
        val small = FolderLattice.dropCandidates(occupied, Room(0, 5, 5, 0, cols = 4, rows = 2))
        assertTrue(Cell(3, 0) in small && Cell(1, -1) in small)
        assertTrue(Cell(-1, 0) !in small && Cell(1, 1) !in small)
        assertTrue(Room(0, 5, 5, 0, cols = 4, rows = 2).fits(occupied + small))
        val full = FolderLattice.dropCandidates(occupied, Room(0, 5, 5, 0, cols = 3, rows = 1))
        assertTrue(full.isEmpty())
    }

    // ------------------------------------------------------------------ room by total capacity

    // 1080 px wide, 30 margin, 20 pad: 980 usable, 4 columns of 245
    private val cw = 245f

    private fun roomAt(anchorX: Float) = FolderLattice.room(anchorX, 1000f, 1080f, 2000f, cw, 220f, 20f, 100f, 30f)

    @Test
    fun threeWideFolderOnAFourColumnScreenGetsOneSideColumn() {
        // anchor slightly left of centre: the 3-wide panel x 0..2 is roughly centred, but neither side
        // has a whole cell of free space next to it
        val room = roomAt(400f)
        assertEquals(0, room.left) // the old per-side rule offered nothing on the left
        assertEquals(4, room.cols)
        val occupied = setOf(Cell(0, 0), Cell(1, 0), Cell(2, 0))
        val candidates = FolderLattice.dropCandidates(occupied, room)
        // the panel shows all candidates at once: a column on both sides would make it 5 wide on a
        // 4-column screen, so only one side is offered (here the one nearer the origin, like nextCell)
        assertTrue(Cell(-1, 0) in candidates)
        assertFalse(Cell(3, 0) in candidates)
        assertTrue(room.fits(occupied + candidates))
        // the grown panel fits the screen at full size after shifting
        val l = FolderLattice.layout(occupied + candidates, cw, 220f, 20f, 100f)
        val p = FolderLattice.place(l, 400f, 1000f, 1080f, 2000f, 30f)
        assertEquals(1f, p.scale, 0.0001f)
        assertTrue(p.left >= 30f - 0.01f && p.left + l.width <= 1050f + 0.01f)
    }

    @Test
    fun candidatesStopAtTheScreenCapacity() {
        val room = roomAt(540f)
        val fourWide = setOf(Cell(-1, 0), Cell(0, 0), Cell(1, 0), Cell(2, 0))
        val c = FolderLattice.dropCandidates(fourWide, room)
        assertTrue(c.none { it.x < -1 || it.x > 2 }) // no fifth column on either side
        assertTrue(Cell(0, -1) in c && Cell(0, 1) in c) // rows still grow
        // vertical capacity alike: a folder as tall as the screen gets no further row
        val tall = (0 until room.rows).map { Cell(0, it) }.toSet() + Cell(1, 0)
        assertTrue(FolderLattice.dropCandidates(tall, room).none { it.y < 0 || it.y >= room.rows })
    }

    @Test
    fun automaticPlacementUsesTheWholeCapacityLikeManualDrops() {
        // one row (dock-like), screen fits 4 columns, no shift-free room on the left
        val room = Room(left = 0, right = 1, up = 0, down = 0, cols = 4, rows = 1)
        val cells = FolderLattice.cellsFor(4, room)
        // preferred side first, then the other side instead of falling outside the screen
        assertEquals(listOf(Cell(0, 0), Cell(1, 0), Cell(2, 0), Cell(-1, 0)), cells)
        assertTrue(room.fits(cells))
    }

    @Test
    fun automaticPlacementOnlyMakesLayoutsADragCouldMake() {
        val rooms = listOf(
            Room(0, 1, 2, 2, cols = 4, rows = 6), Room(1, 0, 5, 0, cols = 4, rows = 6), Room(1, 1, 3, 3, cols = 5, rows = 7),
            Room(0, 3, 0, 4, cols = 4, rows = 5), Room(2, 2, 0, 0, cols = 5, rows = 1), Room(0, 0, 0, 0, cols = 3, rows = 2),
        )
        for (room in rooms) {
            val taken = LinkedHashSet<Cell>()
            repeat(room.cols * room.rows) {
                val next = FolderLattice.nextCell(taken, room)
                // fits the screen, and a drag from the previous layout could have put it there
                assertTrue("$room: $next", room.fitsWith(taken, next))
                if (taken.size >= 2) assertTrue("$room: $next", next in FolderLattice.dropCandidates(taken, room))
                taken += next
            }
            // the folder filled the screen exactly: cols x rows
            assertTrue(room.fits(taken))
            assertEquals(room.cols * room.rows, taken.size)
        }
    }

    @Test
    fun placeWithAFixedScaleKeepsAnUnchangedPanelWhereItWas() {
        val l = FolderLattice.layout(listOf(Cell(0, 0), Cell(1, 0), Cell(2, 0)), 245f, 220f, 20f, 100f)
        val before = FolderLattice.place(l, 400f, 1000f, 1080f, 2000f, 30f)
        val originX = before.left + l.originX * before.scale
        val originY = before.top + l.originY * before.scale
        val during = FolderLattice.place(l, originX, originY, 1080f, 2000f, 30f, scale = before.scale)
        assertEquals(before, during)
    }

    // ------------------------------------------------------------------ lined up with the home grid

    // a 1080 px phone at density 3: home grid 24 px in from each edge; icon 54dp, cells 64..90dp
    private fun homeGrid(cols: Int, width: Float = 1032f) = ColumnGrid.of(24f, width, cols, minCellW = 192f, maxCellW = 270f)

    private fun gridRoom(g: ColumnGrid, anchorX: Float) =
        FolderLattice.room(anchorX, 1000f, 1080f, 2000f, g.cellW, 250f, 42f, 144f, 36f, padX = 0f, marginX = g.left).copy(cols = g.cells)

    /** Left edge (container px) of the folder cell [c] in layout [l] placed at [p]. */
    private fun cellLeft(l: LatticeLayout, p: LatticePlacement, c: Cell) = p.left + p.padLeft + l.cells.getValue(c).x

    @Test
    fun columnGridSplitsOnlyWideColumns() {
        val phone = homeGrid(4)
        assertEquals(1, phone.split) // 258 px: wider than the classic cell, but two would be too narrow
        assertEquals(258f, phone.cellW, 0.01f)
        assertEquals(1056f, phone.right, 0.01f)
        val tablet = homeGrid(5, width = 2400f) // 480 px columns: two cells each
        assertEquals(2, tablet.split)
        assertEquals(10, tablet.cells)
        val crowded = homeGrid(7) // narrower than the minimum: still one cell per home column
        assertEquals(1, crowded.split)
        assertEquals(7, crowded.cells)
        // the capacity is exactly the home columns: no off-by-a-few-px loss of the last one
        for (cols in 3..7) assertEquals(cols, FolderLattice.room(540f, 1000f, 1080f, 2000f, homeGrid(cols).cellW, 250f, 42f, 144f, 36f, padX = 0f, marginX = 24f).cols)
    }

    @Test
    fun centredThreeWideFolderOnAFiveColumnGridOffersBothSideColumns() {
        val g = homeGrid(5)
        val anchor = g.left + 2.5f * g.colW // folder icon in the middle column
        val occupied = setOf(Cell(0, 0), Cell(1, 0), Cell(2, 0))
        val l = FolderLattice.layout(occupied, g.cellW, 250f, 42f, 144f, padX = 0f)
        val open = FolderLattice.placeOnGrid(l, g, anchor, 1000f, 2000f, 36f)!!
        // on home columns 1..3, exactly
        assertEquals(g.left + g.colW, cellLeft(l, open, Cell(0, 0)), 0.01f)
        assertEquals(g.left + 4 * g.colW, open.left + l.width, 0.01f)
        // dragging offers home columns 0 and 4
        val candidates = FolderLattice.dropCandidates(occupied, gridRoom(g, anchor))
        assertTrue(Cell(-1, 0) in candidates && Cell(3, 0) in candidates)
        // the drag-time panel (origin frozen) covers the whole home grid; the existing cells stay put
        val origin = open.left + l.originX
        val drag = FolderLattice.layout(occupied + Cell(-1, 0) + Cell(3, 0), g.cellW, 250f, 42f, 144f, padX = 0f)
        val during = FolderLattice.placeOnGrid(drag, g, origin, 1000f, 2000f, 36f)!!
        assertEquals(g.left, during.left, 0.01f)
        assertEquals(g.right, during.left + drag.width, 0.01f)
        for (c in occupied) assertEquals(cellLeft(l, open, c), cellLeft(drag, during, c), 0.01f)
        // dropped into column 0: the panel stays where it was (origin kept), cells on the grid
        val after = FolderLattice.layout(occupied + Cell(-1, 0), g.cellW, 250f, 42f, 144f, padX = 0f)
        val settled = FolderLattice.placeOnGrid(after, g, origin, 1000f, 2000f, 36f)!!
        assertEquals(g.left, settled.left, 0.01f)
        for (c in occupied) assertEquals(cellLeft(l, open, c), cellLeft(after, settled, c), 0.01f)
    }

    @Test
    fun gridPlacementShiftsByWholeColumnsAndKeepsAMinimumWidthOnTheGrid() {
        val g = homeGrid(5)
        // folder icon in column 0: the pair goes onto columns 0..1, not half off the grid
        val pair = FolderLattice.layout(listOf(Cell(0, 0), Cell(1, 0)), g.cellW, 250f, 42f, 144f, padX = 0f)
        val p = FolderLattice.placeOnGrid(pair, g, g.left + 0.5f * g.colW, 1000f, 2000f, 36f, minWidth = 600f)!!
        assertEquals(g.left, cellLeft(pair, p, Cell(0, 0)), 0.01f)
        // the panel is 600 wide, its extra width all on the right, inside the grid
        assertEquals(0f, p.padLeft, 0.01f)
        assertTrue(p.left >= g.left - 0.01f && p.left + 600f <= g.right + 0.01f)
        // in the middle the extra width is split evenly
        val mid = FolderLattice.placeOnGrid(pair, g, 540f, 1000f, 2000f, 36f, minWidth = 600f)!!
        assertEquals((600f - pair.width) / 2, mid.padLeft, 0.01f)
        // every cell boundary is a grid boundary, wherever the icon is
        for (k in 0 until 5) {
            val q = FolderLattice.placeOnGrid(pair, g, g.left + (k + 0.5f) * g.colW, 1000f, 2000f, 36f)!!
            val col = (cellLeft(pair, q, Cell(0, 0)) - g.left) / g.colW
            assertEquals(Math.round(col).toFloat(), col, 0.001f)
        }
        // wider than the grid: no grid placement (free placement scales it)
        val six = FolderLattice.layout((0..5).map { Cell(it - 2, 0) }, g.cellW, 250f, 42f, 144f, padX = 0f)
        assertEquals(null, FolderLattice.placeOnGrid(six, g, 540f, 1000f, 2000f, 36f))
    }

    // ------------------------------------------------------------------ on screen through a drag

    // the popup's numbers on a phone 2000 px tall at density 3 (FolderMetrics): pad 14dp, header 48dp,
    // margin 12dp, minimum panel width 200dp; cells as tall as an icon with its label. The screen is as
    // wide as the grid plus its edges (1080 px for homeGrid's default).
    private fun screenW(g: ColumnGrid) = g.right + g.left
    private val screenH = 2000f
    private val cellH = 250f
    private val pad = 42f
    private val header = 144f
    private val marginY = 36f
    private val minW = 600f

    /** What the popup draws for [cells] around [anchorX]/[anchorY] on [g] (FolderPopup's pipeline). */
    private fun drawn(g: ColumnGrid, cells: Collection<Cell>, anchorX: Float, anchorY: Float, scale: Float? = null) =
        FolderLattice.panel(FolderLattice.layout(cells, g.cellW, cellH, pad, header, padX = 0f), g, anchorX, anchorY, screenW(g), screenH, marginY, minW, scale)

    /** Left edge (container px) of cell [c] as drawn: panel left + extra width + cell offset. */
    private fun drawnLeft(d: Pair<LatticeLayout, LatticePlacement>, c: Cell) = d.second.left + d.second.padLeft + d.first.cells.getValue(c).x

    /** The panel and each of [shown] lie inside the home grid's edges and the vertical margins, at full size. */
    private fun assertOnScreen(what: String, g: ColumnGrid, d: Pair<LatticeLayout, LatticePlacement>, shown: Collection<Cell>) {
        val (panel, p) = d
        val lo = g.left - 0.01f
        val hi = screenW(g) - g.left + 0.01f
        assertEquals("$what: scale", 1f, p.scale, 0.0001f)
        assertTrue("$what: panel x ${p.left}..${p.left + panel.width} outside $lo..$hi", p.left >= lo && p.left + panel.width <= hi)
        assertTrue("$what: panel y ${p.top}..${p.top + panel.height}", p.top >= marginY - 0.01f && p.top + panel.height <= screenH - marginY + 0.01f)
        for (c in shown) {
            val x = drawnLeft(d, c)
            assertTrue("$what: cell $c x $x..${x + g.cellW} outside $lo..$hi", x >= lo && x + g.cellW <= hi)
            // on a home column boundary
            val col = (x - g.left) / g.cellW
            assertEquals("$what: cell $c off the grid", Math.round(col).toFloat(), col, 0.001f)
        }
    }

    /**
     * Opens [occupied] from a folder icon at [iconX] on [g], drags (candidates offered at the frozen
     * origin), and drops each app on each candidate: the panel and every cell stay on screen throughout,
     * and the drop leaves the cells where they were during the drag. Returns the candidates.
     */
    private fun assertOnScreenThroughADrag(g: ColumnGrid, occupied: Set<Cell>, iconX: Float, iconY: Float = 1000f): List<Cell> {
        val name = "${g.cols}x${g.split} cols, icon at $iconX, $occupied"
        val open = drawn(g, occupied, iconX, iconY)
        assertOnScreen("$name, open", g, open, occupied)
        // drag start: the origin freezes where the open panel has it
        val originX = open.second.left + open.first.originX
        val originY = open.second.top + open.first.originY
        val room = FolderLattice.roomOnGrid(g, originX, originY, screenH, cellH, pad, header, marginY)
        val candidates = FolderLattice.dropCandidates(occupied, room)
        val during = drawn(g, occupied + candidates, originX, originY, scale = 1f)
        assertOnScreen("$name, dragging", g, during, occupied + candidates)
        // existing cells only slide, by whole columns
        for (c in occupied) {
            val cols = (drawnLeft(during, c) - drawnLeft(open, c)) / g.cellW
            assertEquals("$name: $c slid by $cols columns", Math.round(cols).toFloat(), cols, 0.001f)
        }
        // drop: the panel stays where it was during the drag
        val settledX = during.second.left + during.first.originX
        val settledY = during.second.top + during.first.originY
        for (from in occupied) for (to in candidates) {
            val after = occupied - from + to
            val dropped = drawn(g, after, settledX, settledY)
            assertOnScreen("$name, dropped $from on $to", g, dropped, after)
            for (c in after) assertEquals("$name, dropped $from on $to: $c moved", drawnLeft(during, c), drawnLeft(dropped, c), 0.01f)
        }
        return candidates
    }

    @Test
    fun threeWideFolderAtTheLeftEdgeOfAFourColumnGridStaysOnScreen() {
        // the reported case: 3×3 (and 3 wide, 4 tall) folder on home columns 0..2 of a 4-column phone grid;
        // both side columns used to be offered, the drag-time panel was 5 columns wide and ran off the left
        val g = homeGrid(4)
        val iconX = g.left + 0.5f * g.colW
        for (rows in 3..4) {
            val occupied = (0..2).flatMap { x -> (0 until rows).map { y -> Cell(x, y) } }.toSet()
            val open = drawn(g, occupied, iconX, 1000f)
            assertEquals(g.left, drawnLeft(open, Cell(0, 0)), 0.01f)
            val candidates = assertOnScreenThroughADrag(g, occupied, iconX)
            assertTrue(candidates.any { it.x == 3 }) // the free column on the right
            assertTrue(candidates.none { it.x == -1 }) // nothing left of the grid
            assertTrue(candidates.any { it.y == -1 } && candidates.any { it.y == rows }) // rows above and below
        }
    }

    @Test
    fun threeWideFolderCentredOnAFiveColumnGridOffersBothSidesOnScreen() {
        val g = homeGrid(5)
        val occupied = (0..2).flatMap { x -> (-1..1).map { y -> Cell(x, y) } }.toSet()
        val candidates = assertOnScreenThroughADrag(g, occupied, g.left + 2.5f * g.colW)
        assertTrue(candidates.any { it.x == -1 } && candidates.any { it.x == 3 })
    }

    @Test
    fun narrowFolderAtTheGridEdgeSlidesOnceToOfferBothSides() {
        // 2 wide on columns 0..1 of 4: a column on each side fits only after sliding one column right
        val g = homeGrid(4)
        val occupied = setOf(Cell(0, 0), Cell(1, 0))
        val candidates = assertOnScreenThroughADrag(g, occupied, g.left + 0.5f * g.colW)
        assertTrue(candidates.any { it.x == -1 } && candidates.any { it.x == 2 })
    }

    @Test
    fun everyFolderOnEveryGridStaysOnScreenThroughADrag() {
        val grids = (3..6).map { homeGrid(it) } + homeGrid(5, width = 2400f - 48f) // a tablet: split columns
        for (g in grids) {
            val rowsFit = ((screenH - 2 * marginY - 2 * pad - header) / cellH).toInt()
            for (w in 2..g.cells) for (k in 0..w - 2) for (h in 1..rowsFit) {
                // w wide (the origin pair inside), h tall
                val occupied = (-k until w - k).flatMap { x -> (0 until h).map { y -> Cell(x, y) } }.toSet()
                for (col in 0 until g.cols) assertOnScreenThroughADrag(g, occupied, g.left + (col + 0.5f) * g.colW, iconY = 300f + 140f * col)
            }
        }
    }

    @Test
    fun folderOpenedMidSwipeStaysOnScreen() {
        // the reported case: a folder tapped while the home pages swiped. Its icon and its page's grid
        // were measured shifted by part of a page; lined up with that grid, the panel ran off the screen
        val settled = homeGrid(4)
        val w = screenW(settled)
        assertEquals(settled, settled.settledIn(w)) // a resting grid is used as it is
        val shapes = listOf(
            (-1..2).flatMap { x -> (-1..1).map { y -> Cell(x, y) } }.toSet(), // full width
            (0..2).flatMap { x -> (0..1).map { y -> Cell(x, y) } }.toSet(),
            setOf(Cell(0, 0), Cell(1, 0)),
        )
        for (fraction in listOf(-0.6f, -0.35f, -0.1f, 0.1f, 0.35f, 0.6f)) {
            val shift = fraction * w
            val shifted = settled.copy(left = settled.left + shift)
            assertEquals("fraction $fraction", settled, shifted.settledIn(w))
            for (occupied in shapes) for (col in 0 until settled.cols) {
                val iconX = settled.left + (col + 0.5f) * settled.colW + shift
                val layout = FolderLattice.layout(occupied, settled.cellW, cellH, pad, header, padX = 0f)
                if (occupied.size == 12) {
                    val before = FolderLattice.panel(layout, shifted, iconX, 1000f, w, screenH, marginY, minW)
                    assertTrue("fraction $fraction: lined up with the shifted grid the panel should leave the screen", before.second.left < 0f || before.second.left + before.first.width > w)
                }
                // the popup's grid, even with the icon still measured mid-swipe: on screen, on the columns
                val after = FolderLattice.panel(layout, shifted.settledIn(w), iconX, 1000f, w, screenH, marginY, minW)
                assertOnScreen("fraction $fraction, icon column $col, $occupied", settled, after, occupied)
            }
        }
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
