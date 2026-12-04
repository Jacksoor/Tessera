package app.tessera.logic.icons

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Recognizability of a themed icon versus its original, in [0, 1].
 *
 * Inputs are square images of side [size] as plain arrays (row-major):
 * - [original]: luminance 0..1 of the original icon as the user knows it (composited over a
 *   neutral plate), with [originalAlpha] 0..1 (pixels outside the icon shape are alpha 0);
 * - [glyph]: intensity 0..1 of the themed glyph (1 = drawn in the tint color, 0 = plate).
 *
 * The score combines edge-structure correlation (do the same outlines exist?) with a luminance
 * structural similarity (SSIM-style, sign-insensitive because themed glyphs may invert light and
 * dark), and penalises glyphs that are nearly empty or nearly a solid fill. Real monochrome layers
 * (made by the app's designer) are weighted up.
 */
object IconScore {
    const val ALGORITHM_VERSION = 3

    /**
     * @param originalChannels optional extra channels of the original (e.g. R, G, B 0..1). Edges are
     *   taken as the max gradient over luminance and these channels, so logos defined by color
     *   regions (not luminance) count as structure a themed glyph has to reproduce.
     */
    fun score(
        size: Int, original: FloatArray, originalAlpha: FloatArray, glyph: FloatArray, realMonochrome: Boolean,
        originalChannels: List<FloatArray> = emptyList(),
        colorEdgeWeight: Float = 1f,
        centerWeighted: Boolean = false,
        monoWeight: Float = 0.45f,
    ): Float {
        require(original.size == size * size && originalAlpha.size == size * size && glyph.size == size * size)
        require(originalChannels.all { it.size == size * size })
        val inside = BooleanArray(size * size) { originalAlpha[it] > 0.5f || glyph[it] > 0.02f }
        val n = inside.count { it }
        if (n == 0) return 0f

        val coverage = (0 until size * size).filter { inside[it] }.sumOf { glyph[it].toDouble() }.toFloat() / n
        val fill = fillFactor(coverage)

        var eo = sobel(size, original, inside)
        for (ch in originalChannels) {
            val e = sobel(size, ch, inside)
            eo = FloatArray(eo.size) { maxOf(eo[it], colorEdgeWeight * e[it]) }
        }
        // Optional Gaussian centre weighting: logos live in the middle, badges/banners at the rim.
        val w = FloatArray(size * size) { i ->
            if (!centerWeighted) 1f else {
                val dx = (i % size - size / 2f) / size; val dy = (i / size - size / 2f) / size
                exp(-(dx * dx + dy * dy) / (2 * 0.22f * 0.22f))
            }
        }
        val eg = sobel(size, glyph, inside)
        val edge = pearson(eo, eg, inside, w).coerceAtLeast(0f)
        val ssim = abs(globalSsim(original, glyph, inside, w))
        var s = (0.65f * edge + 0.35f * ssim) * fill
        if (realMonochrome) s = 1f - (1f - s) * monoWeight // designer-made glyphs get some benefit of the doubt
        return s.coerceIn(0f, 1f)
    }

    /** Original-side data precomputed once per icon (edges, mask), so many candidates score cheaply. */
    class Reference internal constructor(
        val size: Int, val original: FloatArray, val inside: BooleanArray, val edges: FloatArray,
    )

    fun reference(size: Int, original: FloatArray, originalAlpha: FloatArray): Reference {
        val inside = BooleanArray(size * size) { originalAlpha[it] > 0.5f }
        return Reference(size, original, inside, sobel(size, original, inside))
    }

    /** Same as [score] (luminance only, no centre weighting) against a precomputed [ref]. */
    fun score(ref: Reference, glyph: FloatArray, realMonochrome: Boolean, monoWeight: Float = 0.45f): Float {
        val n = ref.inside.count { it }
        if (n == 0) return 0f
        var cov = 0.0
        for (i in glyph.indices) if (ref.inside[i]) cov += glyph[i]
        val fill = fillFactor((cov / n).toFloat())
        if (fill == 0f) return if (realMonochrome) 1f - monoWeight else 0f
        val eg = sobel(ref.size, glyph, ref.inside)
        val edge = pearson(ref.edges, eg, ref.inside).coerceAtLeast(0f)
        val ssim = abs(globalSsim(ref.original, glyph, ref.inside))
        var s = (0.65f * edge + 0.35f * ssim) * fill
        if (realMonochrome) s = 1f - (1f - s) * monoWeight
        return s.coerceIn(0f, 1f)
    }

    /** 1 in the healthy range, falling smoothly to 0 for empty (<~3%) or solid (>~90%) glyphs. */
    fun fillFactor(coverage: Float): Float {
        val low = smoothstep(0.01f, 0.06f, coverage)
        val high = 1f - smoothstep(0.80f, 0.95f, coverage)
        return low * high
    }

    internal fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /** Sobel gradient magnitude, 0 outside [mask] and at the border. */
    internal fun sobel(size: Int, img: FloatArray, mask: BooleanArray): FloatArray {
        val out = FloatArray(size * size)
        for (y in 1 until size - 1) for (x in 1 until size - 1) {
            val i = y * size + x
            if (!mask[i]) continue
            fun p(dx: Int, dy: Int) = img[(y + dy) * size + (x + dx)]
            val gx = -p(-1, -1) - 2 * p(-1, 0) - p(-1, 1) + p(1, -1) + 2 * p(1, 0) + p(1, 1)
            val gy = -p(-1, -1) - 2 * p(0, -1) - p(1, -1) + p(-1, 1) + 2 * p(0, 1) + p(1, 1)
            out[i] = sqrt(gx * gx + gy * gy)
        }
        // Light blur so 1px misalignments (insets, anti-aliasing) still correlate.
        return blur(size, out)
    }

    private fun blur(size: Int, img: FloatArray): FloatArray {
        val out = FloatArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            var sum = 0f; var c = 0
            for (dy in -1..1) for (dx in -1..1) {
                val xx = x + dx; val yy = y + dy
                if (xx in 0 until size && yy in 0 until size) { sum += img[yy * size + xx]; c++ }
            }
            out[y * size + x] = sum / c
        }
        return out
    }

    internal fun pearson(a: FloatArray, b: FloatArray, mask: BooleanArray, w: FloatArray = FloatArray(a.size) { 1f }): Float {
        var n = 0.0; var sa = 0.0; var sb = 0.0
        for (i in a.indices) if (mask[i]) { n += w[i]; sa += w[i] * a[i]; sb += w[i] * b[i] }
        if (n < 1e-6) return 0f
        val ma = sa / n; val mb = sb / n
        var cov = 0.0; var va = 0.0; var vb = 0.0
        for (i in a.indices) if (mask[i]) {
            val da = a[i] - ma; val db = b[i] - mb
            cov += w[i] * da * db; va += w[i] * da * da; vb += w[i] * db * db
        }
        if (va < 1e-9 || vb < 1e-9) return 0f
        return (cov / sqrt(va * vb)).toFloat()
    }

    /** Single-window SSIM over the masked area (structure term can be negative for inversions). */
    internal fun globalSsim(a: FloatArray, b: FloatArray, mask: BooleanArray, w: FloatArray = FloatArray(a.size) { 1f }): Float {
        val c2 = 0.03 * 0.03
        var n = 0.0; var sa = 0.0; var sb = 0.0
        for (i in a.indices) if (mask[i]) { n += w[i]; sa += w[i] * a[i]; sb += w[i] * b[i] }
        if (n < 1e-6) return 0f
        val ma = sa / n; val mb = sb / n
        var cov = 0.0; var va = 0.0; var vb = 0.0
        for (i in a.indices) if (mask[i]) {
            val da = a[i] - ma; val db = b[i] - mb
            cov += w[i] * da * db; va += w[i] * da * da; vb += w[i] * db * db
        }
        cov /= n; va /= n; vb /= n
        // Contrast-structure part only: luminance level differs by design (tint vs original colors).
        return ((2 * cov + c2) / (va + vb + c2)).toFloat()
    }

    /** Maps the "Icon theming" slider (0 = keep originals, 1 = theme everything) to a score threshold. */
    fun thresholdForSlider(slider: Float): Float {
        val s = slider.coerceIn(0f, 1f)
        if (s >= 0.999f) return 0f
        if (s <= 0.001f) return 1.01f
        // Gentle curve: the middle of the slider sits around 0.45.
        return (1f - s).let { 1f / (1f + exp(-8f * (it - 0.5f))) }.coerceIn(0f, 1f)
    }
}
