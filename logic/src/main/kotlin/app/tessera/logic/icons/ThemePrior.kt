package app.tessera.logic.icons

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Aesthetic prior for generated themed icons, on top of similarity ([IconScore]).
 *
 * Themed luminance L (0 = darkest tone, 1 = lightest) depends on the theme: in dark mode the glyph is
 * light and the plate dark, in light mode the reverse. Over the *subject* (the depicted thing, not a
 * plain backdrop or the plate rim) the prior
 * - penalises dark ink covering more than [INK_LIMIT] of the subject (heavy, harsh look);
 * - for tonal art (photos, characters) prefers a light-majority split of the subject's luminance
 *   into dark / mid / light bands ([TARGET_DARK], [TARGET_LIGHT]), so mid luminances such as red or
 *   brown hair land in the mid tone instead of the dark tone;
 * - mildly prefers softer edges.
 */
object ThemePrior {
    const val INK_LIMIT = 0.27f
    const val W_INK = 1.6f
    const val W_BANDS = 0.6f
    const val W_SOFT = 0.04f
    const val TARGET_DARK = 0.15f
    const val TARGET_LIGHT = 0.50f
    /** Subject luminance std above which the art counts as tonal (photo/character). */
    const val TONAL_STD = 0.14f

    class Subject(val inside: BooleanArray, val count: Int, val tonal: Boolean)

    /** Pixels of the depicted subject: foreground shape, or not-backdrop colour, inside the plate rim. */
    fun subject(p: IconPlanes): Subject {
        val s = p.size; val c = (s - 1) / 2f
        val inRim = BooleanArray(p.n) { i ->
            val dx = (i % s - c) / (s / 2f); val dy = (i / s - c) / (s / 2f)
            p.mask[i] > 0.5f && sqrt(dx * dx + dy * dy) < ThemeRenderer.PLATE_RIM_START
        }
        val rimCount = inRim.count { it }.coerceAtLeast(1)
        val fgCov = p.fgA?.let { a -> (0 until p.n).count { inRim[it] && a[it] > 0.5f }.toFloat() / rimCount } ?: 1f
        val bg = if (ThemeRenderer.hasSolidBackground(p)) ThemeRenderer.borderColor(p) else null
        val inside = BooleanArray(p.n) { i ->
            when {
                !inRim[i] -> false
                p.fgA != null && fgCov < 0.85f -> p.fgA[i] > 0.5f
                bg != null -> sqrt((p.fullR[i] - bg[0]).pow(2) + (p.fullG[i] - bg[1]).pow(2) + (p.fullB[i] - bg[2]).pow(2)) > 0.12f
                else -> true
            }
        }
        var n = inside.count { it }
        val use = if (n < rimCount / 20) inRim.also { n = rimCount } else inside
        val lum = p.fullLum()
        var sum = 0.0; var sq = 0.0
        for (i in 0 until p.n) if (use[i]) { sum += lum[i]; sq += lum[i] * lum[i] }
        val mean = sum / n.coerceAtLeast(1)
        val std = sqrt((sq / n.coerceAtLeast(1) - mean * mean).coerceAtLeast(0.0)).toFloat()
        return Subject(use, n, std > TONAL_STD)
    }

    /** Fractions of the subject in the dark (< 0.25), mid and light (> 0.75) themed-luminance bands. */
    fun bands(tone: FloatArray, lightGlyph: Boolean, subj: Subject): FloatArray {
        var d = 0; var m = 0; var l = 0
        for (i in tone.indices) if (subj.inside[i]) {
            val lv = if (lightGlyph) tone[i] else 1f - tone[i]
            when { lv < 0.25f -> d++; lv > 0.75f -> l++; else -> m++ }
        }
        val n = (d + m + l).coerceAtLeast(1).toFloat()
        return floatArrayOf(d / n, m / n, l / n)
    }

    /** Prior term to add to the objective (≤ small positive; mostly penalties). */
    fun score(params: ThemeParams, tone: FloatArray, lightGlyph: Boolean, subj: Subject): Float {
        if (params.source == GlyphSource.MONOCHROME) return 0f
        val b = bands(tone, lightGlyph, subj)
        var o = -W_INK * (b[0] - INK_LIMIT).coerceAtLeast(0f)
        if (subj.tonal) {
            val dev = abs(b[0] - TARGET_DARK) + abs(b[2] - TARGET_LIGHT) + abs(b[1] - (1 - TARGET_DARK - TARGET_LIGHT))
            o -= W_BANDS * dev / 2f
        }
        o += W_SOFT * (params.softness / 0.3f).coerceIn(0f, 1f)
        return o
    }

    /** q-quantile (0..1) of the subject's raw intensities. */
    fun quantile(v: FloatArray, subj: Subject, q: Float): Float {
        val xs = ArrayList<Float>(subj.count)
        for (i in v.indices) if (subj.inside[i] && !v[i].isNaN()) xs += v[i]
        if (xs.isEmpty()) return 0.5f
        xs.sort()
        return xs[((xs.size - 1) * q.coerceIn(0f, 1f)).toInt()]
    }

    /**
     * 3-tone candidate whose band edges sit at subject quantiles: [darkFrac] of the subject in the
     * dark tone and [lightFrac] in the light tone. Solves gamma and threshold so that, after the gamma
     * curve, the two quantiles land on threshold ∓ [ThemeRenderer.MID_SPREAD].
     */
    fun quantileCandidate(p: IconPlanes, base: ThemeParams, lightGlyph: Boolean, subj: Subject, darkFrac: Float, lightFrac: Float): ThemeParams {
        val v = ThemeRenderer.intensities(p, base)
        // High intensity = glyph tone; glyph is the light tone iff lightGlyph.
        val loQ = if (lightGlyph) darkFrac else lightFrac
        val hiQ = if (lightGlyph) 1f - lightFrac else 1f - darkFrac
        val a = quantile(v, subj, loQ).coerceIn(0.02f, 0.97f)
        val b = quantile(v, subj, hiQ).coerceIn(a + 0.01f, 0.98f)
        val want = 2 * ThemeRenderer.MID_SPREAD
        var bestG = 1f; var bestErr = Float.MAX_VALUE
        var g = 0.4f
        while (g <= 2.5f) {
            val err = abs(b.pow(g) - a.pow(g) - want) + 0.02f * abs(ln(g))
            if (err < bestErr) { bestErr = err; bestG = g }
            g += 0.02f
        }
        val th = (a.pow(bestG) + b.pow(bestG)) / 2f
        return base.copy(levels = 3, gamma = bestG, threshold = th).clamped()
    }
}
