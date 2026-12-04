package app.tessera.logic.icons

import app.tessera.logic.icons.CustomIconRefs.Copied
import app.tessera.logic.icons.CustomIconRefs.Entry
import app.tessera.logic.icons.CustomIconRefs.External
import app.tessera.logic.icons.CustomIconRefs.Local
import app.tessera.logic.icons.CustomIconRefs.Unreadable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomIconRefsTest {
    private val content = "content://com.android.providers.media.documents/document/image%3A42"

    @Test fun parsesLocalAndExternal() {
        assertEquals(Local("a.png"), CustomIconRefs.parse("local:a.png"))
        assertEquals(External(content), CustomIconRefs.parse(content))
        assertEquals(External("file:///sdcard/x.png"), CustomIconRefs.parse("file:///sdcard/x.png"))
        assertNull(CustomIconRefs.parse(null))
        assertNull(CustomIconRefs.parse(" "))
    }

    @Test fun rejectsPathTraversal() {
        assertNull(CustomIconRefs.parse("local:../databases/tessera.db"))
        assertNull(CustomIconRefs.parse("local:sub/x.png"))
        assertNull(CustomIconRefs.parse("local:.."))
        assertFalse(CustomIconRefs.isSafeFileName(""))
    }

    @Test fun fileNamesAreSafeAndUnique() {
        val a = CustomIconRefs.fileNameFor("com.google.android.gm/.ConversationListActivityGmail", 0, 1)
        val b = CustomIconRefs.fileNameFor("com.google.android.gm/.ConversationListActivityGmail", 0, 2)
        val work = CustomIconRefs.fileNameFor("com.google.android.gm/.ConversationListActivityGmail", 10, 1)
        assertTrue(a, CustomIconRefs.isSafeFileName(a))
        assertTrue(a.startsWith("com.google.android.gm-"))
        assertTrue(a != b && a != work)
        assertTrue(CustomIconRefs.isSafeFileName(CustomIconRefs.fileNameFor("ünïcødé/x y", 0, 3)))
    }

    @Test fun downscalesOnlyLargeImages() {
        assertEquals(4, CustomIconRefs.sampleSize(4000, 3000))
        assertEquals(1, CustomIconRefs.sampleSize(600, 600))
        assertEquals(512 to 384, CustomIconRefs.scaledSize(4000, 3000))
        assertEquals(200 to 100, CustomIconRefs.scaledSize(200, 100))
    }

    @Test fun planCopiesExternalKeepsMissingAndFindsOrphans() {
        val gmail = Entry("gm#0", content)
        val maps = Entry("maps#0", "local:maps.png")
        val gone = Entry("cam#0", "local:cam.png")
        val plan = CustomIconRefs.planMigration(listOf(gmail, maps, gone), setOf("maps.png", "old.png", "x.png.tmp"))
        assertEquals(listOf(gmail), plan.toCopy)
        assertEquals(listOf(gone), plan.missingLocal)
        assertEquals(listOf("old.png"), plan.orphanFiles)
    }

    @Test fun alreadyMigratedPlanIsEmpty() {
        val plan = CustomIconRefs.planMigration(listOf(Entry("gm#0", "local:gm.png")), setOf("gm.png"))
        assertTrue(plan.toCopy.isEmpty() && plan.missingLocal.isEmpty() && plan.orphanFiles.isEmpty())
    }

    @Test fun unreadableSourceKeepsTheSetting() {
        val ok = Entry("gm#0", content)
        val bad = Entry("maps#0", "content://gone/1")
        val rescued = Entry("cam#0", "content://gone/2")
        val (updates, unreadable) = CustomIconRefs.applyResults(mapOf(
            ok to Copied("gm.png"), bad to Unreadable(), rescued to Unreadable(rescuedFileName = "cam.png"),
        ))
        assertEquals(mapOf("gm#0" to "local:gm.png", "cam#0" to "local:cam.png"), updates)
        // No update for maps: its old ref (and label) stay; it is only reported.
        assertEquals(setOf("maps#0"), unreadable)
    }
}
