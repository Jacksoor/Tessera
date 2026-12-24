package app.tessera.launcher.features.feedback

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.PixelCopy
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.logic.feedback.FeedbackSnapshot
import app.tessera.logic.feedback.RecentLog
import app.tessera.logic.feedback.ShakeDetector
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/** A capture handed from the shake to the report screen, in memory. */
class PendingCapture(
    val id: Long,
    val snapshot: FeedbackSnapshot,
    /** Screenshot bitmap for the preview (null when omitted). */
    val screenshot: Bitmap?,
    /** PNG file + logcat text, prepared in the background; only Save waits for it. */
    val prepared: Deferred<Prepared>,
) {
    class Prepared(val screenshotPng: File?, val logcat: String)
}

/**
 * Shake-to-report: accelerometer only while a Tessera activity is
 * resumed and the setting is on; on a shake: haptic tick, state snapshot + PixelCopy of the window on
 * the main thread, report screen at once; PNG encode and logcat in the background.
 */
object Feedback {
    const val TAG = "TesseraFeedback"
    // How a report started; written to report.md in English, translated on the report screen
    const val TRIGGER_SHAKE = "shake"
    const val TRIGGER_SETTINGS = "Settings › Report an issue"
    const val TRIGGER_CRASH = "crash on the previous run"
    private const val DEBUG_ACTION = "app.tessera.launcher.debug.SHAKE"
    val SHAKE_KEY = SettingsRepository.Keys.custom("shake_reports")

    /** Recent user actions (navigation, drags, drops, menus, unlocks…), oldest first. */
    val recent = RecentLog(120)

    fun action(text: String) {
        recent.add(text)
    }

    /** Messages for the snackbar shown over the launcher / settings. */
    val snackbar = MutableSharedFlow<String>(extraBufferCapacity = 4)

    @Volatile var pending: PendingCapture? = null
    /** Report whose GitHub preview opens when the Feedback reports page next shows ("Save & report on GitHub"). */
    @Volatile var pendingGitHub: String? = null
    /** Report name and [ReportTarget.id] the Feedback reports page sends next ("Save & send to <target>"). */
    @Volatile var pendingTarget: Pair<String, String>? = null
    @Volatile var busy = false

    private lateinit var app: Application
    private var resumed: Activity? = null
    private var shakeEnabled = true
    private var sensor: ShakeSensor? = null

    fun install(application: Application) {
        app = application
        sensor = ShakeSensor(application) { onShake(TRIGGER_SHAKE) }
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { resumed = activity; updateSensor() }
            override fun onActivityPaused(activity: Activity) { if (resumed === activity) resumed = null; updateSensor() }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        application.graph.appScope.launch {
            application.graph.settings.raw.map { it[SHAKE_KEY] != "false" }.distinctUntilChanged().collect {
                shakeEnabled = it
                Handler(Looper.getMainLooper()).post { updateSensor() }
            }
        }
        application.graph.appScope.launch { application.graph.settings.settings.collect { FeedbackTrace.settings = it } }
        FeedbackStore.cleanLeftovers(application)
        // Debug builds only: `adb shell am broadcast -a app.tessera.launcher.debug.SHAKE` fires the trigger.
        if (application.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            ContextCompat.registerReceiver(application, object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = onShake("debug broadcast")
            }, IntentFilter(DEBUG_ACTION), ContextCompat.RECEIVER_EXPORTED)
        }
    }

    val shakeOn: Boolean get() = shakeEnabled

    private fun updateSensor() {
        val a = resumed
        sensor?.setActive(shakeEnabled && a != null && a !is FeedbackActivity)
    }

    /** Settings › Report an issue… */
    fun startFromSettings(activity: Activity) = capture(activity, TRIGGER_SETTINGS)

    /** "Tessera crashed last time" › Report: the report screen with crash.txt attached. */
    fun reportCrash(activity: Activity) {
        val crash = CrashCapture.lastCrash ?: return
        CrashCapture.consume()
        capture(activity, TRIGGER_CRASH, crash)
    }

    private fun onShake(trigger: String) {
        val a = resumed ?: return
        if (a is FeedbackActivity) return
        capture(a, trigger)
    }

    private fun capture(activity: Activity, trigger: String, crash: String? = null) {
        if (busy) return
        busy = true
        val t0 = SystemClock.uptimeMillis()
        val root = activity.window.decorView
        root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        val sensitiveVisible = LauncherHooks.unlockedTabs.value.isNotEmpty() && activity !is app.tessera.launcher.settings.SettingsActivity
        val snapshot = FeedbackSnapshot(
            capturedAt = System.currentTimeMillis(),
            trigger = trigger,
            environment = environment(trigger),
            surface = FeedbackTrace.surface(activity),
            settings = FeedbackTrace.settings(),
            recentActions = recent.snapshot(),
            screenshotOmitted = if (sensitiveVisible) "omitted: a sensitive drawer tab was unlocked (visible) when the report started" else null,
            crash = crash,
        )
        val id = SystemClock.elapsedRealtime()
        fun open(bitmap: Bitmap?) {
            val prepared = CompletableDeferred<PendingCapture.Prepared>()
            pending = PendingCapture(id, snapshot, bitmap, prepared)
            activity.startActivity(Intent(activity, FeedbackActivity::class.java).putExtra(FeedbackActivity.EXTRA_ID, id))
            Log.i(TAG, "report screen started +${SystemClock.uptimeMillis() - t0} ms")
            app.graph.appScope.launch(Dispatchers.IO) {
                prepared.complete(runCatching { prepare(bitmap) }.getOrElse { PendingCapture.Prepared(null, "prepare failed: $it\n") })
                Log.i(TAG, "background files done +${SystemClock.uptimeMillis() - t0} ms")
            }
        }
        if (sensitiveVisible || root.width == 0 || root.height == 0) {
            open(null)
            return
        }
        val bitmap = createBitmap(root.width, root.height)
        PixelCopy.request(activity.window, bitmap, { result ->
            Log.i(TAG, "PixelCopy ${if (result == PixelCopy.SUCCESS) "ok" else "failed $result"} +${SystemClock.uptimeMillis() - t0} ms")
            if (result != PixelCopy.SUCCESS) open(null)
            else WindowShots.addOverlays(activity, bitmap) { n ->
                if (n > 0) Log.i(TAG, "composited $n dialog/popup window(s) +${SystemClock.uptimeMillis() - t0} ms")
                open(bitmap)
            }
        }, Handler(Looper.getMainLooper()))
    }

    /** Background: PNG encode + logcat of our own process. */
    private fun prepare(bitmap: Bitmap?): PendingCapture.Prepared {
        val dir = File(app.cacheDir, "feedback/pending").apply { deleteRecursively(); mkdirs() }
        val png = bitmap?.let { b ->
            runCatching { File(dir, "screenshot.png").also { f -> f.outputStream().buffered().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
                .onFailure { Log.w(TAG, "PNG encode failed", it) }.getOrNull()
        }
        val log = runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "threadtime", "--pid=${Process.myPid()}", "-t", "4000").redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor()
            text
        }.getOrElse { "logcat failed: $it\n" }
        return PendingCapture.Prepared(png, log)
    }

    /** Report screen closed (saved or discarded). */
    fun finished() {
        pending = null
        busy = false
        File(app.cacheDir, "feedback/pending").deleteRecursively()
    }

    private fun environment(trigger: String): List<String> {
        val res = app.resources
        val config = res.configuration
        val info = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        val debuggable = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val dark = config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return listOf(
            "App: Tessera ${info?.versionName ?: "?"} (versionCode ${info?.longVersionCode ?: "?"}${if (debuggable) ", debug" else ", release"}), ${app.packageName}",
            "Platform: Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), build ${Build.DISPLAY}",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
            "Screen: ${config.screenWidthDp}x${config.screenHeightDp} dp, density ${res.displayMetrics.density}, font scale ${config.fontScale}",
            "Locale: ${config.locales[0]}, dark mode: $dark",
            "Shake to report: $shakeEnabled",
        )
    }
}

/** Accelerometer → [ShakeDetector]; registered only while [setActive] is on (a Tessera activity resumed). */
private class ShakeSensor(context: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val detector = ShakeDetector()
    private var active = false

    fun setActive(on: Boolean) {
        if (on == active) return
        val m = manager ?: return
        val s = sensor ?: return
        active = on
        if (on) {
            detector.reset()
            m.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME, Handler(Looper.getMainLooper()))
        } else {
            m.unregisterListener(this)
        }
        Log.i(Feedback.TAG, "shake sensor ${if (on) "on" else "off"}")
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val v = event.values
        if (detector.onSample(event.timestamp / 1_000_000, v[0], v[1], v[2])) onShake()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
