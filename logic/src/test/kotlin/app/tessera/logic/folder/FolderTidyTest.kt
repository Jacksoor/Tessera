package app.tessera.logic.folder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderTidyTest {

    /** Apps named by position for readable failures. */
    private fun named(cells: Collection<Cell>): Map<String, Cell> = cells.associateBy { "${it.x},${it.y}" }

    private fun rect(xs: IntRange, ys: IntRange) = buildList { for (y in ys) for (x in xs) add(Cell(x, y)) }

    private fun after(cells: Map<String, Cell>, moves: Map<String, Cell>): Set<Cell> = (cells + moves).values.toSet()

    @Test
    fun userCase_twoAppsMovedOneColumnLeft_onlyThoseTwoGoBack() {
        // a 4×3 block; the user dragged (-2,-2) and (-2,0) one column to the left
        val start = rect(-2..1, -2..0) - Cell(-2, -2) - Cell(-2, 0) + Cell(-3, -2) + Cell(-3, 0)
        val cells = named(start)
        val moves = FolderTidy.tidy(cells)
        assertEquals(mapOf("-3,-2" to Cell(-2, -2), "-3,0" to Cell(-2, 0)), moves)
    }

    /**
     * A folder grown app by app: nothing moves, except where ring order itself leaves a gap (the last
     * cell of a ring, e.g. (3,-1) at n=29 between (3,-2) and (3,0)): one app closes it.
     */
    private fun assertTidy(what: String, cells: Map<String, Cell>, room: Room) {
        val moves = FolderTidy.tidy(cells, room)
        if (FolderTidy.holes(cells.values.toSet()).isEmpty()) {
            assertEquals(what, emptyMap<String, Cell>(), moves)
        } else {
            assertEquals(what, 1, moves.size)
            assertTrue(what, FolderTidy.holes(after(cells, moves)).isEmpty())
        }
    }

    @Test
    fun ringOrderGapIsClosedByOneMove() {
        val cells = named(FolderLattice.cellsFor(29))
        assertEquals(mapOf("3,-2" to Cell(3, -1)), FolderTidy.tidy(cells))
    }

    @Test
    fun alreadyTidyFoldersStayAsTheyAre() {
        for (n in 0..40) {
            val cells = named(FolderLattice.cellsFor(n))
            assertTidy("n=$n", cells, Room.UNLIMITED)
        }
        // a full rectangle, and a rectangle with a short outer row, anywhere around the origin
        assertEquals(emptyMap<String, Cell>(), FolderTidy.tidy(named(rect(-2..1, -2..0))))
        assertEquals(emptyMap<String, Cell>(), FolderTidy.tidy(named(rect(-1..2, -1..1) - Cell(2, 1) - Cell(1, 1))))
    }

    @Test
    fun foldersGrownNearAnEdgeAreTidy() {
        val rooms = listOf(Room(0, 3, 0, 4), Room(3, 0, 4, 0), Room(1, 1, 0, 6), Room(2, 2, 3, 0, cols = 6, rows = 4))
        for (room in rooms) for (n in 0..20) {
            val cells = named(FolderLattice.cellsFor(n, room))
            assertTidy("room=$room n=$n", cells, room)
        }
    }

    @Test
    fun emptyColumnsAndRowsBetweenAppsCollapseKeepingOrder() {
        // block at x=0..2, y=0..1; two apps two columns to the right (an empty column between), one row apart
        val block = rect(0..2, 0..1)
        val cells = named(block + Cell(4, 0) + Cell(4, 1))
        val moves = FolderTidy.tidy(cells)
        assertEquals(mapOf("4,0" to Cell(3, 0), "4,1" to Cell(3, 1)), moves)

        // an app two rows below the block: the empty row collapses, its column stays
        val below = named(block + Cell(1, 3))
        assertEquals(mapOf("1,3" to Cell(1, 2)), FolderTidy.tidy(below))
    }

    @Test
    fun columnFarLeftCollapsesThenJoinsTheBlockAtItsRow() {
        // the app sits left of the block in a row the block doesn't reach at its left edge
        val block = rect(0..3, 0..1) + Cell(1, -1)
        val cells = named(block + Cell(-3, -1))
        val moves = FolderTidy.tidy(cells)
        // collapses to (-1,-1), which is detached; the nearest free cell next to the block is (0,-1)
        assertEquals(mapOf("-3,-1" to Cell(0, -1)), moves)
    }

    @Test
    fun interiorHoleIsFilledByOneAppFromAPartialOuterRow() {
        // 3×3 block with the centre empty plus one app on a short bottom row
        val start = rect(-1..1, -1..1) - Cell(0, 0) + Cell(-1, 2)
        val cells = named(start)
        val moves = FolderTidy.tidy(cells)
        assertEquals(mapOf("-1,2" to Cell(0, 0)), moves)
        assertTrue(FolderTidy.holes(after(cells, moves)).isEmpty())
    }

    @Test
    fun interiorHolesInAFullRectangleTakeTheFewestApps() {
        // 4×3 with two holes inside: two apps move, the rest stay
        val start = rect(-1..2, -1..1) - Cell(0, 0) - Cell(1, 0)
        val cells = named(start)
        val moves = FolderTidy.tidy(cells)
        assertEquals(2, moves.size)
        val result = after(cells, moves)
        assertTrue(FolderTidy.holes(result).isEmpty())
        assertTrue(Cell(0, 0) in result && Cell(1, 0) in result)
        assertEquals(1, FolderTidy.components(result).size)
    }

    @Test
    fun gapInTheTopRowIsClosedFromThatRowsEnd() {
        // top row "X _ X X" above a full row: one move closes it
        val start = rect(0..3, 1..1) + Cell(0, 0) + Cell(2, 0) + Cell(3, 0)
        val cells = named(start)
        val moves = FolderTidy.tidy(cells)
        assertEquals(1, moves.size)
        assertTrue(FolderTidy.holes(after(cells, moves)).isEmpty())
    }

    @Test
    fun originAppsStayAndAFarBlockShiftsBackOverTheOrigin() {
        // origin pair untouched in the user case
        val start = rect(-2..1, -2..0) - Cell(-2, -2) - Cell(-2, 0) + Cell(-3, -2) + Cell(-3, 0)
        val moves = FolderTidy.tidy(named(start))
        assertTrue("0,0" !in moves && "1,0" !in moves)

        // everything dragged far to the right: the arrangement shifts as a whole so it covers the origin
        val far = named(rect(4..6, 2..3))
        val shifted = FolderTidy.tidy(far)
        assertEquals(far.mapValues { Cell(it.value.x - 4, it.value.y - 2) }, shifted)
    }

    @Test
    fun noMoveGrowsTheFolderBeyondItsRoom() {
        // an app two rows below a 2-row block, in a room 2 rows high: it collapses to (2,2), still
        // detached, and may only join the block inside those two rows
        val room = Room(1, 1, 0, 1, cols = 4, rows = 2)
        val start = rect(-1..2, 0..1) - Cell(2, 1) + Cell(2, 3)
        val cells = named(start)
        val moves = FolderTidy.tidy(cells, room)
        val result = after(cells, moves)
        assertTrue(room.fits(result))
        assertEquals(mapOf("2,3" to Cell(2, 1)), moves)
    }
}
