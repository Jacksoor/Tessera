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

    @Test fun previewCountLimitsToInnermostApps() {
        val cells = FolderLattice.cellsFor(12)
        val placed = FolderPreview.spatial(cells, 4)
        assertEquals(4, placed.size)
        val shown = placed.map { cells[it.index] }.toSet()
        assertEquals(cells.sortedBy { FolderLattice.rank(it) }.take(4).toSet(), shown)
        assertMirrors(cells, placed)
    }

    @Test fun cropsAroundTheOriginWhenTooWide() {
        // a row of 7 with the origin pair in the middle: a 4-wide preview keeps the origin pair
        val cells = (-3..3).map { Cell(it, 0) }
        val placed = FolderPreview.spatial(cells, 9, maxSide = 4)
        val shown = placed.map { cells[it.index] }
        assertEquals(4, shown.size)
        assertTrue(Cell(0, 0) in shown && Cell(1, 0) in shown)
        assertTrue(shown.maxOf { it.x } - shown.minOf { it.x } + 1 <= 4)
        assertMirrors(cells, placed)
    }

    @Test fun croppedWindowIsFilledUpWithLaterApps() {
        // the first 3 apps span 4 columns; the 3×3 window around the origin drops (3,0) and takes
        // the later (2,2) instead
        val cells = listOf(Cell(0, 0), Cell(1, 0), Cell(3, 0), Cell(2, 2))
        assertTrue(FolderLattice.rank(Cell(2, 2)) > FolderLattice.rank(Cell(3, 0)))
        val placed = FolderPreview.spatial(cells, 3, maxSide = 3)
        assertEquals(setOf(Cell(0, 0), Cell(1, 0), Cell(2, 2)), placed.map { cells[it.index] }.toSet())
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
