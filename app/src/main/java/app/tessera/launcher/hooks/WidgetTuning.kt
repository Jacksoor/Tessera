package app.tessera.launcher.hooks

import androidx.compose.runtime.mutableStateMapOf

/**
 * Per-widget fit tuning (features). Padding stays in HomeItemEntity.widgetPaddingDp (may be
 * negative: the widget bleeds into the cell gaps); the content scale is kept in settings
 * (`widget_scale_<appWidgetId>`, no schema change) and mirrored here. [livePadding] / [scales]
 * also carry the values while a slider is dragged, so the widget previews live.
 */
object WidgetTuning {
    const val PADDING_MIN = -24
    const val PADDING_MAX = 32
    const val SCALE_MIN = 0.5f
    const val SCALE_MAX = 2f

    /** appWidgetId -> content scale (1 = default). */
    val scales = mutableStateMapOf<Int, Float>()

    /** item id -> padding while the slider is being dragged. */
    val livePadding = mutableStateMapOf<Long, Int>()

    fun scale(appWidgetId: Int?): Float = appWidgetId?.let { scales[it] } ?: 1f

    /** Persists a scale (installed by features; default only updates memory). */
    var persistScale: (appWidgetId: Int, scale: Float) -> Unit = { id, s -> scales[id] = s }
}
