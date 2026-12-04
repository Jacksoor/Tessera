package app.tessera.logic.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class IconScoreTest {
    private val n = 64

    /** A circular icon plate (alpha) with a dark ring + bar logo (luminance). */
    private fun original(): Pair<FloatArray, FloatArray> {
        val lum = FloatArray(n * n) { 0.9f }
        val alpha = FloatArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            val dx = x - n / 2f; val dy = y - n / 2f
            val r = kotlin.math.sqrt(dx * dx + dy * dy)
            if (r < n / 2f - 1) alpha[y * n + x] = 1f
            if (r in 10f..16f || (x in 28..35 && y in 14..50)) lum[y * n + x] = 0.15f
        }
        return lum to alpha
    }

    private fun glyphFrom(lum: FloatArray, alpha: FloatArray) = FloatArray(n * n) { if (alpha[it] > 0.5f && lum[it] < 0.5f) 1f else 0f }

    @Test fun faithfulGlyphScoresHigh() {
        val (lum, a) = original()
        val s = IconScore.score(n, lum, a, glyphFrom(lum, a), realMonochrome = false)
        assertTrue("score=$s", s > 0.7f)
    }

    @Test fun invertedGlyphStillRecognizable() {
        val (lum, a) = original()
        val inv = FloatArray(n * n) { if (a[it] > 0.5f && lum[it] >= 0.5f) 1f else 0f }
        // Inverted fill is mostly-filled → penalised a bit, but edges match.
        val s = IconScore.score(n, lum, a, inv, false)
        assertTrue("score=$s", s > 0.3f)
    }

    @Test fun emptyGlyphScoresZero() {
        val (lum, a) = original()
        assertEquals(0f, IconScore.score(n, lum, a, FloatArray(n * n), false), 0.01f)
    }

    @Test fun solidFillScoresLow() {
        val (lum, a) = original()
        val solid = FloatArray(n * n) { if (a[it] > 0.5f) 1f else 0f }
        assertTrue(IconScore.score(n, lum, a, solid, false) < 0.15f)
    }

    @Test fun unrelatedGlyphScoresLow() {
        val (lum, a) = original()
        val rnd = Random(7)
        val noise = FloatArray(n * n) { if (a[it] > 0.5f && rnd.nextFloat() < 0.3f) 1f else 0f }
        val s = IconScore.score(n, lum, a, noise, false)
        assertTrue("score=$s", s < 0.35f)
    }

    @Test fun realMonochromeIsWeightedUp() {
        val (lum, a) = original()
        val rnd = Random(3)
        val g = FloatArray(n * n) { if (a[it] > 0.5f && rnd.nextFloat() < 0.3f) 1f else 0f }
        val gen = IconScore.score(n, lum, a, g, false)
        val mono = IconScore.score(n, lum, a, g, true)
        assertTrue(mono > gen)
    }

    @Test fun colorOnlyStructureIsSeen() {
        // Original: uniform luminance, red disc on a green plate → structure only in color.
        val (_, a) = original()
        val flat = FloatArray(n * n) { 0.5f }
        val r = FloatArray(n * n); val g = FloatArray(n * n)
        val disc = FloatArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            val dx = x - n / 2f; val dy = y - n / 2f
            if (dx * dx + dy * dy < 12f * 12f) { r[y * n + x] = 1f; disc[y * n + x] = 1f } else g[y * n + x] = 1f
        }
        val lumOnly = IconScore.score(n, flat, a, disc, false)
        val withColor = IconScore.score(n, flat, a, disc, false, listOf(r, g))
        assertTrue("lumOnly=$lumOnly withColor=$withColor", withColor > lumOnly + 0.2f)
    }

    @Test fun fillFactorShape() {
        assertEquals(0f, IconScore.fillFactor(0f), 1e-4f)
        assertEquals(1f, IconScore.fillFactor(0.3f), 1e-4f)
        assertEquals(0f, IconScore.fillFactor(1f), 1e-4f)
    }

    @Test fun sliderEndsMapToKeepAndThemeAll() {
        assertTrue(IconScore.thresholdForSlider(0f) > 1f)   // nothing passes → keep originals
        assertEquals(0f, IconScore.thresholdForSlider(1f), 0f) // everything passes
        val mid = IconScore.thresholdForSlider(0.5f)
        assertTrue(mid in 0.4f..0.6f)
        assertTrue(IconScore.thresholdForSlider(0.3f) > IconScore.thresholdForSlider(0.7f))
    }
}
