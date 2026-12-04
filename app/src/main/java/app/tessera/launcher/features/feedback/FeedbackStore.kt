package app.tessera.launcher.features.feedback

import app.tessera.launcher.R
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.graph
import app.tessera.logic.feedback.FeedbackReport
import app.tessera.logic.feedback.ReportPng
import app.tessera.logic.feedback.SensitiveNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

data class SavedReport(
    val name: String, val dir: File, val note: String, val hasScreenshot: Boolean, val hasLog: Boolean, val time: Long,
    val hasCrash: Boolean = false,
    /** Ids of the extra [ReportTarget]s it was sent to. */
    val sentTo: Set<String> = emptySet(),
)

/**
 * Saved reports in `getExternalFilesDir("feedback")/<stamp>/` (report.md, screenshot.png, logcat.txt),
 * so `adb pull /sdcard/Android/data/app.tessera.launcher/files/feedback` works over USB.
 * At most 20 are kept; writes go to a `.tmp-` folder that is renamed into place.
 */
object FeedbackStore {
    fun dir(context: Context): File = File(context.getExternalFilesDir(null), "feedback").apply { mkdirs() }

    fun cleanLeftovers(context: Context) {
        runCatching {
            dir(context).listFiles()?.filter { it.name.startsWith(".tmp-") }?.forEach { it.deleteRecursively() }
            File(context.cacheDir, "feedback").deleteRecursively()
            File(context.cacheDir, "feedback-share").deleteRecursively()
        }
    }

    /** Names of apps and tabs in sensitive tabs (always redacted from reports and logs). */
    suspend fun sensitiveNames(context: Context): SensitiveNames {
        val g = context.graph
        val tabs = g.db.tabs().getTabs().filter { it.sensitive }
        if (tabs.isEmpty()) return SensitiveNames.NONE
        val members = g.db.tabs().observeMembership().first().filter { m -> tabs.any { it.id == m.tabId } }
        val keys = members.map { AppKey(it.componentKey, it.userSerial) }
        val labels = keys.mapNotNull { g.apps.find(it)?.label }.toSet() +
            keys.mapNotNull { g.db.overrides().get(it.componentKey, it.userSerial)?.customLabel }.toSet()
        return SensitiveNames(tabs.map { it.name }.toSet(), labels, keys.map { it.packageName }.toSet())
    }

    /** Writes the report; returns its folder name. Throws on failure (the report screen shows it). */
    suspend fun save(context: Context, capture: PendingCapture, note: String, includeLog: Boolean): String = withContext(Dispatchers.IO) {
        val prepared = capture.prepared.await()
        val sensitive = sensitiveNames(context)
        val root = dir(context)
        val hasShot = prepared.screenshotPng != null && capture.snapshot.screenshotOmitted == null
        val snap = if (hasShot || capture.snapshot.screenshotOmitted != null) capture.snapshot
        else capture.snapshot.copy(screenshotOmitted = "not available (the window could not be copied)")
        val md = FeedbackReport.markdown(snap, note, includeLog, sensitive)
        val stamp = FeedbackReport.stamp(snap.capturedAt)
        val tmp = File(root, ".tmp-$stamp-${System.nanoTime()}").apply { mkdirs() }
        try {
            File(tmp, "report.md").writeText(md)
            if (hasShot) prepared.screenshotPng!!.copyTo(File(tmp, "screenshot.png"), overwrite = true)
            if (includeLog) File(tmp, "logcat.txt").writeText(sensitive.redact(prepared.logcat))
            snap.crash?.let { File(tmp, "crash.txt").writeText(sensitive.redact(it)) }
            val existing = root.list()?.toSet().orEmpty()
            val name = FeedbackReport.uniqueName(stamp, existing)
            check(tmp.renameTo(File(root, name))) { "could not move the report into place" }
            FeedbackReport.toPrune(root.list()?.toList().orEmpty()).forEach { File(root, it).deleteRecursively() }
            name
        } catch (t: Throwable) {
            tmp.deleteRecursively()
            throw t
        }
    }

    fun list(context: Context): List<SavedReport> =
        dir(context).listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && File(it, "report.md").exists() }
            ?.sortedByDescending { it.name }
            ?.map { d ->
                SavedReport(
                    d.name, d, FeedbackReport.note(File(d, "report.md").readText()),
                    // the folder name is the capture stamp
                    File(d, "screenshot.png").exists(), File(d, "logcat.txt").exists(), stampTime(d.name) ?: d.lastModified(),
                    hasCrash = File(d, "crash.txt").exists(),
                    sentTo = ReportTargets.sentTo(d),
                )
            }.orEmpty()

    private fun stampTime(name: String): Long? = runCatching {
        java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).parse(name.take(15))?.time
    }.getOrNull()

    fun delete(context: Context, name: String) = File(dir(context), File(name).name).deleteRecursively()

    fun deleteAll(context: Context) = list(context).forEach { it.dir.deleteRecursively() }

    fun get(context: Context, name: String): SavedReport? = list(context).firstOrNull { it.name == name }

    // ------------------------------------------------------------------ composite image

    /**
     * One PNG for "Share as image": the screenshot, then the note, key facts and the last ~40 log
     * lines as text; the full report.md, logcat.txt and screenshot.png are embedded losslessly
     * ([ReportPng]), so a byte-for-byte copy carries the whole report.
     */
    suspend fun composite(context: Context, r: SavedReport): File = withContext(Dispatchers.IO) {
        val md = File(r.dir, "report.md").readText()
        val logFile = File(r.dir, "logcat.txt")
        val log = if (logFile.exists()) logFile.readText() else null
        val crashFile = File(r.dir, "crash.txt")
        val crash = if (crashFile.exists()) crashFile.readText() else null
        val shotFile = File(r.dir, "screenshot.png")
        val shotBytes = if (shotFile.exists()) shotFile.readBytes() else null

        // the screenshot is drawn unscaled (1:1 pixels) so it can be cropped back out exactly
        // (tessera:screenshot-rect); the page is as wide as the screenshot plus margins
        val shot = shotBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inScaled = false; inPremultiplied = false }) }
        val pad = 48
        val width = maxOf(1080, (shot?.width ?: 0) + 2 * pad)
        val inner = width - 2 * pad
        fun layout(text: String, size: Float, color: Int, bold: Boolean = false, mono: Boolean = false): StaticLayout {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size; this.color = color
                typeface = when {
                    mono -> Typeface.MONOSPACE
                    bold -> Typeface.DEFAULT_BOLD
                    else -> Typeface.DEFAULT
                }
            }
            return StaticLayout.Builder.obtain(text, 0, text.length, p, inner).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.1f).build()
        }
        val fg = Color.rgb(0x1b, 0x1b, 0x21)
        val dim = Color.rgb(0x5a, 0x5d, 0x72)
        val blocks = buildList {
            add(layout("Tessera feedback · ${r.name}", 44f, fg, bold = true))
            add(layout("Note", 30f, dim, bold = true))
            add(layout(r.note.ifBlank { "(no note)" }, 38f, fg))
            if (crash != null) {
                add(layout("Crash (previous run; full stack embedded)", 30f, dim, bold = true))
                add(layout(app.tessera.logic.feedback.CrashText.summary(crash, frames = 4).take(16).joinToString("\n") { it.take(140) }, 21f, fg, mono = true))
            }
            add(layout("Facts", 30f, dim, bold = true))
            add(layout(FeedbackReport.keyFacts(md).joinToString("\n"), 28f, fg))
            if (log != null) {
                add(layout("Log (last 40 lines; full log embedded)", 30f, dim, bold = true))
                add(layout(log.trimEnd().lines().takeLast(40).joinToString("\n") { it.take(140) }, 19f, fg, mono = true))
            }
            add(layout("Embedded: report.md" + (if (crash != null) ", crash.txt" else "") + (if (log != null) ", logcat.txt" else "") + (if (shotBytes != null) ", screenshot.png" else "") +
                " — extract with tools/extract_report.py", 22f, dim))
        }
        val gap = 28
        val shotH = shot?.height ?: 0
        val height = pad + (if (shot != null) shotH + pad else 0) + blocks.sumOf { it.height + gap } + pad
        val bmp = createBitmap(width, height)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(0xf6, 0xf5, 0xfb))
        var y = pad.toFloat()
        var rect: ReportPng.Rect? = null
        if (shot != null) {
            val left = (width - shot.width) / 2
            c.drawRect(left - 3f, pad - 3f, left + shot.width + 3f, pad + shotH + 3f, Paint().apply { color = Color.rgb(0xc5, 0xc6, 0xd0) })
            rect = ReportPng.Rect(left, pad, shot.width, shotH)
            y += shotH + pad
        }
        for (b in blocks) {
            c.save(); c.translate(pad.toFloat(), y); b.draw(c); c.restore()
            y += b.height + gap
        }
        // the screenshot's pixels are copied raw, alpha included (the launcher window is mostly
        // transparent: the wallpaper isn't part of it), so cropping returns exactly screenshot.png.
        // Everything else on the page is opaque, where premultiplied == unpremultiplied.
        if (shot != null && rect != null) {
            bmp.isPremultiplied = false
            val px = IntArray(shot.width * shot.height)
            shot.getPixels(px, 0, shot.width, 0, 0, shot.width, shot.height)
            bmp.setPixels(px, 0, shot.width, rect.x, rect.y, shot.width, shot.height)
        }
        val pngBytes = java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val out = File(File(context.cacheDir, "feedback-share").apply { mkdirs() }, "tessera-feedback-${r.name}.png")
        out.writeBytes(ReportPng.embed(pngBytes, md, log, rect, crash = crash))
        out
    }

    private fun uri(context: Context, f: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.feedback", f)

    /** The saved report.md of [r] (already redacted). */
    fun reportMd(r: SavedReport): String = File(r.dir, "report.md").readText()

    /**
     * The composite PNGs of [reports] as one ACTION_SEND, or one ACTION_SEND_MULTIPLE for several, with
     * read access granted; not started yet (point it at an app with setPackage, or wrap it in a chooser).
     */
    suspend fun imageIntent(context: Context, reports: List<SavedReport>): Intent {
        require(reports.isNotEmpty())
        val uris = ArrayList(reports.map { uri(context, composite(context, it)) })
        val subject = if (reports.size == 1) "Tessera feedback ${reports[0].name}" else "Tessera feedback (${reports.size} reports)"
        return (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(subject, uris[0]).also { cd -> uris.drop(1).forEach { cd.addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Starts [intent] on the main thread. Started from an Activity it stays in that activity's task
     * (no NEW_TASK), so finishing it returns to exactly where the user was.
     */
    suspend fun start(context: Context, intent: Intent) = withContext(Dispatchers.Main) {
        if (context.findActivity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** "Share as image": the composite PNGs of [reports] through the share sheet. */
    suspend fun shareAsImage(context: Context, reports: List<SavedReport>) {
        if (reports.isEmpty()) return
        start(context, Intent.createChooser(imageIntent(context, reports), context.getString(R.string.feedback_share_chooser)))
    }

    /** Opens [url] (the prefilled GitHub issue form) in the browser. False when nothing can open it. */
    fun openInBrowser(context: Context, url: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        if (context.findActivity() == null) view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(view) }.isSuccess
    }

    private fun Context.findActivity(): android.app.Activity? {
        var c: Context? = this
        while (c is android.content.ContextWrapper) {
            if (c is android.app.Activity) return c
            c = c.baseContext
        }
        return null
    }

    /** Generic share of the report's files (ACTION_SEND_MULTIPLE); [names] picks which ones. */
    fun shareFiles(context: Context, r: SavedReport, names: List<String> = listOf("report.md", "screenshot.png", "logcat.txt", "crash.txt")) {
        val files = names.map { File(r.dir, it) }.filter { it.exists() }
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { uri(context, it) })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "Tessera feedback ${DateFormat.getDateTimeInstance().format(Date(r.time))}")
            clipData = ClipData.newRawUri("Tessera feedback", uris.first()).also { cd -> uris.drop(1).forEach { cd.addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, context.getString(R.string.feedback_share_chooser))
        if (context.findActivity() == null) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }
}
