package app.tessera.logic.feedback

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Synthetic accelerometer recordings: shakes must fire, everyday movement must not. */
class ShakeDetectorTest {
    private val g = 9.81f

    /** A sequence of samples (t ms, x, y, z) and the times at which the detector fired. */
    private class Rec {
        val samples = ArrayList<FloatArray>()
        var t = 0L
        val rnd = Random(7)

        fun add(ms: Long, f: (tSec: Double, i: Int) -> Triple<Float, Float, Float>) {
            val n = (ms / STEP).toInt()
            for (i in 0 until n) {
                val (x, y, z) = f(i * STEP / 1000.0, i)
                val noise = { (rnd.nextFloat() - 0.5f) * 0.4f }
                samples.add(floatArrayOf(t.toFloat(), x + noise(), y + noise(), z + noise()))
                t += STEP
            }
        }

        fun firings(d: ShakeDetector = ShakeDetector()): List<Long> =
            samples.filter { s -> d.onSample(s[0].toLong(), s[1], s[2], s[3]) }.map { it[0].toLong() }

        companion object { const val STEP = 20L }
    }

    private fun Rec.rest(ms: Long) = add(ms) { _, _ -> Triple(0f, 0f, 9.81f) }

    /** Shaken side to side ([amp] m/s² at [hz]) while held upright-ish (gravity on z). */
    private fun Rec.shake(ms: Long, amp: Float = 25f, hz: Double = 5.0) =
        add(ms) { t, _ -> Triple((amp * sin(2 * PI * hz * t)).toFloat(), 0f, 9.81f) }

    @Test
    fun aFirmShakeFiresOnce() {
        val r = Rec().apply { rest(500); shake(1_200); rest(500) }
        val f = r.firings()
        assertEquals("$f", 1, f.size)
        // Five pushes at 5 Hz (one every 100 ms): fired within the first half second of shaking.
        assertEquals("$f", true, f[0] in 500L..1_000L)
    }

    @Test
    fun aShakeWithGravityOnAnotherAxisAndAlongItFires() {
        // Phone held in landscape (gravity on x), shaken up and down along gravity at 4 Hz.
        val r = Rec().apply {
            add(500) { _, _ -> Triple(g, 0f, 0f) }
            add(1_000) { t, _ -> Triple(g + (22 * sin(2 * PI * 4 * t)).toFloat(), 0f, 0f) }
        }
        assertEquals(1, r.firings().size)
    }

    @Test
    fun aGentleShakeDoesNot() {
        val r = Rec().apply { rest(500); shake(2_000, amp = 10f); rest(500) }
        assertEquals(emptyList<Long>(), r.firings())
    }

    @Test
    fun walkingWithThePhoneInHandDoesNot() {
        val r = Rec().apply {
            rest(500)
            add(10_000) { t, _ ->
                Triple(
                    (1.5 * sin(2 * PI * 1.0 * t)).toFloat(),
                    (1.0 * sin(2 * PI * 2.0 * t + 1)).toFloat(),
                    (g + 4 * sin(2 * PI * 2.0 * t) + 1.5 * sin(2 * PI * 4.0 * t)).toFloat(),
                )
            }
        }
        assertEquals(emptyList<Long>(), r.firings())
    }

    @Test
    fun runningWithThePhoneInHandDoesNot() {
        val r = Rec().apply {
            rest(500)
            add(10_000) { t, _ ->
                Triple(
                    (3 * sin(2 * PI * 1.4 * t)).toFloat(),
                    0f,
                    (g + 9 * sin(2 * PI * 2.8 * t) + 2 * sin(2 * PI * 5.6 * t)).toFloat(),
                )
            }
        }
        assertEquals(emptyList<Long>(), r.firings())
    }

    @Test
    fun aDropOntoATableDoesNot() {
        val r = Rec().apply {
            rest(500)
            // Free fall: the accelerometer reads about nothing.
            add(300) { _, _ -> Triple(0f, 0f, 0f) }
            // The impact and the ringing after it, sample by sample.
            val impact = floatArrayOf(55f, -30f, 35f, -20f, 18f, g)
            add(impact.size * Rec.STEP) { _, i -> Triple(0f, 0f, impact[i]) }
            rest(180)
            // A small bounce.
            add(60) { _, _ -> Triple(0f, 0f, 28f) }
            rest(1_000)
        }
        assertEquals(emptyList<Long>(), r.firings())
    }

    @Test
    fun aSingleBumpAndPuttingThePhoneDownDoNot() {
        val r = Rec().apply {
            rest(500)
            // A bump: a sharp push and the recoil.
            add(40) { _, _ -> Triple(26f, 0f, g) }
            rest(60)
            add(40) { _, _ -> Triple(-20f, 0f, g) }
            rest(1_000)
            // Put down on a table: lowered, then stopped.
            add(200) { _, _ -> Triple(0f, 0f, g - 3) }
            add(100) { _, _ -> Triple(0f, 0f, g + 7) }
            rest(1_000)
        }
        assertEquals(emptyList<Long>(), r.firings())
    }

    @Test
    fun twoBumpsAreNotAShake() {
        val r = Rec().apply {
            repeat(2) {
                rest(300)
                add(40) { _, _ -> Triple(26f, 0f, g) }
                rest(60)
                add(40) { _, _ -> Triple(-20f, 0f, g) }
            }
            rest(500)
        }
        // Push, recoil, push, recoil: two direction changes short of a shake.
        assertEquals(emptyList<Long>(), r.firings())
    }

    @Test
    fun theCooldownHoldsASecondShakeBack() {
        val r = Rec().apply {
            rest(500); shake(1_000); rest(500); shake(1_000)
            // Past the cooldown: the next shake counts again.
            rest(3_000); shake(1_000)
        }
        val f = r.firings()
        assertEquals("$f", 2, f.size)
        assertEquals("$f", true, f[1] - f[0] >= ShakeDetector.COOLDOWN_MS)
    }

    @Test
    fun aGapInTheSamplesDoesNotJoinTwoHalvesOfAShake() {
        val d = ShakeDetector()
        val r = Rec().apply { rest(300); shake(240) }
        assertEquals(emptyList<Long>(), r.firings(d))
        // The sensor was paused for a second (app in the background); two more pushes after it.
        val r2 = Rec().apply { t = r.t + 1_000; shake(240) }
        assertEquals(emptyList<Long>(), r2.firings(d))
    }

    @Test
    fun resetForgetsAHalfShake() {
        val d = ShakeDetector()
        val r = Rec().apply { rest(300); shake(240) }
        assertEquals(emptyList<Long>(), r.firings(d))
        d.reset()
        val r2 = Rec().apply { t = r.t + Rec.STEP; shake(240) }
        assertEquals(emptyList<Long>(), r2.firings(d))
    }

    @Test
    fun aVeryStrongWobblyShakeFires() {
        // 60 m/s² at 3 Hz, the direction wobbling around (wrist flicks), like a hard shake by hand.
        val r = Rec().apply {
            rest(500)
            add(1_500) { t, _ ->
                val s = sin(2 * PI * 3.0 * t).toFloat()
                Triple(60f * s, 25f * s * sin(2 * PI * 1.3 * t).toFloat(), g + 20f * s)
            }
            rest(500)
        }
        assertEquals(1, r.firings().size)
    }

    @Test
    fun fourPushesAreNotEnough() {
        val r = Rec().apply { rest(500); shake(330); rest(1_000) }
        assertEquals(emptyList<Long>(), r.firings())
    }
}
