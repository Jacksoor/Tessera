package app.tessera.logic.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeOptimizerTest {
    private val n = 48
    private fun circleMask() = FloatArray(n * n) { i ->
        val dx = i % n - n / 2f; val dy = i / n - n / 2f
        if (dx * dx + dy * dy < (n / 2f - 1) * (n / 2f - 1)) 1f else 0f
    }

    /** White plate with a dark bar glyph on the foreground layer. */
    private fun glyphOnPlate(): IconPlanes {
        val m = circleMask()
        val ones = FloatArray(n * n) { 1f }
        val fgA = FloatArray(n * n) { i -> if (i % n in 20..27 && i / n in 10..37) 1f else 0f }
        val fgL = FloatArray(n * n) { 0.1f }
        val full = FloatArray(n * n) { i -> if (fgA[i] > 0) 0.1f else 1f }
        return IconPlanes(n, m, full, full, full, m.copyOf(), fgL, fgL, fgL, fgA, null)
    }

    /** "Photo": smooth radial gradient with a dark disc (no transparency anywhere). */
    private fun photo(): IconPlanes {
        val m = circleMask()
        val l = FloatArray(n * n) { i ->
            val dx = i % n - n / 2f; val dy = i / n - n / 2f
            val r = kotlin.math.sqrt(dx * dx + dy * dy)
            if (r < 9) 0.08f else (0.35f + r / n).coerceAtMost(1f)
        }
        return IconPlanes(n, m, l, l, l, m.copyOf(), l, l, l, m.copyOf(), null)
    }

    @Test fun paramsRoundTrip() {
        val p = ThemeParams(GlyphSource.FULL, Extraction.LUMINANCE, 0.4f, 0.1f, true, 3, 1.3f, 0.9f, true)
        assertEquals(p, ThemeParams.decode(p.encode()))
        assertEquals(null, ThemeParams.decode("garbage"))
    }

    @Test fun rendererProducesGlyphOnlyInsideMask() {
        val p = glyphOnPlate()
        val t = ThemeRenderer.render(p, ThemeParams(GlyphSource.FOREGROUND, Extraction.ALPHA))
        for (i in 0 until n * n) if (p.mask[i] == 0f) assertEquals(0f, t.tone[i], 0f)
        assertTrue(t.tone[(20) * n + 24] > 0.9f) // on the bar
        assertTrue(t.tone[(40) * n + 10] < 0.1f) // plate
    }

    @Test fun threeLevelsProduceMidTone() {
        val p = photo()
        val t = ThemeRenderer.render(p, ThemeParams(GlyphSource.FULL, Extraction.LUMINANCE, 0.5f, 0.02f, false, 3))
        assertTrue(t.tone.any { it in 0.4f..0.6f })
    }

    @Test fun optimizerFindsTheGlyph() {
        val p = glyphOnPlate()
        val r = ThemeOptimizer.optimize(p, budgetMs = 2_000)
        val t = ThemeRenderer.render(p, r.params)
        assertTrue("bar should be glyph: ${r.params}", t.tone[20 * n + 24] > 0.8f)
        assertTrue("plate should be plate: ${r.params}", t.tone[40 * n + 10] < 0.2f)
        assertTrue(r.score > 0.5f)
    }

    @Test fun optimizerBeatsDefaultOnPhoto() {
        val p = photo()
        val default = ThemeOptimizer.objective(p, ThemeParams(GlyphSource.FULL))
        val r = ThemeOptimizer.optimize(p, budgetMs = 2_000)
        assertTrue("default=$default tuned=${r.score}", r.score >= default)
    }

    @Test fun optimizerRespectsBudget() {
        var t = 0L
        val r = ThemeOptimizer.optimize(photo(), budgetMs = 50) { t += 10; t }
        assertNotNull(r.params)
        // Structural pass always runs (≤ 36 candidates + 1 initial); nothing beyond it once the budget is spent.
        assertTrue("evals=${r.evaluations}", r.evaluations <= 37)
    }

    @Test fun monochromePreferredWhenPresent() {
        val base = glyphOnPlate()
        val p = IconPlanes(n, base.mask, base.fullR, base.fullG, base.fullB, base.fullA, base.fgR, base.fgG, base.fgB, base.fgA, base.fgA!!.copyOf())
        val r = ThemeOptimizer.optimize(p, budgetMs = 2_000)
        // Designer glyph always wins, untuned (standard tinting), without running the search.
        assertEquals(ThemeParams.MONO, r.params)
        assertEquals(0, r.evaluations)
    }

    @Test fun backgroundRemovalDetectsSolidRim() {
        assertTrue(ThemeRenderer.hasSolidBackground(glyphOnPlate()))
    }

    /** Light disc subject (face) on a dark full-bleed background, or the reverse. */
    private fun subject(lightSubject: Boolean): IconPlanes {
        val m = circleMask()
        val l = FloatArray(n * n) { i ->
            val dx = i % n - n / 2f; val dy = i / n - n / 2f
            val inSubject = dx * dx + (dy - 3) * (dy - 3) < 11f * 11f || (i / n > 36 && kotlin.math.abs(dx) < 14)
            if (inSubject == lightSubject) 0.9f else 0.15f
        }
        val ones = FloatArray(n * n) { 1f }
        return IconPlanes(n, m, l, l, l, m.copyOf(), l, l, l, ones, null)
    }

    /** Mean themed luminance (0 = plate, 1 = glyph) of subject vs. background pixels. */
    private fun subjectVsBackground(p: IconPlanes, params: ThemeParams, lightSubject: Boolean): Pair<Float, Float> {
        val t = ThemeRenderer.render(p, params)
        var s = 0f; var sn = 0; var b = 0f; var bn = 0
        for (i in 0 until n * n) {
            if (p.mask[i] < 0.5f) continue
            val dx = i % n - n / 2f; val dy = i / n - n / 2f
            if (dx * dx + dy * dy > 18f * 18f) continue // ignore the plate rim
            if ((p.fullR[i] > 0.5f) == lightSubject) { s += t.tone[i]; sn++ } else { b += t.tone[i]; bn++ }
        }
        return s / sn to b / bn
    }

    private fun checkPolarity(lightSubject: Boolean, lightGlyph: Boolean) {
        val p = subject(lightSubject)
        val r = ThemeOptimizer.optimize(p, budgetMs = 3_000, lightGlyph = lightGlyph)
        val (subj, bg) = subjectVsBackground(p, r.params, lightSubject)
        // Themed luminance must follow the original: light subject stays lighter than its background.
        val subjLum = if (lightGlyph) subj else 1 - subj
        val bgLum = if (lightGlyph) bg else 1 - bg
        if (lightSubject) assertTrue("light subject, lightGlyph=$lightGlyph: $subjLum vs $bgLum ${r.params}", subjLum > bgLum + 0.2f)
        else assertTrue("dark subject, lightGlyph=$lightGlyph: $subjLum vs $bgLum ${r.params}", subjLum + 0.2f < bgLum)
    }

    @Test fun lightSubjectOnDark_darkMode() = checkPolarity(lightSubject = true, lightGlyph = true)
    @Test fun lightSubjectOnDark_lightMode() = checkPolarity(lightSubject = true, lightGlyph = false)
    @Test fun darkSubjectOnLight_darkMode() = checkPolarity(lightSubject = false, lightGlyph = true)
    @Test fun darkSubjectOnLight_lightMode() = checkPolarity(lightSubject = false, lightGlyph = false)

    @Test fun plateRimAlwaysPresent() {
        val p = subject(true)
        val t = ThemeRenderer.render(p, ThemeParams(GlyphSource.FULL, Extraction.LUMINANCE, invert = true, levels = 3))
        // A pixel just inside the mask edge must be plate (tone ~0).
        val edge = (n / 2) * n + 2
        assertTrue(p.mask[edge] > 0f)
        assertTrue("rim tone=${t.tone[edge]}", t.tone[edge] < 0.05f)
    }
}
