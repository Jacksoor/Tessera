package app.tessera.logic.folder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sign

class FolderPreviewSpatialTest {
    private val eps = 1e-4f

    /** Every pair of previewed apps sits in the same direction, at the same step distance, as on the lattice. */
    private fun assertMirrors(cells: List<Cell>, placed: List<PlacedPreview>) {
        val step = placed.first().item.size + 0.08f
        for (a in placed) for (b in placed) {
            val ca = cells[a.index]; val cb = cells[b.index]
            assertEquals("dx ${ca} ${cb}", (cb.x - ca.x) * step, b.item.cx - a.item.cx, eps)
            assertEquals("dy ${ca} ${cb}", (cb.y - ca.y) * step, b.item.cy - a.item.cy, eps)
        }
        for (p in placed) with(p.item) {
            assertTrue("inside unit square: $this", cx - size / 2 >= -eps && cx + size / 2 <= 1 + eps && cy - size / 2 >= -eps && cy + size / 2 <= 1 + eps)
        }
    }

    @Test fun freshFolderMirrorsRingOrder() {
        for (n in 1..9) {
            val cells = FolderLattice.cellsFor(n)
            val placed = FolderPreview.spatial(cells, 9)
            assertEquals(n, placed.size)
            assertMirrors(cells, placed)
        }
    }

    @Test fun originPairIsSideBySide() {
        val cells = listOf(Cell(0, 0), Cell(1, 0))
        val (a, b) = FolderPreview.spatial(cells, 4)
        assertEquals(a.item.cy, b.item.cy, eps)
        assertTrue(b.item.cx > a.item.cx)
        assertEquals(0.5f, (a.item.cx + b.item.cx) / 2, eps) // centred
    }

    @Test fun folderNearTopRightGrowsLeftAndDownInThePreviewToo() {
        // like "Netzwerk" in the top-right corner: no room right or up
        val room = Room(left = 4, right = 0, up = 0, down = 6)
        val cells = FolderLattice.cellsFor(9, room)
        val placed = FolderPreview.spatial(cells, 9, maxSide = 4)
        assertMirrors(cells, placed)
        // nothing above the origin row and the origin pair is at the preview's top-right
        val origin = placed.first { cells[it.index] == Cell(1, 0) }
        assertEquals(placed.minOf { it.item.cy }, origin.item.cy, eps)
        assertEquals(placed.maxOf { it.item.cx }, origin.item.cx, eps)
    }

    @Test fun keepsGaps() {
        val cells = listOf(Cell(0, 0), Cell(2, 0))
        val placed = FolderPreview.spatial(cells, 4)
        assertMirrors(cells, placed)
        val step = placed[0].item.size + 0.08f
        assertEquals(2 * step, abs(placed[1].item.cx - placed[0].item.cx), eps)
    }

    /** The window a preview shows: the bounding box of the shown cells lies inside a [w]×[h] window. */
    private fun shownCells(cells: List<Cell>, placed: List<PlacedPreview>) = placed.map { cells[it.index] }.toSet()

    @Test fun fullerWindowWinsOverTheCentre() {
        // The user's "Medien" folder: 4×3 with 11 apps, bottom-left empty. Exact with 9 shows the
        // full 3×3 window (right three columns), not the 9 innermost apps scattered over 4 columns.
        val cells = (-1..2).flatMap { x -> (0..2).map { y -> Cell(x, y) } } - Cell(-1, 2)
        assertEquals(11, cells.size)
        val placed = FolderPreview.spatial(cells, 9)
        assertEquals((0..2).flatMap { x -> (0..2).map { y -> Cell(x, y) } }.toSet(), shownCells(cells, placed))
        assertMirrors(cells, placed)
    }

    @Test fun windowKeepsItsGaps() {
        // 10 apps in a 4×3 box, no full 3×3 window: the fullest one is shown with its gap in place
        val cells = (-1..2).flatMap { x -> (0..2).map { y -> Cell(x, y) } } - Cell(-1, 2) - Cell(2, 2)
        val placed = FolderPreview.spatial(cells, 9)
        assertEquals(8, placed.size)
        assertMirrors(cells, placed)
        // a 3×3 window: the step is that of a 3-wide grid, so the gap keeps its cell
        assertEquals((1f - 0.08f * 4) / 3, placed.first().item.size, eps)
    }

    @Test fun previewCountPicksAFullWindowAroundTheOrigin() {
        val cells = FolderLattice.cellsFor(12)
        val placed = FolderPreview.spatial(cells, 4)
        val shown = shownCells(cells, placed)
        assertEquals(4, shown.size)
        assertTrue(Cell(0, 0) in shown && Cell(1, 0) in shown)
        assertEquals(2, shown.maxOf { it.x } - shown.minOf { it.x } + 1)
        assertEquals(2, shown.maxOf { it.y } - shown.minOf { it.y } + 1)
        assertMirrors(cells, placed)
    }

    @Test fun cropsAroundTheOriginWhenTooWide() {
        // a row of 7 with the origin pair in the middle: a 3×3 window keeps the origin pair
        val cells = (-3..3).map { Cell(it, 0) }
        val placed = FolderPreview.spatial(cells, 9)
        val shown = shownCells(cells, placed)
        assertEquals(3, shown.size)
        assertTrue(Cell(0, 0) in shown && Cell(1, 0) in shown)
        assertMirrors(cells, placed)
    }

    @Test fun smallFolderIsShownWhole() {
        // fits in 4×4 and has no more apps than the preview: everything, gaps included
        val cells = listOf(Cell(0, 0), Cell(1, 0), Cell(3, 0), Cell(2, 2))
        val placed = FolderPreview.spatial(cells, 9)
        assertEquals(cells.toSet(), shownCells(cells, placed))
        assertMirrors(cells, placed)
    }

    @Test fun edgeCases() {
        assertEquals(emptyList<PlacedPreview>(), FolderPreview.spatial(emptyList(), 4))
        assertEquals(emptyList<PlacedPreview>(), FolderPreview.spatial(listOf(Cell(0, 0)), 0))
        val one = FolderPreview.spatial(listOf(Cell(5, -3)), 4).single().item
        assertEquals(0.5f, one.cx, eps); assertEquals(0.5f, one.cy, eps)
        assertEquals(1f, sign(one.size))
    }
}
