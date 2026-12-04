package app.tessera.launcher.util

import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Cold-start timing for the icon pipeline (logcat tag "TesseraStartup", first 30 s of the process only).
 * Logs: first frame, each icon key requested / first shown / blank again, so startup can be measured
 * with `adb logcat -s TesseraStartup`.
 */
object StartupTrace {
    private const val TAG = "TesseraStartup"
    private const val WINDOW_MS = 30_000L
    private val requested = LinkedHashMap<String, Int>() // id -> request order
    private val shown = HashSet<String>()
    private var blanks = 0

    private fun t() = SystemClock.uptimeMillis() - Process.getStartUptimeMillis()
    private fun active() = t() < WINDOW_MS

    @Synchronized fun mark(what: String) { if (active()) Log.i(TAG, "$what t=${t()}") }

    /** An icon slot is composed for [id] (stable per slot, e.g. app key). [hasBitmap] = drawn this frame. */
    @Synchronized fun icon(id: String, hasBitmap: Boolean) {
        if (!active()) return
        val newReq = id !in requested
        val idx = requested.getOrPut(id) { requested.size }
        if (hasBitmap) {
            if (shown.add(id)) Log.i(TAG, "iconShown t=${t()} idx=$idx shown=${shown.size}/${requested.size}")
        } else if (id in shown) {
            shown.remove(id); blanks++
            Log.i(TAG, "iconBlankAgain t=${t()} idx=$idx blanks=$blanks shown=${shown.size}/${requested.size}")
        } else if (newReq) Log.i(TAG, "iconBlank t=${t()} idx=$idx shown=${shown.size}/${requested.size}")
    }
}
