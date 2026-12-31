package app.tessera.logic.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class FeedbackReportTest {
    private val utc = ZoneId.of("UTC")
    private val sensitive = SensitiveNames(
        tabNames = setOf("Secret"),
        appLabels = setOf("Bank App", "Chat"),
        packages = setOf("com.example.bank"),
    )

    private fun snapshot(omitted: String? = null) = FeedbackSnapshot(
        capturedAt = 0L,
        trigger = "shake",
        environment = listOf("App: Tessera 0.1.0 (12, debug)", "Device: Google Pixel"),
        surface = listOf("Surface: drawer", "Drawer: tab Secret"),
        settings = listOf("Shake to report: true"),
        recentActions = listOf("10:00:00.000 launch Bank App (com.example.bank/.Main)", "10:00:01.000 unlock", "10:00:02.000 launch Chatter"),
        screenshotOmitted = omitted,
    )

    @Test
    fun markdownHasHeaderSectionsAndRedacts() {
        val md = FeedbackReport.markdown(snapshot(), "  it broke  ", logIncluded = true, sensitive = sensitive, zone = utc)
        val md2 = FeedbackReport.markdown(snapshot(), "Bank App icon in Secret is blurry", logIncluded = true, sensitive = sensitive, zone = utc)
        assertEquals("[sensitive app] icon in [sensitive tab] is blurry", FeedbackReport.note(md2))
        assertTrue(md.lines()[2].startsWith("> Contains"))
        assertTrue("- Captured: 1970-01-01 00:00:00" in md)
        assertTrue("- Files: report.md, screenshot.png, logcat.txt" in md)
        assertEquals("it broke", FeedbackReport.note(md))
        assertFalse("Bank App" in md)
        assertFalse("com.example.bank" in md)
        assertFalse("Secret" in md)
        assertTrue("launch [sensitive app] ([sensitive app])" in md)
        assertTrue("Drawer: tab [sensitive tab]" in md)
        // whole words only: "Chatter" is not the sensitive "Chat"
        assertTrue("launch Chatter" in md)
        assertTrue("replaced by [sensitive app]" in md)
    }

    @Test
    fun omittedScreenshotAndNoLog() {
        val md = FeedbackReport.markdown(snapshot("omitted: a sensitive tab was visible"), "", logIncluded = false, sensitive = SensitiveNames.NONE, zone = utc)
        assertTrue("- Files: report.md\n" in md)
        assertTrue("- Screenshot: omitted: a sensitive tab was visible" in md)
        assertTrue("(no note)" in md)
        assertTrue("Not included" in md)
        assertFalse("[sensitive" in md)
    }

    @Test
    fun keyFacts() {
        val md = FeedbackReport.markdown(snapshot(), "x", true, SensitiveNames.NONE, utc)
        val facts = FeedbackReport.keyFacts(md)
        assertTrue(facts.any { it.startsWith("Captured:") })
        assertTrue(facts.any { it.startsWith("App: Tessera") })
        assertTrue(facts.any { it.startsWith("Surface: drawer") })
        assertTrue(facts.any { it.startsWith("Screenshot:") })
    }

    @Test
    fun retentionAndNames() {
        val names = (1..25).map { "20261124-1200%02d".format(it) } + ".tmp-x"
        val prune = FeedbackReport.toPrune(names)
        assertEquals(5, prune.size)
        assertEquals("20261124-120001", prune.last())
        assertFalse(".tmp-x" in prune)
        assertEquals("a", FeedbackReport.uniqueName("a", setOf("b")))
        assertEquals("a-3", FeedbackReport.uniqueName("a", setOf("a", "a-2")))
        assertEquals("19700101-000000", FeedbackReport.stamp(0, utc))
    }

    @Test
    fun recentLogIsBounded() {
        var t = 0L
        val log = RecentLog(3, clock = { t++ }, timeText = { "t$it" })
        log.maxLineLength = 5
        repeat(5) { log.add("line$it") }
        log.add("0123456789")
        assertEquals(listOf("t3 line3", "t4 line4", "t5 01234…"), log.snapshot())
    }

    @Test
    fun crashSectionSummaryAndFile() {
        val trace = """java.lang.IllegalArgumentException: Cannot round NaN value.
	at kotlin.math.MathKt.roundToInt(MathJVM.kt:1377)
	at app.tessera.launcher.features.folders.FolderPopupKt.FolderItem(FolderPopup.kt:422)
	at a.b.c(X.kt:1)
	at a.b.d(X.kt:2)
	at a.b.e(X.kt:3)
	at a.b.f(X.kt:4)
	at a.b.g(X.kt:5)
	at a.b.h(X.kt:6)
Caused by: java.lang.IllegalStateException: inner Bank App
	at z.y(Z.kt:9)
	... 12 more"""
        val crash = CrashText.build(0L, "0.1.35 (35, release)", "main", trace, zone = utc)
        assertEquals("1970-01-01 00:00:00.000", CrashText.header(crash)["Time"])
        assertEquals("0.1.35 (35, release)", CrashText.header(crash)["App"])
        val sum = CrashText.summary(crash)
        assertEquals("java.lang.IllegalArgumentException: Cannot round NaN value.", sum.first())
        assertEquals(6, sum.takeWhile { !it.startsWith("Caused by") }.count { it.startsWith("  at ") })
        assertTrue(sum.contains("Caused by: java.lang.IllegalStateException: inner Bank App"))
        assertTrue(sum.last().startsWith("  at z.y"))

        val md = FeedbackReport.markdown(snapshot().copy(crash = crash), "", logIncluded = false, sensitive = sensitive, zone = utc)
        assertTrue(md.contains("## Crash (previous run)"))
        assertTrue(md.contains("- Crashed: 1970-01-01 00:00:00.000"))
        assertTrue(md.contains("- Files: report.md, screenshot.png, crash.txt"))
        assertTrue(md.contains("Cannot round NaN value."))
        assertFalse(md.contains("Bank App")) // redacted in the summary too
        assertTrue(FeedbackReport.keyFacts(md).contains("Crashed: 1970-01-01 00:00:00.000"))
        assertFalse(FeedbackReport.markdown(snapshot(), "", false, sensitive, utc).contains("## Crash"))
    }

    @Test
    fun hiddenPackagesAreRedactedOnlyAsWholeNames() {
        val names = SensitiveNames(emptySet(), emptySet(), setOf("s.h", "com.bank.app"))
        // a short package must not eat part of a framework frame
        assertEquals("at android.os.Handler.handleCallback(Handler.java:1080)",
            names.redact("at android.os.Handler.handleCallback(Handler.java:1080)"))
        assertEquals("open [sensitive app] now", names.redact("open s.h now"))
        assertEquals("[sensitive app] started", names.redact("com.bank.app/.MainActivity started"))
        assertEquals("at [sensitive app](Main.kt:3)", names.redact("at com.bank.app.Main.run(Main.kt:3)"))
    }
}
