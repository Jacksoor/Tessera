package app.tessera.launcher.widgets

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.SizeF
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * Wraps [AppWidgetHost]. Host views intercept long-press so the launcher can show the widget menu
 * (AppWidgetHostView children would otherwise consume all touches).
 */
class WidgetHostManager(private val context: Context) {
    val manager: AppWidgetManager = AppWidgetManager.getInstance(context)

    val host = object : AppWidgetHost(context, HOST_ID) {
        override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo?): AppWidgetHostView =
            TesseraWidgetHostView(context)
    }

    private var listening = 0

    fun startListening() {
        if (listening++ == 0) runCatching { host.startListening() }
    }

    fun stopListening() {
        if (--listening == 0) runCatching { host.stopListening() }
    }

    fun allocateId(): Int = host.allocateAppWidgetId()
    fun deleteId(id: Int) = runCatching { host.deleteAppWidgetId(id) }
    fun info(id: Int): AppWidgetProviderInfo? = manager.getAppWidgetInfo(id)

    fun createView(context: Context, id: Int): TesseraWidgetHostView? {
        val info = info(id) ?: return null
        return host.createView(context, id, info) as TesseraWidgetHostView
    }

    /** Report the actual size in dp; providers' min/max are deliberately ignored. */
    fun updateSize(view: AppWidgetHostView, widthDp: Float, heightDp: Float) {
        if (Build.VERSION.SDK_INT < 31) {
            // no size list before Android 12: min = max = the actual size
            val w = widthDp.toInt(); val h = heightDp.toInt()
            @Suppress("DEPRECATION")
            runCatching { view.updateAppWidgetSize(Bundle(), w, h, w, h) }
            return
        }
        val size = SizeF(widthDp, heightDp)
        val opts = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, widthDp.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, heightDp.toInt())
            putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(size))
        }
        runCatching { view.updateAppWidgetSize(opts, listOf(size)) }
    }

    companion object {
        const val HOST_ID = 0x7E55
    }
}

/** Long-press stream of a widget, handed to the launcher's drag system. Coordinates are raw (screen). */
interface WidgetGestureListener {
    fun onLongPress(rawX: Float, rawY: Float)
    fun onLongPressMove(rawX: Float, rawY: Float)
    fun onLongPressUp()
}

/**
 * Detects long-press over the widget's own children: once it fires, the children get CANCEL and
 * every further event of that stream goes to [listener] (so the widget can be dragged like an app).
 */
class TesseraWidgetHostView(context: Context) : AppWidgetHostView(context) {
    var listener: WidgetGestureListener? = null
    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var longPressed = false
    private val longPressRunnable = Runnable {
        longPressed = true
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        // Cancel the children's ongoing gesture (e.g. a button press inside the widget).
        val now = android.os.SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0)
        super.dispatchTouchEvent(cancel); cancel.recycle()
        listener?.onLongPress(lastRawX, lastRawY)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastRawX = ev.rawX; lastRawY = ev.rawY
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                longPressed = false
                downX = ev.x; downY = ev.y
                handler.removeCallbacks(longPressRunnable)
                handler.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (!longPressed && (abs(ev.x - downX) > slop || abs(ev.y - downY) > slop)) {
                handler.removeCallbacks(longPressRunnable)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (!longPressed) handler.removeCallbacks(longPressRunnable)
        }
        if (longPressed) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> listener?.onLongPressMove(ev.rawX, ev.rawY)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { longPressed = false; listener?.onLongPressUp() }
            }
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            handler.removeCallbacks(longPressRunnable)
        }
        super.dispatchTouchEvent(ev)
        return true // keep receiving the stream so a long-press can still fire over non-clickable areas
    }
}
