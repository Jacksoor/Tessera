package app.tessera.logic.tabs

import app.tessera.logic.tabs.RememberedMembers.Row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RememberedMembersTest {
    private val old = "com.example/.OldMain"
    private val new = "com.example/.Main"

    @Test fun sameActivityNeedsNothing() {
        val r = RememberedMembers.remap(listOf(Row(1, new, 3)), listOf(new))
        assertTrue(r.isEmpty)
    }

    @Test fun renamedActivityMovesIntoTheSameTabAndPosition() {
        val r = RememberedMembers.remap(listOf(Row(1, old, 3), Row(2, old, null)), listOf(new, "com.example/.Other"))
        assertEquals(listOf(Row(1, old, 3), Row(2, old, null)), r.remove)
        assertEquals(listOf(Row(1, new, 3), Row(2, new, null)), r.add)
    }

    @Test fun tabThatAlreadyHoldsTheActivityOnlyLosesTheStaleRow() {
        val r = RememberedMembers.remap(listOf(Row(1, old, 0), Row(1, new, 5)), listOf(new))
        assertEquals(listOf(Row(1, old, 0)), r.remove)
        assertTrue(r.add.isEmpty())
    }

    @Test fun twoStaleActivitiesInOneTabBecomeOneRow() {
        val r = RememberedMembers.remap(listOf(Row(1, old, 0), Row(1, "com.example/.Older", 1)), listOf(new))
        assertEquals(2, r.remove.size)
        assertEquals(listOf(Row(1, new, 0)), r.add)
    }

    @Test fun nothingLaunchableKeepsTheRows() {
        assertTrue(RememberedMembers.remap(listOf(Row(1, old, 0)), emptyList()).isEmpty)
    }

    @Test fun stillLaunchableSecondaryActivityIsKept() {
        val r = RememberedMembers.remap(listOf(Row(1, "com.example/.Other", 0)), listOf(new, "com.example/.Other"))
        assertTrue(r.isEmpty)
    }
}
