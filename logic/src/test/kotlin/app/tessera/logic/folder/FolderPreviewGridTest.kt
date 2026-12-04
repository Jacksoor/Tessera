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
}
