package app.tessera.launcher.ui.overscroll

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Velocity
import app.tessera.launcher.ui.drag.TouchGuard
import app.tessera.logic.tabs.TabOrder

/**
 * The platform overscroll of a horizontal pager (Android 12+ stretch), passed through untouched, so
 * both edges look exactly alike. It also measures how far the finger pulls past ONE edge — the end
 * (last page, pulling left) for [TabOrder.Side.RIGHT], the start (first page, pulling right) for
 * [TabOrder.Side.LEFT]: the scroll delta the pager couldn't use there, which is what feeds the stretch.
 * Past [thresholdPx] (while [enabled]) it calls [onCross] once (haptic tick); releasing past it calls
 * [onReveal]. Short pulls just stretch and settle like any overscroll. A touch that went down in a
 * system gesture strip (edge back gesture) or was cancelled by the system never reveals.
 */
@Stable
class RevealOverscrollEffect(
    private val inner: OverscrollEffect,
    private val side: () -> TabOrder.Side,
    private val enabled: () -> Boolean,
    private val thresholdPx: () -> Float,
    private val onCross: () -> Unit,
    private val onReveal: () -> Unit,
) : OverscrollEffect {
    /** Finger distance pulled past the reveal edge in the current gesture, in px. */
    var pull = 0f
        private set
    private var crossed = false
    private var pullStart = 0L

    override val isInProgress: Boolean get() = inner.isInProgress
    override val node: DelegatableNode get() = inner.node

    /** +1 when the reveal edge is the start (finger moves right, positive x), -1 for the end. */
    private fun sign() = if (side() == TabOrder.Side.LEFT) 1f else -1f

    private fun counts() = enabled() && !TouchGuard.downInEdgeStrip && !TouchGuard.cancelledSince(pullStart)

    override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
        if (source != NestedScrollSource.UserInput) return inner.applyToScroll(delta, source, performScroll)
        if (pull > 0f && !inner.isInProgress) reset() // a previous stretch settled without a release
        var passed = delta
        var left = Offset.Zero
        val consumed = inner.applyToScroll(delta, source) { d ->
            passed = d
            val used = performScroll(d)
            left = d - used
            used
        }
        val s = sign()
        // moving back first relaxes the stretch (the effect keeps that part of the delta)
        if (pull > 0f && s * delta.x < 0f) pull = (pull + s * (delta.x - passed.x)).coerceAtLeast(0f)
        // what the pager couldn't scroll at the reveal edge goes into the stretch
        if (s * left.x > 0f) {
            if (pull == 0f) pullStart = android.os.SystemClock.uptimeMillis()
            pull += s * left.x
        }
        val over = pull >= thresholdPx() && counts()
        if (over && !crossed) onCross()
        crossed = over
        return consumed
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        val reveal = pull > 0f && pull >= thresholdPx() && counts()
        reset()
        if (reveal) onReveal()
        inner.applyToFling(velocity, performFling)
    }

    private fun reset() {
        pull = 0f
        crossed = false
    }
}

/**
 * [RevealOverscrollEffect] around the platform's own overscroll effect; null when the platform has
 * none (then nothing can be revealed by over-swiping either).
 */
@Composable
fun rememberRevealOverscroll(
    side: TabOrder.Side,
    enabled: Boolean,
    thresholdPx: Float,
    onReveal: () -> Unit,
): OverscrollEffect? {
    val inner = rememberOverscrollEffect() ?: return null
    val haptics = LocalHapticFeedback.current
    val edge = rememberUpdatedState(side)
    val on = rememberUpdatedState(enabled)
    val threshold = rememberUpdatedState(thresholdPx)
    val reveal = rememberUpdatedState(onReveal)
    return remember(inner, haptics) {
        RevealOverscrollEffect(
            inner,
            side = { edge.value },
            enabled = { on.value },
            thresholdPx = { threshold.value },
            onCross = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
            onReveal = { reveal.value() },
        )
    }
}
