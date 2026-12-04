package app.tessera.logic.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.time.ZoneId

class GitHubIssueTest {
    private val utc = ZoneId.of("UTC")
    private val repo = "example/Tessera"

    private fun report(
        note: String = "Folder jumps when I drop an app\nSecond line",
        actions: Int = 3,
        crash: String? = null,
        sensitive: SensitiveNames = SensitiveNames.NONE,
    ) = FeedbackReport.markdown(
        FeedbackSnapshot(
            capturedAt = 0L,
            trigger = "shake",
            environment = listOf(
                "App: Tessera 1.0.0 (versionCode 100, release), app.tessera.launcher",
                "Platform: Android 16 (SDK 36), build BP2A.250605",
                "Device: Google Pixel 9 (tokay)",
                "Screen: 411x914 dp, density 2.625, font scale 1.0",
                "Locale: de_DE, dark mode: true",
                "Shake to report: true",
            ),
            surface = listOf("Surface: home", "Page: 2 of 3"),
            settings = listOf("Grid: 5x6", "Themed icons: true"),
            recentActions = (1..actions).map { "10:00:%02d.000 opened Bank App number $it".format(it % 60) },
            screenshotOmitted = null,
            crash = crash,
        ),
        note, logIncluded = true, sensitive = sensitive, zone = utc,
    )

    /** Query parameters of [url], decoded. */
    private fun params(url: String): Map<String, String> = url.substringAfter('?').split('&').associate {
        val (k, v) = it.split('=', limit = 2)
        k to URLDecoder.decode(v, Charsets.UTF_8)
    }

    @Test
    fun draftHasTheFormFields() {
        val d = GitHubIssue.draft(report())
        assertEquals("Folder jumps when I drop an app", d.title)
        assertEquals("Folder jumps when I drop an app\nSecond line", d.value(GitHubIssue.WHAT_HAPPENED))
        assertEquals("1.0.0 (versionCode 100, release)", d.value(GitHubIssue.VERSION))
        assertEquals("Android 16 (SDK 36)", d.value(GitHubIssue.ANDROID))
        assertEquals("Google Pixel 9 (tokay)", d.value(GitHubIssue.DEVICE))
        val details = d.value(GitHubIssue.DETAILS)!!
        assertTrue("- Surface: home" in details)
        assertTrue("- Screen: 411x914 dp" in details)
        // private by default: no settings, no recent actions, no locale, no build id
        assertFalse("Grid: 5x6" in details)
        assertFalse("Bank App" in details)
        assertFalse("de_DE" in details)
        assertFalse(d.fields.any { "BP2A" in it.value })
        assertFalse(d.shortened)
    }

    @Test
    fun activityOnlyWhenAsked() {
        val details = GitHubIssue.draft(report(), includeActivity = true).value(GitHubIssue.DETAILS)!!
        assertTrue("- Grid: 5x6" in details)
        assertTrue("<summary>Recent actions (3, oldest first)</summary>" in details)
        assertTrue("opened Bank App number 3" in details)
    }

    @Test
    fun urlCarriesExactlyTheDraft() {
        val d = GitHubIssue.draft(report(), title = "  My title & more?  ")
        val url = GitHubIssue.url(repo, d)
        assertTrue(url.startsWith("https://github.com/example/Tessera/issues/new?template=bug_report.yml&title="))
        assertFalse('+' in url) // spaces are %20, so a literal '+' can't be misread
        assertFalse(' ' in url)
        val p = params(url)
        assertEquals("My title & more?", p["title"])
        for (f in d.fields) assertEquals(f.id, f.value, p[f.id])
    }

    @Test
    fun emptyNoteGivesGenericTitleAndEmptyField() {
        val d = GitHubIssue.draft(report(note = ""))
        assertEquals("Bug report", d.title)
        assertEquals("", d.value(GitHubIssue.WHAT_HAPPENED))
        assertFalse("what-happened=" in GitHubIssue.url(repo, d))
    }

    @Test
    fun longFirstLineIsShortenedAtAWord() {
        val d = GitHubIssue.draft(report(note = "word ".repeat(40)))
        assertTrue(d.title.length <= 72)
        assertTrue(d.title.endsWith("word…"))
    }

    @Test
    fun crashSummaryAndTitle() {
        val crash = CrashText.build(0L, "1.0.0", "main", "java.lang.IllegalStateException: boom\n\tat a.B.c(B.kt:1)", utc)
        val d = GitHubIssue.draft(report(note = "", crash = crash))
        assertEquals("Crash: IllegalStateException", d.title)
        val details = d.value(GitHubIssue.DETAILS)!!
        assertTrue("java.lang.IllegalStateException: boom" in details)
        assertTrue("at a.B.c(B.kt:1)" in details)
    }

    @Test
    fun redactedReportStaysRedacted() {
        val s = SensitiveNames(setOf("Secret"), setOf("Bank App"), setOf("com.example.bank"))
        val d = GitHubIssue.draft(report(note = "Bank App in Secret", sensitive = s), includeActivity = true)
        val all = d.title + d.fields.joinToString { it.value }
        assertFalse("Bank App" in all)
        assertFalse("Secret" in all)
        assertTrue("[sensitive app] in [sensitive tab]" in all)
    }

    @Test
    fun fitKeepsShortReportsWhole() {
        val md = report()
        assertEquals(GitHubIssue.draft(md, includeActivity = true), GitHubIssue.fit(repo, md, includeActivity = true))
    }

    @Test
    fun fitDropsOldestActionsFirst() {
        val md = report(actions = 120)
        val full = GitHubIssue.url(repo, GitHubIssue.draft(md, includeActivity = true))
        assertTrue(full.length > GitHubIssue.MAX_URL_LENGTH)
        val d = GitHubIssue.fit(repo, md, includeActivity = true)
        assertTrue(d.shortened)
        assertTrue(GitHubIssue.url(repo, d).length <= GitHubIssue.MAX_URL_LENGTH)
        val details = d.value(GitHubIssue.DETAILS)!!
        assertTrue("opened Bank App number 120" in details) // newest kept
        assertFalse("opened Bank App number 1\n" in details) // oldest dropped
        assertTrue("older left out" in details)
        assertTrue("- Grid: 5x6" in details)
        assertEquals("Folder jumps when I drop an app\nSecond line", d.value(GitHubIssue.WHAT_HAPPENED))
    }

    @Test
    fun fitCutsAVeryLongNote() {
        val md = report(note = "ä".repeat(10_000))
        val d = GitHubIssue.fit(repo, md)
        assertTrue(d.shortened)
        assertTrue(GitHubIssue.url(repo, d).length <= GitHubIssue.MAX_URL_LENGTH)
        assertTrue(d.value(GitHubIssue.WHAT_HAPPENED)!!.endsWith("… (shortened)"))
        assertEquals("1.0.0 (versionCode 100, release)", d.value(GitHubIssue.VERSION))
    }
}
