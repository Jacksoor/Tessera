package app.tessera.launcher.features.feedback

import android.content.Context
import android.util.Log
import java.io.File

/**
 * An extra place saved feedback reports can be sent to, besides "Report on GitHub" and the generic
 * share actions. Public builds have none; a local overlay (see CONTRIBUTING.md) can add some.
 *
 * The feedback screens show each available target as "Send to <label>" on every saved report, in the
 * selection bar and as "Save & send to <label>" on the report screen, and mark reports it accepted with
 * "Sent to <label> ✓".
 */
interface ReportTarget {
    /** Stable id (letters, digits, `-`, `_`); names the sent marker in the report folder. */
    val id: String

    /** Short name shown in the buttons ("Send to <label>") and the sent marker. */
    val label: String

    /** Whether the target can take reports right now (for example: the receiving app is installed). */
    fun isAvailable(context: Context): Boolean

    /**
     * Sends [reports] (one or more). Called on the main thread from a coroutine; [context] is the
     * calling Activity, so a started activity returns there when it finishes. Returns true when the
     * reports were handed to the target itself (they are then marked sent), false when the user only
     * got a generic chooser or nothing happened. Throws to show "Couldn't send: <message>".
     */
    suspend fun send(context: Context, reports: List<SavedReport>): Boolean
}

/** Supplies extra [ReportTarget]s. A local overlay implements it with a public no-argument constructor. */
interface ReportTargetProvider {
    fun targets(): List<ReportTarget>
}

/**
 * The extra report targets: those of the optional local overlay class [OVERLAY_CLASS], loaded by
 * name (absent in public builds, so the list is empty there).
 */
object ReportTargets {
    /** Kept by R8 (proguard-rules.pro). */
    const val OVERLAY_CLASS = "app.tessera.launcher.local.LocalOverlay"

    private const val MARK_PREFIX = ".sent-"

    val all: List<ReportTarget> by lazy {
        runCatching {
            val provider = Class.forName(OVERLAY_CLASS).getDeclaredConstructor().newInstance() as ReportTargetProvider
            provider.targets().filter { it.id.matches(Regex("[A-Za-z0-9_-]+")) }.distinctBy { it.id }
        }.onFailure { if (it !is ClassNotFoundException) Log.w("Tessera", "local overlay failed to load", it) }
            .getOrDefault(emptyList())
    }

    fun available(context: Context): List<ReportTarget> =
        all.filter { runCatching { it.isAvailable(context) }.getOrDefault(false) }

    /** Ids of the targets [reportDir] was sent to (marker files). */
    fun sentTo(reportDir: File): Set<String> =
        reportDir.list()?.filter { it.startsWith(MARK_PREFIX) }?.map { it.removePrefix(MARK_PREFIX) }?.toSet().orEmpty()

    fun markSent(reports: List<SavedReport>, target: ReportTarget) {
        reports.forEach { runCatching { File(it.dir, MARK_PREFIX + target.id).createNewFile() } }
    }

    /** Sends [reports] to [target] and marks them sent when it accepted them. */
    suspend fun send(context: Context, target: ReportTarget, reports: List<SavedReport>) {
        if (reports.isEmpty()) return
        if (target.send(context, reports)) markSent(reports, target)
    }
}
