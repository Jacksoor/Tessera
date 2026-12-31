package app.tessera.logic.icons

/**
 * Finds [ThemeParams] whose themed result looks most like the original (by [IconScore]), with a
 * light aesthetic prior: glyphs should be the minority of the plate (Material themed icons are a
 * glyph on a plate, not a filled plate), and designer monochrome layers get a bonus.
 *
 * Coarse grid over the discrete choices + threshold/gamma, then coordinate-descent refinement of
 * the continuous parameters, both under a wall-clock [budgetMs].
 */
object ThemeOptimizer {
    /** Bumped when tuned results must be redone (8: icon layers are drawn at their natural size, [LayerRaster]). */
    const val ALGORITHM_VERSION = 8

    data class Result(val params: ThemeParams, val score: Float, val evaluations: Int)

    /** Weight of the signed polarity term (decides invert vs. not reliably). */
    const val POLARITY_WEIGHT = 0.6f

    /**
     * Signed polarity: Pearson correlation between the original's luminance and the themed icon's
     * luminance in the current theme. [lightGlyph] = glyph is lighter than the plate (dark mode).
     * Themed luminance is linear in tone (plate → mid → glyph), so its sign follows the glyph/plate order.
     */
    fun polarity(p: IconPlanes, tone: FloatArray, lightGlyph: Boolean, origLum: FloatArray = p.fullLum()): Float {
        val inside = BooleanArray(p.n) { p.mask[it] > 0.5f }
        val r = IconScore.pearson(origLum, tone, inside)
        return if (lightGlyph) r else -r
    }

    fun objective(
        p: IconPlanes, params: ThemeParams,
        ref: IconScore.Reference = IconScore.reference(p.size, p.fullLum(), p.mask),
        lightGlyph: Boolean? = null,
        subject: ThemePrior.Subject? = null,
    ): Float {
        val t = ThemeRenderer.render(p, params)
        val s = IconScore.score(ref, t.tone, realMonochrome = false)
        var cov = 0f; var n = 0
        for (i in 0 until p.n) if (p.mask[i] > 0.5f) { n++; cov += t.tone[i] }
        val coverage = if (n == 0) 0f else cov / n
        var o = s - 0.35f * (coverage - 0.5f).coerceAtLeast(0f) // prefer glyph-on-plate over filled plates
        if (params.source == GlyphSource.MONOCHROME) o += 0.25f      // trust the app's designer
        if (params.levels == 3) o -= 0.02f                           // only use a mid tone when it pays off
        if (lightGlyph != null) {
            o += POLARITY_WEIGHT * polarity(p, t.tone, lightGlyph, ref.original)
            o += ThemePrior.score(params, t.tone, lightGlyph, subject ?: ThemePrior.subject(p))
        }
        return o
    }

    /**
     * Icons with a designer monochrome layer are never tuned: their auto result is always the app
     * glyph with standard Pixel-style tinting ([ThemeParams.MONO]); only a manual edit overrides it.
     */
    fun optimize(p: IconPlanes, budgetMs: Long = 120, lightGlyph: Boolean? = null, now: () -> Long = System::currentTimeMillis): Result {
        if (p.monoA != null) return Result(ThemeParams.MONO, Float.NaN, 0)
        val start = now()
        val ref = IconScore.reference(p.size, p.fullLum(), p.mask)
        val subj = ThemePrior.subject(p)
        var evals = 0
        var best = ThemeParams.MONO.takeIf { p.monoA != null } ?: ThemeParams(GlyphSource.FULL)
        var bestScore = objective(p, best, ref, lightGlyph, subj).also { evals++ }
        val solidBg = ThemeRenderer.hasSolidBackground(p)
        fun consider(c: ThemeParams) {
            if (!ThemeRenderer.available(p, c.source)) return
            val sc = objective(p, c.clamped(), ref, lightGlyph, subj); evals++
            if (sc > bestScore) { bestScore = sc; best = c.clamped() }
        }
        // Coarse grid. Pass 1 tries every structurally different choice at neutral threshold/gamma,
        // so even a tight budget explores sources/extractions/inversion/tones; pass 2 sweeps
        // threshold and gamma for the best structure found so far.
        val sources = listOf(GlyphSource.MONOCHROME, GlyphSource.FOREGROUND, GlyphSource.FULL).filter { ThemeRenderer.available(p, it) }
        val structures = buildList {
            for (src in sources) {
                val extractions = if (src == GlyphSource.MONOCHROME) listOf(Extraction.ALPHA) else listOf(Extraction.LUMINANCE, Extraction.ALPHA)
                for (ex in extractions) for (inv in listOf(false, true)) for (lv in listOf(2, 3))
                    for (bgRm in if (solidBg && src != GlyphSource.MONOCHROME) listOf(true, false) else listOf(false))
                        add(ThemeParams(src, ex, 0.5f, 0.06f, inv, lv, 1f, 1f, bgRm))
            }
        }
        for (c in structures) consider(c) // always: small (≤ 36) and decides the look
        // Tonal art: 3-tone candidates with band edges at subject luminance quantiles (soft edges).
        if (lightGlyph != null && subj.tonal) {
            for (c in structures) if (c.extraction == Extraction.LUMINANCE && c.levels == 3) {
                for ((d, l) in listOf(0.15f to 0.50f, 0.10f to 0.55f, 0.20f to 0.45f)) {
                    if (now() - start > budgetMs / 2) break
                    consider(ThemePrior.quantileCandidate(p, c.copy(softness = 0.15f), lightGlyph, subj, d, l))
                }
            }
        }
        val base = best
        sweep@ for (th in listOf(0.3f, 0.4f, 0.6f, 0.7f)) for (g in listOf(1f, 0.7f, 1.4f)) {
            if (now() - start > budgetMs * 3 / 4) break@sweep
            consider(base.copy(threshold = th, gamma = g))
        }
        // Local refinement of continuous parameters.
        var step = 1f
        while (now() - start < budgetMs && step > 0.12f) {
            val b = best
            listOf(
                b.copy(threshold = b.threshold + 0.08f * step), b.copy(threshold = b.threshold - 0.08f * step),
                b.copy(gamma = b.gamma * (1 + 0.25f * step)), b.copy(gamma = b.gamma / (1 + 0.25f * step)),
                b.copy(softness = b.softness + 0.04f * step), b.copy(softness = b.softness - 0.04f * step),
                b.copy(scale = b.scale + 0.06f * step), b.copy(scale = b.scale - 0.06f * step),
            ).forEach { if (now() - start < budgetMs) consider(it) }
            if (best == b) step /= 2
        }
        return Result(best, bestScore, evals)
    }
}
