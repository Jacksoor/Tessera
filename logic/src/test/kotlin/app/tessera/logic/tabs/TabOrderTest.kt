package app.tessera.logic.tabs

import app.tessera.logic.tabs.TabOrder.Side
import app.tessera.logic.tabs.TabOrder.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabOrderTest {
    // positions interleave visible and sensitive tabs, as older data may
    private val tabs = listOf(
        Tab(1, 0, false), Tab(2, 1, true), Tab(3, 2, false), Tab(4, 3, false), Tab(5, 4, true),
    )

    @Test fun displayPutsSensitiveAfterVisible() {
        assertEquals(listOf(1L, 3, 4, 2, 5), TabOrder.display(tabs).map { it.id })
    }

    @Test fun stepMovesWithinGroup() {
        assertEquals(listOf(3L, 1, 4, 2, 5), TabOrder.step(tabs, 3, -1))
        assertEquals(listOf(1L, 4, 3, 2, 5), TabOrder.step(tabs, 3, +1))
        assertEquals(listOf(1L, 3, 4, 5, 2), TabOrder.step(tabs, 2, +1))
    }

    @Test fun stepStopsAtGroupEdges() {
        assertNull(TabOrder.step(tabs, 1, -1)) // first tab after All
        assertNull(TabOrder.step(tabs, 4, +1)) // last visible can't pass into hidden
        assertNull(TabOrder.step(tabs, 2, -1)) // first hidden can't pass into visible
        assertNull(TabOrder.step(tabs, 5, +1))
        assertFalse(TabOrder.canStep(tabs, 99, 1))
        assertTrue(TabOrder.canStep(tabs, 3, -1))
    }

    @Test fun moveAcrossGroupsIsRefused() {
        assertNull(TabOrder.move(tabs, 0, 3))
        assertEquals(listOf(4L, 1, 3, 2, 5), TabOrder.move(tabs, 2, 0))
    }

    @Test fun positionsRenumberOnlyChanged() {
        val ids = TabOrder.step(tabs, 3, -1)!!
        // display index becomes the position: 3→0, 1→1, 4→2, 2→3, 5→4 (unchanged, left out)
        assertEquals(mapOf(3L to 0, 1L to 1, 4L to 2, 2L to 3), TabOrder.positions(tabs, ids))
    }

    // ---- side

    @Test fun sideParsesStoredValue() {
        assertEquals(Side.LEFT, Side.fromKey("left"))
        assertEquals(Side.LEFT, Side.fromKey(" Left "))
        assertEquals(Side.RIGHT, Side.fromKey("right"))
        assertEquals(Side.RIGHT, Side.fromKey(null))
        assertEquals(Side.RIGHT, Side.fromKey("up"))
        assertEquals("left", Side.LEFT.key)
    }

    @Test fun displayLeftPutsSensitiveFirst() {
        assertEquals(listOf(2L, 5, 1, 3, 4), TabOrder.display(tabs, Side.LEFT).map { it.id })
        assertEquals(listOf(1L, 3, 4, 2, 5), TabOrder.display(tabs, Side.RIGHT).map { it.id })
    }

    @Test fun pagesRightPutRevealedAfterLastTab() {
        assertEquals(listOf(null, 1L, 3L, 4L), TabOrder.pages(tabs, emptySet(), Side.RIGHT))
        assertEquals(listOf(null, 1L, 3L, 4L, 2L, 5L), TabOrder.pages(tabs, setOf(2, 5), Side.RIGHT))
    }

    @Test fun pagesLeftPutRevealedBeforeAll() {
        assertEquals(listOf(null, 1L, 3L, 4L), TabOrder.pages(tabs, emptySet(), Side.LEFT))
        assertEquals(listOf(2L, 5L, null, 1L, 3L, 4L), TabOrder.pages(tabs, setOf(2, 5), Side.LEFT))
        assertEquals(listOf(5L, null, 1L, 3L, 4L), TabOrder.pages(tabs, setOf(5), Side.LEFT))
    }

    @Test fun revealLandsOnHiddenTabNearestTheVisibleOnes() {
        assertEquals(2L, TabOrder.revealLanding(tabs, Side.RIGHT)) // right after the last tab
        assertEquals(5L, TabOrder.revealLanding(tabs, Side.LEFT)) // right before All
        assertNull(TabOrder.revealLanding(tabs.filter { !it.sensitive }, Side.LEFT))
    }

    @Test fun stepLeftSideStaysInGroup() {
        // display LEFT: 2 5 | 1 3 4
        assertEquals(listOf(5L, 2, 1, 3, 4), TabOrder.step(tabs, 2, +1, Side.LEFT))
        assertNull(TabOrder.step(tabs, 5, +1, Side.LEFT)) // last hidden can't pass All into visible
        assertNull(TabOrder.step(tabs, 1, -1, Side.LEFT)) // first visible can't pass All into hidden
        assertNull(TabOrder.step(tabs, 2, -1, Side.LEFT))
        assertNull(TabOrder.step(tabs, 4, +1, Side.LEFT))
        assertEquals(listOf(2L, 5, 3, 1, 4), TabOrder.step(tabs, 3, -1, Side.LEFT))
        assertTrue(TabOrder.canStep(tabs, 5, -1, Side.LEFT))
        assertFalse(TabOrder.canStep(tabs, 5, +1, Side.LEFT))
    }

    @Test fun switchingSidesKeepsEachGroupsOrder() {
        // a reorder stored while on the left reads back the same within each group on the right
        val ids = TabOrder.step(tabs, 2, +1, Side.LEFT)!!
        val renumbered = tabs.map { t -> t.copy(position = ids.indexOf(t.id)) }
        assertEquals(listOf(1L, 3, 4, 5, 2), TabOrder.display(renumbered, Side.RIGHT).map { it.id })
        assertEquals(listOf(5L, 2, 1, 3, 4), TabOrder.display(renumbered, Side.LEFT).map { it.id })
        assertEquals(2L, TabOrder.revealLanding(renumbered, Side.LEFT))
        assertEquals(5L, TabOrder.revealLanding(renumbered, Side.RIGHT))
    }

    @Test fun relativeOrderOfHiddenKeptWhenVisibleMoves() {
        val ids = TabOrder.move(tabs, 0, 2)!!
        val renumbered = tabs.map { t -> t.copy(position = ids.indexOf(t.id)) }
        assertEquals(listOf(3L, 4, 1, 2, 5), TabOrder.display(renumbered).map { it.id })
    }
}
