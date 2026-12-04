package app.tessera.logic.folder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderPreviewGridTest {
    private val eps = 1e-4f

    private fun sizeFor(g: Int) = (1f - 0.08f * (g + 1)) / g
    private fun cxOf(col: Float, g: Int) = 0.08f + col * (sizeFor(g) + 0.08f) + sizeFor(g) / 2

    @Test fun threeInARowPlusOneBelowKeepsGapsAndCentresVertically() {
        val cells = listOf(Cell(0, 0), Cell(1, 0), Cell(2, 0), Cell(2, 1))
        val placed = FolderPreview.grid(cells, 9)
        assertEquals(4, placed.size)
        val s = sizeFor(3)
        for (p in placed) assertEquals(s, p.item.size, eps)
        assertEquals(cxOf(0f, 3), placed[0].item.cx, eps)
        assertEquals(cxOf(2f, 3), placed[3].item.cx, eps)
        // two rows on a 3x3 grid: centred vertically (half a step down)
        assertEquals(cxOf(0.5f, 3), placed[0].item.cy, eps)
        assertEquals(cxOf(1.5f, 3), placed[3].item.cy, eps)
    }

    @Test fun gapsAreKept() {
        val cells = listOf(Cell(0, 0), Cell(2, 2))
        val placed = FolderPreview.grid(cells, 9)
        assertEquals(cxOf(0f, 3), placed[0].item.cx, eps)
        assertEquals(cxOf(2f, 3), placed[1].item.cx, eps)
        assertEquals(cxOf(2f, 3), placed[1].item.cy, eps)
    }

    @Test fun nonSquareShapesAreCentred() {
        val row = FolderPreview.grid(listOf(Cell(4, 7), Cell(5, 7), Cell(6, 7)), 9).map { it.item }
        assertEquals(sizeFor(3), row[0].size, eps)
        assertTrue(row.all { Math.abs(it.cy - 0.5f) < eps })
        assertEquals(cxOf(0f, 3), row[0].cx, eps)

        val col = FolderPreview.grid(listOf(Cell(0, 0), Cell(0, 1), Cell(0, 2)), 9).map { it.item }
        assertTrue(col.all { Math.abs(it.cx - 0.5f) < eps })
        assertEquals(cxOf(0f, 3), col[0].cy, eps)

        // 2 wide, 3 tall: g = 3, centred horizontally by half a step
        val tall = FolderPreview.grid(listOf(Cell(0, 0), Cell(1, 0), Cell(0, 1), Cell(0, 2)), 9).map { it.item }
        assertEquals(cxOf(0.5f, 3), tall[0].cx, eps)
        assertEquals(cxOf(1.5f, 3), tall[1].cx, eps)
        assertEquals(cxOf(2f, 3), tall[3].cy, eps)
    }

    @Test fun tooManyAppsForPreviewCountFallsBackToCompact() {
        val cells = FolderLattice.cellsFor(4)
        assertEquals(FolderPreview.compact(cells, 3), FolderPreview.grid(cells, 3))
        assertEquals(3, FolderPreview.grid(cells, 3).size)
    }

    @Test fun boundingBoxFourWideFallsBackToCompact() {
        val cells = listOf(Cell(0, 0), Cell(1, 0), Cell(2, 0), Cell(3, 0))
        assertEquals(FolderPreview.compact(cells, 9), FolderPreview.grid(cells, 9))
    }

    @Test fun singleAppIsOneBigCentredIcon() {
        val p = FolderPreview.grid(listOf(Cell(5, -3)), 4).single().item
        assertEquals(0.5f, p.cx, eps); assertEquals(0.5f, p.cy, eps)
        assertEquals(sizeFor(1), p.size, eps)
    }

    @Test fun twoByTwoMatchesCompact() {
        val cells = listOf(Cell(1, 1), Cell(0, 0), Cell(0, 1), Cell(1, 0))
        val byCell = FolderPreview.grid(cells, 4).associate { cells[it.index] to it.item }
        val compact = FolderPreview.compact(cells, 4).associate { cells[it.index] to it.item }
        for (c in cells) {
            assertEquals(compact[c]!!.cx, byCell[c]!!.cx, eps)
            assertEquals(compact[c]!!.cy, byCell[c]!!.cy, eps)
            assertEquals(compact[c]!!.size, byCell[c]!!.size, eps)
        }
    }

    @Test fun fallbackKeepsReadingOrder() {
        val cells = listOf(Cell(3, 1), Cell(0, 0), Cell(1, 0), Cell(2, 0), Cell(3, 0))
        val order = FolderPreview.grid(cells, 9).map { cells[it.index] }
        assertEquals(cells.sortedWith(compareBy({ it.y }, { it.x })), order)
    }

    @Test fun edgeCases() {
        assertEquals(emptyList<PlacedPreview>(), FolderPreview.grid(emptyList(), 4))
        assertEquals(emptyList<PlacedPreview>(), FolderPreview.grid(listOf(Cell(0, 0)), 0))
    }

    // ---- window rules ----

    private fun lattice(width: Int, rows: List<List<Boolean>>, dx: Int = 0, dy: Int = 0): List<Cell> =
        rows.flatMapIndexed { y, r -> r.mapIndexedNotNull { x, on -> if (on) Cell(x + dx, y + dy) else null } }

    private fun shown(cells: List<Cell>, count: Int) = FolderPreview.grid(cells, count).map { cells[it.index] }.toSet()

    @Test fun gridSizeFollowsPreviewCount() {
        assertEquals(1 to 1, FolderPreview.gridSize(1))
        assertEquals(2 to 1, FolderPreview.gridSize(2))
        assertEquals(2 to 2, FolderPreview.gridSize(3))
        assertEquals(2 to 2, FolderPreview.gridSize(4))
        assertEquals(3 to 3, FolderPreview.gridSize(5))
        assertEquals(3 to 3, FolderPreview.gridSize(9))
    }

    /** 4 columns, 15 apps: origin pair in row 1 at columns 2,3; an empty cell at the start of row 4. */
    private val userFolder: List<Cell> = run {
        val t = true; val f = false
        lattice(4, listOf(
            listOf(t, t, t, t),
            listOf(t, t, t, t),
            listOf(t, t, t, t),
            listOf(f, t, t, t),
        ), dx = -2, dy = 0)
    }

    @Test fun userCaseShowsTheOriginTwoByTwoBlock() {
        assertEquals(15, userFolder.size)
        val placed = FolderPreview.grid(userFolder, 4)
        assertEquals(setOf(Cell(0, 0), Cell(1, 0), Cell(0, 1), Cell(1, 1)), placed.map { userFolder[it.index] }.toSet())
        val s = sizeFor(2)
        for (p in placed) {
            assertEquals(s, p.item.size, eps)
            val c = userFolder[p.index]
            assertEquals(cxOf(c.x.toFloat(), 2), p.item.cx, eps)
            assertEquals(cxOf(c.y.toFloat(), 2), p.item.cy, eps)
        }
    }

    @Test fun windowWithAHoleFallsBack() {
        val cells = userFolder - Cell(1, 1) // hole in the only 2x2 around the origin below; above is empty
        val expected = FolderPreview.compact(cells, 4)
        assertEquals(expected, FolderPreview.grid(cells, 4))
    }

    @Test fun threeByThreeWindowForNine() {
        val cells = (-3..4).flatMap { x -> (-3..4).map { y -> Cell(x, y) } }
        val got = shown(cells, 9)
        assertEquals(9, got.size)
        // centred on the origin: columns 0..2 or -1..1, rows -1..1 (rank decides between the two)
        assertTrue(got.all { it.y in -1..1 })
        val xs = got.map { it.x }.toSet()
        assertTrue(xs == setOf(-1, 0, 1) || xs == setOf(0, 1, 2))
        val placed = FolderPreview.grid(cells, 9)
        assertEquals(sizeFor(3), placed[0].item.size, eps)
    }

    @Test fun twoByOneWindow() {
        // a 2-app preview over a bigger folder: the origin pair itself, side by side, vertically centred
        val placed = FolderPreview.grid(userFolder, 2)
        assertEquals(setOf(Cell(0, 0), Cell(1, 0)), placed.map { userFolder[it.index] }.toSet())
        assertTrue(placed.all { Math.abs(it.item.cy - 0.5f) < eps })
        assertEquals(sizeFor(2), placed[0].item.size, eps)
    }

    @Test fun wholeFolderFitsAtTrueSpot() {
        val cells = listOf(Cell(0, 0), Cell(1, 0), Cell(0, 1))
        val placed = FolderPreview.grid(cells, 4)
        assertEquals(3, placed.size)
        assertEquals(cxOf(1f, 2), placed[1].item.cx, eps)
        assertEquals(cxOf(1f, 2), placed[2].item.cy, eps)
    }

    @Test fun originNearLatticeEdge() {
        // the folder only grows downwards and to the right of the origin pair (e.g. a bottom-left anchor
        // gave room up/right only); nothing exists above row 0 or left of column 0
        val cells = (0..4).flatMap { y -> (0..4).map { x -> Cell(x, y) } }
        assertEquals(setOf(Cell(0, 0), Cell(1, 0), Cell(0, 1), Cell(1, 1)), shown(cells, 4))
        assertEquals(setOf(Cell(0, 0), Cell(1, 0), Cell(2, 0), Cell(0, 1), Cell(1, 1), Cell(2, 1), Cell(0, 2), Cell(1, 2), Cell(2, 2)), shown(cells, 9))
    }

    @Test fun twoQualifyingWindowsPickLowestRankDeterministically() {
        // full rows above and below the origin pair: both 2x2 windows qualify and are equally centred
        val cells = (-1..2).flatMap { y -> (0..1).map { x -> Cell(x, y) } }.filter { it.y != 2 }
        val a = shown(cells, 4)
        val expectedRank = listOf(
            setOf(Cell(0, -1), Cell(1, -1), Cell(0, 0), Cell(1, 0)),
            setOf(Cell(0, 0), Cell(1, 0), Cell(0, 1), Cell(1, 1)),
        ).minByOrNull { w -> w.sumOf { FolderLattice.rank(it) } }!!
        assertEquals(expectedRank, a)
        assertEquals(FolderPreview.grid(cells, 4), FolderPreview.grid(cells.reversed().let { it.reversed() }, 4))
    }
}
