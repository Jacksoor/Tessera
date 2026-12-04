package app.tessera.launcher.ui.drag

/**
 * Lets Compose gesture code tell a real finger-up from a cancelled gesture.
 *
 * When the system back gesture takes over a touch (gesture navigation), the window receives
 * ACTION_CANCEL; Compose turns that into a synthetic "all pointers up" event that looks exactly like
 * a lift. MainActivity sets [cancelInProgress] while it dispatches an ACTION_CANCEL, and remembers
 * when the last one happened, so tap handlers can ignore it.
 */
object TouchGuard {
    @Volatile var cancelInProgress = false
    @Volatile var lastCancelUptime = 0L

    /**
     * True while the current touch went down inside a left/right system gesture strip (edge back
     * gesture); set by MainActivity on every ACTION_DOWN. Over-swipe reveals ignore such drags.
     */
    @Volatile var downInEdgeStrip = false

    /** True if the gesture that started at [downUptime] has been cancelled by the system. */
    fun cancelledSince(downUptime: Long) = cancelInProgress || lastCancelUptime >= downUptime
}
