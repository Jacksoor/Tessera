package app.tessera.launcher.ui.reorder

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch

/**
 * A plain Column whose rows can be dragged into a new order (for short lists inside an already
 * scrolling page, where a LazyColumn can't go). Drag a row by its handle right away, or long-press
 * anywhere on the row. Neighbours slide out of the way; on release [onReorder] gets the new key order
 * (only when it changed). The shown order stays as dropped until [items] catches up.
 *
 * [row] gets the item, whether it is being dragged, and the Modifier to put on its drag handle.
 */
@Composable
fun <T> ReorderableColumn(
    items: List<T>,
    key: (T) -> Long,
    onReorder: (List<Long>) -> Unit,
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    /** False: rows move only by their handle (e.g. rows that hold their own reorderable lists). */
    longPressDrag: Boolean = true,
    row: @Composable (item: T, dragging: Boolean, handle: Modifier) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val spacingPx = with(LocalDensity.current) { spacing.toPx() }
    val itemKeys = items.map(key)
    val byKey = items.associateBy(key)

    val order = remember { mutableStateListOf<Long>() } // the order while dragging
    var dragKey by remember { mutableStateOf<Long?>(null) }
    var settling by remember { mutableStateOf(false) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    var dropped by remember { mutableStateOf<List<Long>?>(null) } // shown until items catch up
    val heights = remember { HashMap<Long, Int>() }
    val slide = remember { HashMap<Long, Animatable<Float, AnimationVector1D>>() }
    fun slideOf(k: Long) = slide.getOrPut(k) { Animatable(0f) }

    if (dropped != null && (dropped == itemKeys || dropped!!.toSet() != itemKeys.toSet())) dropped = null
    val shown = if (dragKey != null) order.toList() else dropped ?: itemKeys
    val reorder by rememberUpdatedState(onReorder)
    val currentKeys by rememberUpdatedState(itemKeys)

    fun start(k: Long) {
        if (dragKey != null || settling) return
        order.clear(); order.addAll(dropped ?: currentKeys)
        dragKey = k
        dragDy = 0f
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun drag(dy: Float) {
        val k = dragKey ?: return
        if (settling) return
        dragDy += dy
        while (true) {
            val i = order.indexOf(k)
            val hk = heights[k] ?: return
            val next = order.getOrNull(i + 1)
            val prev = order.getOrNull(i - 1)
            if (next != null && dragDy > (heights[next] ?: 0) / 2f + spacingPx) {
                order.add(i + 1, order.removeAt(i))
                dragDy -= (heights[next] ?: 0) + spacingPx
                val a = slideOf(next)
                scope.launch { a.snapTo(a.value + hk + spacingPx); a.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f)) }
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } else if (prev != null && dragDy < -((heights[prev] ?: 0) / 2f + spacingPx)) {
                order.add(i - 1, order.removeAt(i))
                dragDy += (heights[prev] ?: 0) + spacingPx
                val a = slideOf(prev)
                scope.launch { a.snapTo(a.value - hk - spacingPx); a.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f)) }
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } else break
        }
    }

    fun end() {
        if (dragKey == null || settling) return
        settling = true
        scope.launch {
            val back = Animatable(dragDy)
            back.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 500f)) { dragDy = value }
            val result = order.toList()
            if (result != currentKeys) { dropped = result; reorder(result) }
            dragKey = null
            settling = false
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing)) {
        shown.forEach { k ->
            val item = byKey[k] ?: return@forEach
            key(k) {
                val dragging = dragKey == k
                val handle = Modifier.pointerInput(k) {
                    detectDragGestures(
                        onDragStart = { start(k) },
                        onDragEnd = { end() },
                        onDragCancel = { end() },
                        onDrag = { change, amount -> change.consume(); drag(amount.y) },
                    )
                }
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .zIndex(if (dragging) 1f else 0f)
                        .onSizeChanged { heights[k] = it.height }
                        .graphicsLayer {
                            translationY = if (dragging) dragDy else slideOf(k).value
                            val lift = if (dragging) 1.03f else 1f
                            scaleX = lift; scaleY = lift
                            shadowElevation = if (dragging) 8.dp.toPx() else 0f
                            shape = RoundedCornerShape(12.dp)
                        }
                        .pointerInput(k, longPressDrag) {
                            if (!longPressDrag) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = { start(k) },
                                onDragEnd = { end() },
                                onDragCancel = { end() },
                                onDrag = { change, amount -> change.consume(); drag(amount.y) },
                            )
                        }
                ) { row(item, dragging, handle) }
            }
        }
    }
}
