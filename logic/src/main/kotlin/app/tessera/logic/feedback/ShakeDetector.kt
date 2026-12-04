package app.tessera.logic.feedback

import kotlin.math.sqrt

/**
 * "Shake to report": a firm shake of the phone, as a pure function of accelerometer samples
 * (m/s², gravity included, as Android's `TYPE_ACCELEROMETER` reports them).
 *
 * Thresholds:
 * - **Gravity is filtered out** with a low-pass filter (time constant [gravityTauMs]).
 * - A **push** is hand acceleration of at least [thresholdMs2] (14 m/s², ~1.4 g on top of gravity).
 *   A new push counts only when it points clearly the other way than the last one (more than ~100°)
 *   and starts at least [minPushGapMs] after it.
 * - **It fires** at [minPushes] alternating pushes within [windowMs], each at most [maxGapMs] after
 *   the one before; then nothing fires for [cooldownMs].
 *
 * Walking (< 6 m/s²), running (mostly < 12), putting the phone down, a bump with its recoil and a
 * drop onto a table don't fire; a deliberate shake (20–30 m/s², 3–6 direction changes/s) fires
 * within about half a second.
 */
class ShakeDetector(
    private val thresholdMs2: Float = THRESHOLD_MS2,
    private val minPushes: Int = MIN_PUSHES,
    private val windowMs: Long = WINDOW_MS,
    private val maxGapMs: Long = MAX_GAP_MS,
    private val minPushGapMs: Long = MIN_PUSH_GAP_MS,
    private val cooldownMs: Long = COOLDOWN_MS,
    private val gravityTauMs: Float = GRAVITY_TAU_MS,
) {
    private var lastT = Long.MIN_VALUE
    private var gx = 0f
    private var gy = 0f
    private var gz = 0f
    private val pushes = ArrayDeque<Long>()
    private var dirX = 0f
    private var dirY = 0f
    private var dirZ = 0f
    private var cooldownUntil = Long.MIN_VALUE

    /** Forget everything (sensor unregistered); the cooldown is kept. */
    fun reset() {
        lastT = Long.MIN_VALUE
        pushes.clear()
    }

    /** One sample at [tMs] (monotonic ms); true when this sample completes a shake. */
    fun onSample(tMs: Long, x: Float, y: Float, z: Float): Boolean {
        val dt = if (lastT == Long.MIN_VALUE) -1L else tMs - lastT
        lastT = tMs
        if (dt < 0 || dt > RESYNC_GAP_MS) {
            gx = x; gy = y; gz = z
            pushes.clear()
            return false
        }
        val a = dt / (gravityTauMs + dt)
        gx += a * (x - gx); gy += a * (y - gy); gz += a * (z - gz)
        val lx = x - gx
        val ly = y - gy
        val lz = z - gz
        val mag = sqrt(lx * lx + ly * ly + lz * lz)
        if (pushes.isNotEmpty() && tMs - pushes.last() > maxGapMs) pushes.clear()
        if (mag < thresholdMs2 || tMs < cooldownUntil) return false
        val nx = lx / mag
        val ny = ly / mag
        val nz = lz / mag
        if (pushes.isEmpty()) {
            pushes.addLast(tMs)
        } else {
            val dot = nx * dirX + ny * dirY + nz * dirZ
            if (dot > OPPOSITE_DOT) {
                if (dot > 0f) { dirX = nx; dirY = ny; dirZ = nz }
                return false
            }
            if (tMs - pushes.last() < minPushGapMs) return false
            pushes.addLast(tMs)
        }
        dirX = nx; dirY = ny; dirZ = nz
        while (pushes.isNotEmpty() && tMs - pushes.first() > windowMs) pushes.removeFirst()
        if (pushes.size < minPushes) return false
        pushes.clear()
        cooldownUntil = tMs + cooldownMs
        return true
    }

    companion object {
        const val THRESHOLD_MS2 = 14f
        const val MIN_PUSHES = 5
        const val WINDOW_MS = 1_300L
        const val MAX_GAP_MS = 400L
        const val MIN_PUSH_GAP_MS = 70L
        const val COOLDOWN_MS = 3_000L
        const val GRAVITY_TAU_MS = 300f
        const val RESYNC_GAP_MS = 500L
        /** cos 101°: "the other way" = more than about 100° from the last push. */
        private const val OPPOSITE_DOT = -0.2f
    }
}
