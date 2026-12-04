package app.tessera.launcher.features.feedback

import android.app.Application
import android.content.pm.ApplicationInfo
import android.util.Log
import app.tessera.logic.feedback.CrashText
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Crash capture for feedback reports: an uncaught-exception handler writes crash.txt (stack, app
 * version, time, thread) to `files/crash/last-crash.txt` (temp file + fsync + rename, so a half
 * written file never appears), then chains to the previous handler (the system still shows/kills).
 * On the next start the file is taken into memory and deleted (one-time); the launcher then shows
 * "Tessera crashed last time" with Report, which opens the report screen with crash.txt attached.
 */
object CrashCapture {
    private const val FILE = "last-crash.txt"

    /** crash.txt of the previous run, until reported or dismissed. */
    @Volatile var lastCrash: String? = null
        private set

    /** Set once the snackbar was shown, so a new launcher activity doesn't show it again. */
    @Volatile var announced = false

    private fun dir(app: Application) = File(app.filesDir, "crash")

    fun install(app: Application) {
        // previous run's crash: take it once
        runCatching {
            val f = File(dir(app), FILE)
            if (f.exists()) {
                lastCrash = f.readText().takeIf { it.isNotBlank() }
                f.delete()
            }
            dir(app).listFiles()?.filter { it.name.startsWith(".tmp") }?.forEach { it.delete() }
        }.onFailure { Log.w(Feedback.TAG, "reading the last crash failed", it) }

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(app, thread, error) }
            if (previous != null) previous.uncaughtException(thread, error)
            else { android.os.Process.killProcess(android.os.Process.myPid()); kotlin.system.exitProcess(10) }
        }
    }

    private fun write(app: Application, thread: Thread, error: Throwable) {
        val stack = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val info = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        val debuggable = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val version = "${info?.versionName ?: "?"} (versionCode ${info?.longVersionCode ?: "?"}, ${if (debuggable) "debug" else "release"})"
        val text = CrashText.build(System.currentTimeMillis(), version, "${thread.name} (id ${thread.id})", stack)
        val d = dir(app).apply { mkdirs() }
        val tmp = File(d, ".tmp-${System.nanoTime()}")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(File(d, FILE))) tmp.delete()
    }

    /** The crash was reported or dismissed. */
    fun consume() {
        lastCrash = null
    }
}
