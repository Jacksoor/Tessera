package app.tessera.launcher.ui.drag

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tap / long-press / long-press-then-drag handling shared by every launcher item.
 * Before the long-press fires, movement is not consumed so pagers and the drawer gesture still work.
 * After long-press: [onLongPress] (show menu); moving further starts a drag via [drag].
 */
fun Modifier.dragSource(
    drag: DragController,
    payload: () -> DragPayload?,
    onTap: (Rect) -> Unit,
    onLongPress: (Rect) -> Unit,
    onDragStarted: () -> Unit = {},
    onPressed: (Boolean) -> Unit = {},
    enabled: Boolean = true,
): Modifier = composed {
    // Plain holder (not state): written on placement, read only inside the gesture.
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val haptics = LocalHapticFeedback.current
    val vc = LocalViewConfiguration.current
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLongPress)
    val started by rememberUpdatedState(onDragStarted)
    val pressed by rememberUpdatedState(onPressed)
    val pl by rememberUpdatedState(payload)
    // System gesture strips (back gesture at the left/right edges): a touch starting there never taps.
    val gestureInsets = WindowInsets.systemGestures
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
    val view = androidx.compose.ui.platform.LocalView.current
    this
        .onPlaced { coordsRef[0] = it }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val downTime = android.os.SystemClock.uptimeMillis()
                val rootX = coordsRef[0]?.localToRoot(down.position)?.x ?: down.position.x
                val leftStrip = gestureInsets.getLeft(density, dir)
                val rightStrip = gestureInsets.getRight(density, dir)
                val inEdgeStrip = rootX < leftStrip || rootX > view.rootView.width - rightStrip
                pressed(true)
                var total = Offset.Zero
                var lifted = false
                var cancelled = false
                val longPressed = withTimeoutOrNull(vc.longPressTimeoutMillis) {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: run { cancelled = true; return@withTimeoutOrNull false }
                        if (!c.pressed) {
                            // A system-cancelled touch (e.g. back gesture) arrives as a synthetic lift.
                            if (TouchGuard.cancelledSince(downTime)) cancelled = true else lifted = true
                            return@withTimeoutOrNull false
                        }
                        if (c.isConsumed) { cancelled = true; return@withTimeoutOrNull false }
                        total += c.positionChange()
                        if (total.getDistance() > vc.touchSlop) { cancelled = true; return@withTimeoutOrNull false }
                    }
                    @Suppress("UNREACHABLE_CODE") false
                } ?: true
                val bounds = coordsRef[0]?.boundsInRoot() ?: Rect.Zero
                if (!longPressed) {
                    pressed(false)
                    if (lifted && !cancelled && !inEdgeStrip && !TouchGuard.cancelledSince(downTime)) tap(bounds)
                    return@awaitEachGesture
                }
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                long(bounds)
                var dragging = false
                var moved = Offset.Zero
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    val rootPos = coordsRef[0]?.localToRoot(c.position) ?: break
                    if (!c.pressed) { c.consume(); break }
                    moved += c.positionChange()
                    c.consume()
                    if (!dragging && moved.getDistance() > vc.touchSlop * 1.5f) {
                        val p = pl() ?: continue
                        dragging = true
                        started()
                        val center = bounds.center
                        drag.start(p, rootPos, touchOffset = coordsRef[0]!!.localToRoot(down.position) - center)
                    }
                    if (dragging) drag.moveTo(rootPos)
                }
                pressed(false)
                if (dragging) drag.end()
            }
        }
}
