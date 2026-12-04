package app.tessera.logic.icons

import kotlin.math.exp
import kotlin.math.ln

/**
 * A learned nudge for auto-tuned params, from the user's own hand edits: average delta of their
 * manual params against the auto result for the same apps (per theme). Applied to future auto
 * results once [MIN_EDITS] edits exist; capped so one odd edit can't wreck everything.
 * Deterministic: the same edits always give the same bias (see [key]).
 */
data class ThemeBias(
    val edits: Int = 0,
    val dThreshold: Float = 0f,
    val gammaRatio: Float = 1f,
    val dSoftness: Float = 0f,
    val flipInvert: Boolean = false,
    /** true: prefer 3 tones, false: prefer 2 tones, null: no preference. */
    val levels3: Boolean? = null,
) {
    val active get() = edits >= MIN_EDITS

    fun apply(p: ThemeParams): ThemeParams {
        if (!active || p.source == GlyphSource.MONOCHROME) return p
        return p.copy(
            threshold = p.threshold + dThreshold,
            gamma = p.gamma * gammaRatio,
            softness = p.softness + dSoftness,
            invert = if (flipInvert) !p.invert else p.invert,
            levels = when (levels3) { true -> 3; false -> 2; null -> p.levels },
        ).clamped()
    }

    /** Stable short identity for cache keys. */
    fun key(): String = if (!active) "none" else
        "e$edits,t${"%.3f".format(dThreshold)},g${"%.3f".format(gammaRatio)},s${"%.3f".format(dSoftness)},i$flipInvert,l$levels3"

    companion object {
        const val MIN_EDITS = 2
        const val MAX_D_THRESHOLD = 0.15f
        const val MIN_GAMMA_RATIO = 0.7f
        const val MAX_GAMMA_RATIO = 1.43f
        const val MAX_D_SOFTNESS = 0.1f
        val NONE = ThemeBias()

        /** [pairs] = (auto, manual) for each hand-edited app. Designer-glyph edits are ignored. */
        fun learn(pairs: List<Pair<ThemeParams, ThemeParams>>): ThemeBias {
            val ps = pairs.filter { (a, m) -> a.source != GlyphSource.MONOCHROME && m.source != GlyphSource.MONOCHROME }
            val n = ps.size
            if (n < MIN_EDITS) return ThemeBias(edits = n)
            val dt = ps.map { (a, m) -> m.threshold - a.threshold }.average().toFloat()
            val dg = ps.map { (a, m) -> ln(m.gamma.toDouble()) - ln(a.gamma.toDouble()) }.average()
            val ds = ps.map { (a, m) -> m.softness - a.softness }.average().toFloat()
            val flips = ps.count { (a, m) -> a.invert != m.invert }
            val to3 = ps.count { (a, m) -> a.levels == 2 && m.levels == 3 }
            val to2 = ps.count { (a, m) -> a.levels == 3 && m.levels == 2 }
            return ThemeBias(
                edits = n,
                dThreshold = dt.coerceIn(-MAX_D_THRESHOLD, MAX_D_THRESHOLD),
                gammaRatio = exp(dg).toFloat().coerceIn(MIN_GAMMA_RATIO, MAX_GAMMA_RATIO),
                dSoftness = ds.coerceIn(-MAX_D_SOFTNESS, MAX_D_SOFTNESS),
                flipInvert = flips * 2 > n,
                levels3 = when { to3 * 2 > n -> true; to2 * 2 > n -> false; else -> null },
            )
        }
    }
}
