package app.tessera.logic.feedback

import java.net.URLEncoder

/** One field of the bug report form (`.github/ISSUE_TEMPLATE/bug_report.yml`), addressed by its `id`. */
data class IssueField(val id: String, val label: String, val value: String)

/**
 * What "Report on GitHub" puts into the issue form. The preview screen shows exactly these values,
 * and [GitHubIssue.url] encodes exactly these values, so what the user sees is what becomes public.
 */
data class IssueDraft(
    val title: String,
    val fields: List<IssueField>,
    /** True when [GitHubIssue.fit] had to leave something out to keep the link short enough. */
    val shortened: Boolean = false,
) {
    fun value(id: String): String? = fields.firstOrNull { it.id == id }?.value
}

/**
 * Turns a saved report.md into a prefilled GitHub issue link:
 * `https://github.com/<repo>/issues/new?template=bug_report.yml&title=…&<field id>=…`.
 * GitHub fills issue-form fields from query parameters named after the field ids.
 *
 * Only the note, the app/Android/device versions and a short technical summary go into the link.
 * The screenshot and the log never do (a link can't carry files). Settings and recent actions are
 * left out unless [draft]'s `includeActivity` is on, because they can contain names of apps.
 * report.md is already redacted when it is saved (sensitive tabs), so nothing here redacts again.
 */
object GitHubIssue {
    const val TEMPLATE = "bug_report.yml"

    /** Browsers and GitHub cope with much longer links, but some share paths cut them; stay well below 8 KB. */
    const val MAX_URL_LENGTH = 6000

    const val WHAT_HAPPENED = "what-happened"
    const val VERSION = "version"
    const val ANDROID = "android"
    const val DEVICE = "device"
    const val DETAILS = "details"

    private const val NO_NOTE = "(no note)"

    fun draft(reportMd: String, title: String? = null, includeActivity: Boolean = false): IssueDraft =
        build(Report.parse(reportMd), title, includeActivity, recentLimit = Int.MAX_VALUE)

    /** A short title from the note's first line, or the crash, or a generic one. */
    fun defaultTitle(reportMd: String): String = defaultTitle(Report.parse(reportMd))

    /** The issue link for [draft] as it is (see [fit] to keep it under [MAX_URL_LENGTH]). */
    fun url(repo: String, draft: IssueDraft): String = buildString {
        append("https://github.com/").append(repo.trim().trim('/')).append("/issues/new")
        append("?template=").append(encode(TEMPLATE))
        append("&title=").append(encode(draft.title))
        for (f in draft.fields) if (f.value.isNotEmpty()) append('&').append(f.id).append('=').append(encode(f.value))
    }

    /**
     * The draft for [reportMd] whose [url] is at most [maxLength] characters. Shortens in this order:
     * the oldest recent actions, then the settings, then the end of the details, then the end of the
     * note. The result is marked [IssueDraft.shortened] when anything was cut.
     */
    fun fit(
        repo: String,
        reportMd: String,
        title: String? = null,
        includeActivity: Boolean = false,
        maxLength: Int = MAX_URL_LENGTH,
    ): IssueDraft {
        val report = Report.parse(reportMd)
        fun len(d: IssueDraft) = url(repo, d).length
        val full = build(report, title, includeActivity, Int.MAX_VALUE)
        if (len(full) <= maxLength) return full

        if (includeActivity) {
            // keep as many of the newest recent actions as fit, settings included
            val n = largest(report.recentActions.size) { len(build(report, title, true, it)) <= maxLength }
            if (n != null) return build(report, title, true, n).copy(shortened = true)
        }
        val bare = build(report, title, false, 0)
        if (len(bare) <= maxLength) return bare.copy(shortened = true)

        // still too long: cut the details, then the note, from their ends
        var d = bare
        for (id in listOf(DETAILS, WHAT_HAPPENED)) {
            val text = d.value(id) ?: continue
            val keep = largest(text.length) { len(d.with(id, cut(text, it))) <= maxLength }
            d = d.with(id, cut(text, keep ?: 0))
            if (len(d) <= maxLength) break
        }
        val t = d.title
        if (len(d) > maxLength) d = d.copy(title = t.take(maxOf(10, t.length - (len(d) - maxLength))))
        return d.copy(shortened = true)
    }

    // ------------------------------------------------------------------ internals

    private fun build(r: Report, title: String?, includeActivity: Boolean, recentLimit: Int): IssueDraft {
        val details = buildString {
            appendLine("- Trigger: ${r.trigger ?: "?"}")
            r.screenSize?.let { appendLine("- $it") }
            r.screen.forEach { appendLine("- $it") }
            if (r.crash.isNotEmpty()) {
                appendLine()
                appendLine("**Crash on the previous run**")
                appendLine()
                appendLine("```")
                r.crash.forEach { appendLine(it) }
                appendLine("```")
            }
            if (includeActivity) {
                if (r.settings.isNotEmpty()) {
                    appendLine()
                    appendLine("<details><summary>Settings</summary>")
                    appendLine()
                    r.settings.forEach { appendLine("- $it") }
                    appendLine()
                    appendLine("</details>")
                }
                val recent = r.recentActions.takeLast(recentLimit.coerceAtLeast(0))
                if (recent.isNotEmpty()) {
                    appendLine()
                    val more = r.recentActions.size - recent.size
                    appendLine("<details><summary>Recent actions (${recent.size}${if (more > 0) " newest; $more older left out" else ""}, oldest first)</summary>")
                    appendLine()
                    recent.forEach { appendLine("- $it") }
                    appendLine()
                    appendLine("</details>")
                }
            }
        }.trimEnd()
        return IssueDraft(
            title = title?.trim()?.ifEmpty { null } ?: defaultTitle(r),
            fields = listOf(
                IssueField(WHAT_HAPPENED, "What happened?", r.note),
                IssueField(VERSION, "Tessera version", r.version.orEmpty()),
                IssueField(ANDROID, "Android version", r.android.orEmpty()),
                IssueField(DEVICE, "Device", r.device.orEmpty()),
                IssueField(DETAILS, "Technical details", details),
            ),
        )
    }

    private fun defaultTitle(r: Report): String {
        val first = r.note.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        if (first != null) return shorten(first, 72)
        val exception = r.crash.firstOrNull()?.substringBefore(':')?.substringAfterLast('.')
        if (exception != null) return "Crash: $exception"
        return "Bug report"
    }

    private fun shorten(s: String, max: Int): String {
        if (s.length <= max) return s
        val cut = s.take(max - 1)
        val space = cut.lastIndexOf(' ')
        return (if (space >= max / 2) cut.take(space) else cut).trimEnd() + "…"
    }

    private fun cut(text: String, keep: Int): String =
        if (keep >= text.length) text else text.take(keep).trimEnd() + "\n\n… (shortened)"

    private fun IssueDraft.with(id: String, value: String) =
        copy(fields = fields.map { if (it.id == id) it.copy(value = value) else it })

    /** Largest n in 0..max with ok(n), assuming ok is monotone (true up to some n); null if even 0 fails. */
    private fun largest(max: Int, ok: (Int) -> Boolean): Int? {
        if (!ok(0)) return null
        var lo = 0
        var hi = max
        while (lo < hi) {
            val mid = lo + (hi - lo + 1) / 2
            if (ok(mid)) lo = mid else hi = mid - 1
        }
        return lo
    }

    private fun encode(s: String): String = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")

    /** The parts of report.md ([FeedbackReport.markdown]) an issue needs. */
    private class Report(
        val note: String,
        val trigger: String?,
        val version: String?,
        val android: String?,
        val device: String?,
        val screenSize: String?,
        val screen: List<String>,
        val crash: List<String>,
        val settings: List<String>,
        val recentActions: List<String>,
    ) {
        companion object {
            fun parse(md: String): Report {
                val sections = LinkedHashMap<String, MutableList<String>>()
                var current = ""
                for (line in md.lines()) {
                    if (line.startsWith("## ")) {
                        current = line.removePrefix("## ").trim()
                        sections[current] = ArrayList()
                    } else sections.getOrPut(current) { ArrayList() } += line
                }
                fun section(prefix: String) = sections.entries.firstOrNull { it.key.startsWith(prefix) }?.value.orEmpty()
                fun items(prefix: String) = section(prefix).filter { it.startsWith("- ") }.map { it.removePrefix("- ") }
                fun field(list: List<String>, key: String) = list.firstOrNull { it.startsWith("$key: ") }?.removePrefix("$key: ")

                val header = items("") // lines before the first "## "
                val env = items("Environment")
                val note = section("Message").joinToString("\n").trim().let { if (it == NO_NOTE) "" else it }
                val crashBlock = section("Crash").dropWhile { it.trim() != "```" }.drop(1).takeWhile { it.trim() != "```" }
                return Report(
                    note = note,
                    trigger = field(header, "Trigger"),
                    version = field(env, "App")?.let { Regex("""^Tessera (.*?)(, [\w.]+)?$""").find(it)?.groupValues?.get(1) ?: it },
                    android = field(env, "Platform")?.substringBefore(", build "),
                    device = field(env, "Device"),
                    screenSize = env.firstOrNull { it.startsWith("Screen: ") },
                    screen = items("Screen").filter { !it.startsWith("Screenshot: ") },
                    crash = crashBlock,
                    settings = items("Settings"),
                    recentActions = items("Recent actions"),
                )
            }
        }
    }
}
