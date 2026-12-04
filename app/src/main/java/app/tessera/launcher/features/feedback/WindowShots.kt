package app.tessera.launcher.features.feedback

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.core.graphics.createBitmap
import java.util.concurrent.Executor

/**
 * Dialogs, menus and popups are separate windows, so a PixelCopy of the activity window misses them.
 * [addOverlays] finds every other window of this activity (public [WindowInspector], no reflection),
 * copies each one ([PixelCopy.Request] of the window on API 34+, a software draw before) and paints
 * it onto the activity screenshot at its screen position, with its dim behind it when it has one.
 */
object WindowShots {
    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { main.post(it) }

    /** Paints the activity's other windows onto [base] (the activity window copy); calls [done] with their count. */
    fun addOverlays(activity: Activity, base: Bitmap, done: (Int) -> Unit) {
        val root = activity.window.decorView
        val windows = runCatching {
            WindowInspector.getGlobalWindowViews().filter { v ->
                v !== root && v.isAttachedToWindow && v.visibility == View.VISIBLE && v.width > 0 && v.height > 0 &&
                    v.context.activity() === activity
            }
        }.getOrElse { Log.w(Feedback.TAG, "window list failed", it); emptyList() }
        if (windows.isEmpty()) { done(0); return }
        val rootLoc = IntArray(2).also { root.getLocationOnScreen(it) }
        val canvas = Canvas(base)
        var count = 0
        fun next(i: Int) {
            if (i >= windows.size) { done(count); return }
            val v = windows[i]
            copy(v) { shot ->
                runCatching {
                    val bmp = shot?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
                    if (bmp != null) {
                        val lp = v.layoutParams as? WindowManager.LayoutParams
                        if (lp != null && lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0 && lp.dimAmount > 0f) {
                            canvas.drawColor(Color.argb((lp.dimAmount.coerceIn(0f, 1f) * 255).toInt(), 0, 0, 0))
                        }
                        val loc = IntArray(2).also { v.getLocationOnScreen(it) }
                        // a window surface can be larger than its view (shadow insets): centre it on the view
                        val x = loc[0] - rootLoc[0] - (bmp.width - v.width) / 2f
                        val y = loc[1] - rootLoc[1] - (bmp.height - v.height) / 2f
                        canvas.drawBitmap(bmp, x, y, Paint(Paint.FILTER_BITMAP_FLAG))
                        count++
                    }
                }.onFailure { Log.w(Feedback.TAG, "compositing a window failed", it) }
                next(i + 1)
            }
        }
        next(0)
    }

    private fun copy(v: View, done: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching {
                val request = PixelCopy.Request.Builder.ofWindow(v).build()
                PixelCopy.request(request, mainExecutor) { r ->
                    done(if (r.status == PixelCopy.SUCCESS) r.bitmap else draw(v))
                }
            }.onFailure { done(draw(v)) }
        } else {
            done(draw(v))
        }
    }

    /** Software fallback (no hardware-only effects such as shadows). */
    private fun draw(v: View): Bitmap? = runCatching {
        createBitmap(v.width, v.height).also { v.draw(Canvas(it)) }
    }.getOrNull()

    private fun Context.activity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}
