package app.tessera.logic.icons

/** Where the glyph comes from. */
enum class GlyphSource { MONOCHROME, FOREGROUND, FULL }

/** How a pixel's glyph intensity is measured. */
enum class Extraction { LUMINANCE, ALPHA }

/**
 * Parameters of a generated themed icon (plate + glyph [+ mid tone]).
 * Serialized as a compact string (see [encode]/[decode]) for storage in the DB / preferences.
 */
data class ThemeParams(
    val source: GlyphSource = GlyphSource.FOREGROUND,
    val extraction: Extraction = Extraction.LUMINANCE,
    /** Intensity threshold 0..1 where the glyph starts. */
    val threshold: Float = 0.5f,
    /** Soft-edge half width 0..0.3 (anti-aliasing / smooth tonal steps). */
    val softness: Float = 0.06f,
    /** false: dark source areas become glyph; true: light ones do (luminance), or transparent ones (alpha). */
    val invert: Boolean = false,
    /** 2 = plate + glyph; 3 = plate + mid + glyph (keeps shapes of photos/characters). */
    val levels: Int = 2,
    /** Intensity gamma 0.4..2.5 (contrast curve before thresholding). */
    val gamma: Float = 1f,
    /** Glyph scale around the centre 0.6..1.2 (1 = layer as designed). */
    val scale: Float = 1f,
    /** Treat source pixels close to the icon's border colour as plate (solid backgrounds). */
    val removeBackground: Boolean = false,
) {
    fun encode(): String = listOf(
        source.name, extraction.name, threshold, softness, invert, levels, gamma, scale, removeBackground,
    ).joinToString(";")

    fun clamped() = copy(
        threshold = threshold.coerceIn(0.02f, 0.98f),
        softness = softness.coerceIn(0f, 0.3f),
        levels = levels.coerceIn(2, 3),
        gamma = gamma.coerceIn(0.4f, 2.5f),
        scale = scale.coerceIn(0.6f, 1.2f),
    )

    companion object {
        /** Designer monochrome layer, drawn as-is (today's behaviour for apps that ship one). */
        val MONO = ThemeParams(GlyphSource.MONOCHROME, Extraction.ALPHA, threshold = 0.5f, softness = 0.25f)

        fun decode(s: String?): ThemeParams? = runCatching {
            val p = s!!.split(";")
            ThemeParams(
                GlyphSource.valueOf(p[0]), Extraction.valueOf(p[1]), p[2].toFloat(), p[3].toFloat(),
                p[4].toBooleanStrict(), p[5].toInt(), p[6].toFloat(), p[7].toFloat(), p[8].toBooleanStrict(),
            ).clamped()
        }.getOrNull()
    }
}
