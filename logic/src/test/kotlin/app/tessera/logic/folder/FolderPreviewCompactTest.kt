package app.tessera.logic.folder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderPreviewCompactTest {
    private val eps = 1e-4f

    private fun layoutOf(n: Int) = FolderPreview.compact(FolderLattice.cellsFor(n), 9)

    @Test fun compactShapesFor1To9Apps() {
        // expected (columns, rows) of the compact grid
        // block is centred; a short last row is left-aligned, so 3 apps use a 2x2 block
        val shapes = mapOf(1 to (1 to 1), 2 to (2 to 1), 3 to (2 to 2), 4 to (2 to 2), 5 to (3 to 2), 6 to (3 to 2),
            7 to (3 to 3), 8 to (3 to 3), 9 to (3 to 3))
        for ((n, shape) in shapes) {
            val placed = layoutOf(n)
            assertEquals(n, placed.size)
            val cols = placed.map { it.item.cx }.distinctBy { (it * 1000).toInt() }.size
            val rows = placed.map { it.item.cy }.distinctBy { (it * 1000).toInt() }.size
            assertEquals("cols for $n", shape.first, cols)
            assertEquals("rows for $n", shape.second, rows)
            // same size for all, inside the unit square
            val s = placed.first().item.size
            for (p in placed) with(p.item) {
                assertEquals(s, size, eps)
                assertTrue(cx - size / 2 >= -eps && cx + size / 2 <= 1 + eps && cy - size / 2 >= -eps && cy + size / 2 <= 1 + eps)
            }
        }
    }

    @Test fun compactIsCentred() {
        for (n in 1..9) {
            val items = layoutOf(n).map { it.item }
            assertEquals("x centre for $n", 0.5f, (items.minOf { it.cx - it.size / 2 } + items.maxOf { it.cx + it.size / 2 }) / 2, eps)
            assertEquals("y centre for $n", 0.5f, (items.minOf { it.cy - it.size / 2 } + items.maxOf { it.cy + it.size / 2 }) / 2, eps)
        }
    }

    @Test fun fourAppsAreA2x2() {
        val p = layoutOf(4)
        assertEquals(2, p.map { it.item.cx }.distinct().size)
        assertEquals(2, p.map { it.item.cy }.distinct().size)
    }

    @Test fun fillsInOpenFoldersReadingOrder() {
        // lattice cells deliberately given out of reading order; ring order is not row order
        val cells = listOf(Cell(1, 1), Cell(0, 0), Cell(0, 1), Cell(1, 0))
        val placed = FolderPreview.compact(cells, 4)
        val order = placed.map { cells[it.index] }
        assertEquals(listOf(Cell(0, 0), Cell(1, 0), Cell(0, 1), Cell(1, 1)), order)
        // in the preview: row by row, left to right
        val sorted = placed.sortedWith(compareBy({ it.item.cy }, { it.item.cx }))
        assertEquals(placed.map { it.index }, sorted.map { it.index })
    }

    @Test fun readingOrderOfAFoldersGrownToTheLeft() {
        val room = Room(left = 4, right = 0, up = 0, down = 6)
        val cells = FolderLattice.cellsFor(4, room)
        val order = FolderPreview.compact(cells, 4).map { cells[it.index] }
        assertEquals(order.sortedWith(compareBy({ it.y }, { it.x })), order)
    }

    @Test fun previewCountTakesFirstAppsInReadingOrder() {
        val cells = FolderLattice.cellsFor(12)
        val placed = FolderPreview.compact(cells, 4)
        assertEquals(4, placed.size)
        assertEquals(cells.sortedWith(compareBy({ it.y }, { it.x })).take(4), placed.map { cells[it.index] })
        assertEquals(9, FolderPreview.compact(cells, 9).size)
    }

    @Test fun edgeCases() {
        assertEquals(emptyList<PlacedPreview>(), FolderPreview.compact(emptyList(), 4))
        assertEquals(emptyList<PlacedPreview>(), FolderPreview.compact(listOf(Cell(0, 0)), 0))
        val one = FolderPreview.compact(listOf(Cell(5, -3)), 4).single().item
        assertEquals(0.5f, one.cx, eps); assertEquals(0.5f, one.cy, eps)
    }
}
