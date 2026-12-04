package app.tessera.logic.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class ThemePriorTest {
    private val n = 48

    private enum class Part { BACKDROP, FACE, HAIR, EYES }

    /** Anime-style character: light-blue backdrop, light face, red (mid-luminance) hair, small dark eyes. */
    private fun partAt(i: Int): Part {
        val x = i % n - n / 2f; val y = i / n - n / 2f
        val face = x * x / (11f * 11f) + (y - 4) * (y - 4) / (13f * 13f) < 1f
        val hair = !face && x * x / (16f * 16f) + (y + 1) * (y + 1) / (17f * 17f) < 1f && y < 12
        val eyes = face && kotlin.math.abs(y - 3) < 2.5f && (kotlin.math.abs(x - 5) < 2f || kotlin.math.abs(x + 5) < 2f)
        return when { eyes -> Part.EYES; face -> Part.FACE; hair -> Part.HAIR; else -> Part.BACKDROP }
    }

    private fun character(): IconPlanes {
        val mask = FloatArray(n * n) { i ->
            val x = i % n - n / 2f; val y = i / n - n / 2f
            if (sqrt(x * x + y * y) < n / 2f - 1) 1f else 0f
        }
        val r = FloatArray(n * n); val g = FloatArray(n * n); val b = FloatArray(n * n)
        for (i in 0 until n * n) {
            val (rr, gg, bb) = when (partAt(i)) {
                Part.BACKDROP -> Triple(0.69f, 0.85f, 0.95f)   // light blue
                Part.FACE -> Triple(0.98f, 0.89f, 0.83f)       // light skin
                Part.HAIR -> Triple(0.78f, 0.20f, 0.17f)       // red hair (luminance ~0.33)
                Part.EYES -> Triple(0.23f, 0.16f, 0.35f)       // dark
            }
            r[i] = rr; g[i] = gg; b[i] = bb
        }
        // Everything is in the foreground layer (like the user's icon): full coverage.
        return IconPlanes(n, mask, r, g, b, mask.copyOf(), r, g, b, mask.copyOf(), null)
    }

    /** Mean themed luminance per part (0 darkest .. 1 lightest), away from the plate rim. */
    private fun partLuminance(p: IconPlanes, params: ThemeParams, lightGlyph: Boolean): Map<Part, Float> {
        val t = ThemeRenderer.render(p, params)
        val sums = HashMap<Part, Pair<Float, Int>>()
        for (i in 0 until n * n) {
            val x = i % n - n / 2f; val y = i / n - n / 2f
            if (sqrt(x * x + y * y) > 18f) continue
            val l = if (lightGlyph) t.tone[i] else 1f - t.tone[i]
            val (s, c) = sums[partAt(i)] ?: (0f to 0)
            sums[partAt(i)] = (s + l) to (c + 1)
        }
        return sums.mapValues { (_, v) -> v.first / v.second }
    }

    @Test fun characterIsTonal() {
        assertTrue(ThemePrior.subject(character()).tonal)
    }

    @Test fun darkModeHairLandsInMidTone() {
        val p = character()
        val r = ThemeOptimizer.optimize(p, budgetMs = 4_000, lightGlyph = true)
        val lum = partLuminance(p, r.params, lightGlyph = true)
        val hair = lum.getValue(Part.HAIR); val face = lum.getValue(Part.FACE); val eyes = lum.getValue(Part.EYES)
        assertEquals("3 tones expected: ${r.params}", 3, r.params.levels)
        assertTrue("hair should be mid (0.25..0.75), was $hair ${r.params}", hair in 0.25f..0.75f)
        assertTrue("face lighter than hair: $face vs $hair", face > hair + 0.15f)
        assertTrue("eyes darker than hair: $eyes vs $hair", eyes < hair - 0.15f)
    }

    @Test fun lightModeKeepsOrderingAndMidHair() {
        val p = character()
        val r = ThemeOptimizer.optimize(p, budgetMs = 4_000, lightGlyph = false)
        val lum = partLuminance(p, r.params, lightGlyph = false)
        val hair = lum.getValue(Part.HAIR)
        assertTrue("face lighter than hair: ${lum[Part.FACE]} vs $hair ${r.params}", lum.getValue(Part.FACE) > hair + 0.15f)
        assertTrue("eyes darker than face", lum.getValue(Part.EYES) < lum.getValue(Part.FACE) - 0.3f)
    }

    @Test fun inkCoverageIsLimited() {
        val p = character()
        val subj = ThemePrior.subject(p)
        for (lightGlyph in listOf(true, false)) {
            val r = ThemeOptimizer.optimize(p, budgetMs = 4_000, lightGlyph = lightGlyph)
            val dark = ThemePrior.bands(ThemeRenderer.render(p, r.params).tone, lightGlyph, subj)[0]
            assertTrue("dark ink $dark (lightGlyph=$lightGlyph) ${r.params}", dark <= ThemePrior.INK_LIMIT + 0.05f)
        }
    }

    @Test fun priorPenalisesHeavyInk() {
        val p = character()
        val subj = ThemePrior.subject(p)
        val heavy = FloatArray(n * n) { 0f } // all plate: in dark mode everything dark
        val light = FloatArray(n * n) { 1f }
        val prm = ThemeParams(GlyphSource.FULL)
        assertTrue(ThemePrior.score(prm, heavy, true, subj) < ThemePrior.score(prm, light, true, subj) - 0.5f)
    }

    @Test fun monochromeUnaffected() {
        val p = character()
        assertEquals(0f, ThemePrior.score(ThemeParams.MONO, FloatArray(n * n), true, ThemePrior.subject(p)), 0f)
    }

    // ------------------------------------------------------------------ bias learner

    private val auto = ThemeParams(GlyphSource.FULL, Extraction.LUMINANCE, threshold = 0.5f, softness = 0.06f, invert = true, levels = 2, gamma = 1f)

    @Test fun biasNeedsTwoEdits() {
        val b = ThemeBias.learn(listOf(auto to auto.copy(threshold = 0.3f)))
        assertFalse(b.active)
        assertEquals(auto, b.apply(auto))
        assertEquals("none", b.key())
    }

    @Test fun biasAveragesAndCaps() {
        val b = ThemeBias.learn(listOf(
            auto to auto.copy(threshold = 0.40f, gamma = 0.8f, softness = 0.16f, levels = 3),
            auto to auto.copy(threshold = 0.10f, gamma = 0.5f, softness = 0.30f, levels = 3),
        ))
        assertTrue(b.active)
        assertEquals(-0.15f, b.dThreshold, 1e-4f)          // mean -0.25, capped
        assertEquals(ThemeBias.MIN_GAMMA_RATIO, b.gammaRatio, 1e-4f) // mean ln → 0.63, capped
        assertEquals(0.1f, b.dSoftness, 1e-4f)              // mean +0.17, capped
        assertEquals(true, b.levels3)
        assertFalse(b.flipInvert)
        val applied = b.apply(auto)
        assertEquals(0.35f, applied.threshold, 1e-4f)
        assertEquals(3, applied.levels)
    }

    @Test fun biasIgnoresDesignerGlyphsAndKeepsThem() {
        val b = ThemeBias.learn(listOf(
            ThemeParams.MONO to ThemeParams.MONO.copy(threshold = 0.2f),
            auto to auto.copy(invert = false), auto to auto.copy(invert = false), auto to auto,
        ))
        assertEquals(3, b.edits)
        assertTrue(b.flipInvert) // 2 of 3 flipped
        assertEquals(ThemeParams.MONO, b.apply(ThemeParams.MONO))
    }

    @Test fun biasIsDeterministic() {
        val pairs = listOf(auto to auto.copy(threshold = 0.45f), auto to auto.copy(threshold = 0.42f, gamma = 1.2f))
        assertEquals(ThemeBias.learn(pairs).key(), ThemeBias.learn(pairs).key())
    }
}
