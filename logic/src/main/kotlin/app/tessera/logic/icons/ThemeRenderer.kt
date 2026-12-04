package app.tessera.logic.icons

import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Source planes of one icon, all square [size]×[size], row-major, values 0..1.
 * Colour planes are straight (non-premultiplied) RGB; alpha planes are coverage.
 * The foreground/monochrome layers are sampled like adaptive layers (108dp, inner 72dp visible),
 * i.e. already cropped to the visible area by the caller.
 */
class IconPlanes(
    val size: Int,
    /** Icon shape (system mask) coverage. */
    val mask: FloatArray,
    /** The original icon as shown (background + foreground, or legacy icon), inside the mask. */
    val fullR: FloatArray, val fullG: FloatArray, val fullB: FloatArray, val fullA: FloatArray,
    /** Adaptive foreground layer alone (null for legacy icons). */
    val fgR: FloatArray?, val fgG: FloatArray?, val fgB: FloatArray?, val fgA: FloatArray?,
    /** Designer monochrome layer alpha (null if the app ships none). */
    val monoA: FloatArray?,
) {
    val n get() = size * size
    fun fullLum() = FloatArray(n) { lum(fullR[it], fullG[it], fullB[it]) }

    companion object {
        fun lum(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b
    }
}

/**
 * Turns [IconPlanes] + [ThemeParams] into a tone map: 0 = plate, 1 = glyph (and 0.5 = mid tone when
 * levels = 3), plus coverage alpha (the icon shape). Pure; the app maps tones to palette colours.
 */
object ThemeRenderer {

    class Tones(val size: Int, val tone: FloatArray, val levels: Int)

    /** Normalised radius where content fades back to the plate (keeps a uniform plate ring). */
    const val PLATE_RIM_START = 0.86f
    const val PLATE_RIM_END = 0.92f

    /** In 3-tone mode the mid band spans threshold ± MID_SPREAD (in intensity after gamma). */
    const val MID_SPREAD = 0.18f

    /**
     * Raw glyph intensity per pixel (before gamma/quantization, scale 1, background removal applied),
     * NaN outside the mask. Used to place thresholds at quantiles of the subject.
     */
    fun intensities(p: IconPlanes, params: ThemeParams): FloatArray {
        val prm = params.clamped()
        val src = if (available(p, prm.source)) prm.source else GlyphSource.FULL
        val bg = if (prm.removeBackground) borderColor(p) else null
        return FloatArray(p.n) { j ->
            if (p.mask[j] <= 0.5f) Float.NaN else {
                var v = intensity(p, src, prm, j)
                if (bg != null) {
                    val (r, g, b) = colorAt(p, src, j)
                    val d = sqrt((r - bg[0]) * (r - bg[0]) + (g - bg[1]) * (g - bg[1]) + (b - bg[2]) * (b - bg[2]))
                    v *= smoothstep(0.06f, 0.16f, d)
                }
                v.coerceIn(0f, 1f)
            }
        }
    }

    fun available(p: IconPlanes, source: GlyphSource) = when (source) {
        GlyphSource.MONOCHROME -> p.monoA != null
        GlyphSource.FOREGROUND -> p.fgA != null
        GlyphSource.FULL -> true
    }

    fun render(p: IconPlanes, params: ThemeParams): Tones {
        val s = p.size
        val prm = params.clamped()
        val src = if (available(p, prm.source)) prm.source else GlyphSource.FULL
        val bg = if (prm.removeBackground) borderColor(p) else null
        val out = FloatArray(p.n)
        val c = (s - 1) / 2f
        for (y in 0 until s) for (x in 0 until s) {
            val i = y * s + x
            if (p.mask[i] <= 0f) continue
            // Inverse-scale sample position around the centre (nearest neighbour is enough at icon sizes).
            val sx = ((x - c) / prm.scale + c).toInt()
            val sy = ((y - c) / prm.scale + c).toInt()
            if (sx !in 0 until s || sy !in 0 until s) continue
            val j = sy * s + sx
            var v = intensity(p, src, prm, j)
            if (bg != null) {
                val (r, g, b) = colorAt(p, src, j)
                val d = sqrt((r - bg[0]) * (r - bg[0]) + (g - bg[1]) * (g - bg[1]) + (b - bg[2]) * (b - bg[2]))
                v *= smoothstep(0.06f, 0.16f, d)
            }
            v = v.coerceIn(0f, 1f).pow(prm.gamma)
            // Thin plate rim: every themed icon keeps the same plate silhouette, even when the
            // content (photos, full-bleed art) would otherwise reach the mask edge in glyph tone.
            val dx = (x - c) / (s / 2f); val dy = (y - c) / (s / 2f)
            val rim = 1f - smoothstep(PLATE_RIM_START, PLATE_RIM_END, sqrt(dx * dx + dy * dy))
            out[i] = quantize(v, prm) * rim * p.mask[i]
        }
        return Tones(s, out, prm.levels)
    }

    private fun intensity(p: IconPlanes, src: GlyphSource, prm: ThemeParams, j: Int): Float = when (src) {
        GlyphSource.MONOCHROME -> p.monoA!![j].let { if (prm.invert) 1f - it else it }
        GlyphSource.FOREGROUND, GlyphSource.FULL -> {
            val a = if (src == GlyphSource.FOREGROUND) p.fgA!![j] else p.fullA[j]
            when (prm.extraction) {
                Extraction.ALPHA -> if (prm.invert) 1f - a else a
                Extraction.LUMINANCE -> {
                    val (r, g, b) = colorAt(p, src, j)
                    val l = IconPlanes.lum(r, g, b)
                    a * (if (prm.invert) l else 1f - l)
                }
            }
        }
    }

    private fun colorAt(p: IconPlanes, src: GlyphSource, j: Int): Triple<Float, Float, Float> =
        if (src == GlyphSource.FOREGROUND && p.fgR != null) Triple(p.fgR[j], p.fgG!![j], p.fgB!![j])
        else Triple(p.fullR[j], p.fullG[j], p.fullB[j])

    private fun quantize(v: Float, prm: ThemeParams): Float {
        val e = prm.softness.coerceAtLeast(0.005f)
        return if (prm.levels == 2) smoothstep(prm.threshold - e, prm.threshold + e, v)
        else {
            // Two steps around the threshold: plate -> mid -> glyph.
            val lo = (prm.threshold - MID_SPREAD).coerceAtLeast(0.02f)
            val hi = (prm.threshold + MID_SPREAD).coerceAtMost(0.98f)
            0.5f * smoothstep(lo - e, lo + e, v) + 0.5f * smoothstep(hi - e, hi + e, v)
        }
    }

    /** Median colour of the original along the inside of the mask's rim (the "background"). */
    fun borderColor(p: IconPlanes): FloatArray {
        val s = p.size
        val rs = ArrayList<Float>(); val gs = ArrayList<Float>(); val bs = ArrayList<Float>()
        for (y in 0 until s) for (x in 0 until s) {
            val i = y * s + x
            if (p.mask[i] <= 0.5f) continue
            val rim = listOf(x - 2 to y, x + 2 to y, x to y - 2, x to y + 2).any { (xx, yy) ->
                xx !in 0 until s || yy !in 0 until s || p.mask[yy * s + xx] <= 0.5f
            }
            if (rim) { rs += p.fullR[i]; gs += p.fullG[i]; bs += p.fullB[i] }
        }
        if (rs.isEmpty()) return floatArrayOf(1f, 1f, 1f)
        fun med(a: ArrayList<Float>) = a.sorted()[a.size / 2]
        return floatArrayOf(med(rs), med(gs), med(bs))
    }

    /** True if the rim is (nearly) one colour, i.e. background removal makes sense. */
    fun hasSolidBackground(p: IconPlanes): Boolean {
        val bg = borderColor(p)
        val s = p.size
        var n = 0; var close = 0
        for (y in 0 until s) for (x in 0 until s) {
            val i = y * s + x
            if (p.mask[i] <= 0.5f) continue
            val rim = listOf(x - 2 to y, x + 2 to y, x to y - 2, x to y + 2).any { (xx, yy) ->
                xx !in 0 until s || yy !in 0 until s || p.mask[yy * s + xx] <= 0.5f
            }
            if (!rim) continue
            n++
            val d = sqrt((p.fullR[i] - bg[0]).pow(2) + (p.fullG[i] - bg[1]).pow(2) + (p.fullB[i] - bg[2]).pow(2))
            if (d < 0.08f) close++
        }
        return n > 0 && close >= n * 0.8f
    }

    internal fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }
}
