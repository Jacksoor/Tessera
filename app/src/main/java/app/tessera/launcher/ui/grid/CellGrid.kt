package app.tessera.launcher.ui.grid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlinx.coroutines.launch

@Immutable
data class CellRect(val x: Int, val y: Int, val spanX: Int = 1, val spanY: Int = 1) {
    fun overlaps(o: CellRect) = x < o.x + o.spanX && o.x < x + spanX && y < o.y + o.spanY && o.y < y + spanY
    fun fitsIn(cols: Int, rows: Int) = x >= 0 && y >= 0 && x + spanX <= cols && y + spanY <= rows
}

/** Geometry of a laid-out grid in root coordinates, for drag & drop hit testing. */
@Immutable
data class GridGeometry(
    val rows: Int,
    val cols: Int,
    val bounds: Rect,
) {
    val cellWidth get() = bounds.width / cols
    val cellHeight get() = bounds.height / rows

    /** Cell under [p] (root coords), clamped into the grid; null if outside bounds. */
    fun cellAt(p: Offset, spanX: Int = 1, spanY: Int = 1): CellRect? {
        if (!bounds.contains(p)) return null
        // For multi-span items, p is the center: anchor at top-left.
        val fx = (p.x - bounds.left) / cellWidth - (spanX - 1) / 2f
        val fy = (p.y - bounds.top) / cellHeight - (spanY - 1) / 2f
        val x = fx.toInt().coerceIn(0, (cols - spanX).coerceAtLeast(0))
        val y = fy.toInt().coerceIn(0, (rows - spanY).coerceAtLeast(0))
        return CellRect(x, y, spanX, spanY)
    }

    fun rectOf(c: CellRect) = Rect(
        bounds.left + c.x * cellWidth,
        bounds.top + c.y * cellHeight,
        bounds.left + (c.x + c.spanX) * cellWidth,
        bounds.top + (c.y + c.spanY) * cellHeight,
    )
}

/**
 * The one grid used by home screens, the dock and drawer pages.
 * Places each item at its [CellRect] with exact span sizes; moves animate with a spring.
 */
@Composable
fun <T> CellGrid(
    rows: Int,
    cols: Int,
    items: List<T>,
    key: (T) -> Any,
    cell: (T) -> CellRect,
    modifier: Modifier = Modifier,
    highlight: CellRect? = null,
    onGeometry: ((GridGeometry) -> Unit)? = null,
    animateMoves: Boolean = true,
    itemContent: @Composable (T) -> Unit,
) {
    val highlightColor = MaterialTheme.colorScheme.primary
    Layout(
        modifier = modifier.then(
            if (onGeometry != null) Modifier.onGloballyPositioned { c ->
                val p = c.positionInRoot()
                onGeometry(GridGeometry(rows, cols, Rect(p, androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat()))))
            } else Modifier
        ),
        content = {
            if (highlight != null) {
                Box(
                    Modifier
                        .layoutId(highlight)
                        .background(highlightColor.copy(alpha = 0.16f), RoundedCornerShape(20.dp))
                        .border(2.dp, highlightColor.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                )
            }
            items.forEach { item ->
                androidx.compose.runtime.key(key(item)) {
                    Box(
                        Modifier
                            .layoutId(cell(item))
                            .then(if (animateMoves) Modifier.animatePlacement() else Modifier)
                    ) { itemContent(item) }
                }
            }
        },
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val cw = w.toFloat() / cols
        val ch = h.toFloat() / rows
        val placeables = measurables.map { m ->
            val c = m.layoutId as CellRect
            val pw = (cw * c.spanX).toInt().coerceAtLeast(0)
            val ph = (ch * c.spanY).toInt().coerceAtLeast(0)
            c to m.measure(Constraints.fixed(pw, ph))
        }
        layout(w, h) {
            placeables.forEach { (c, p) -> p.place((c.x * cw).toInt(), (c.y * ch).toInt()) }
        }
    }
}

/** Animates layout position changes with a spring (items glide to their new cell). */
fun Modifier.animatePlacement(): Modifier = composed {
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf<IntOffset?>(null) }
    var anim by remember { mutableStateOf<Animatable<IntOffset, AnimationVector2D>?>(null) }
    this
        .onPlaced { target = it.positionInParent().round() }
        .offset {
            val t = target ?: return@offset IntOffset.Zero
            val a = anim ?: Animatable(t, IntOffset.VectorConverter).also { anim = it }
            if (a.targetValue != t) {
                scope.launch {
                    a.animateTo(t, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow))
                }
            }
            a.value - t
        }
}
