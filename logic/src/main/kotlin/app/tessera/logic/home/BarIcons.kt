package app.tessera.logic.home

import kotlin.math.pow

/**
 * Colour of the status and navigation bar icons: dark icons only where what is actually behind
 * the bar is light. The launcher window is transparent, so what is behind a bar is the wallpaper
 * with the launcher's own layers (the drawer's surface, the open folder's dim, a scrim) on top.
 *
 * Luminances are relative luminances (0 black, 1 white, as `Color.luminance()`); layers are
 * composited the way the screen does it, in sRGB, from the wallpaper upwards.
 */
object BarIcons {
    /**
     * Stand-in for a wallpaper Android says supports dark text: WallpaperColors sets that hint only
     * when the image's mean luminance is above 0.75 and it has almost no dark areas.
     */
    const val LIGHT_WALLPAPER = 0.8f

    /** Stand-in for any other wallpaper: Android shows light icons on it, so do we. */
    const val DARK_WALLPAPER = 0.05f

    /**
     * Relative luminance at which black and white icons have the same contrast ((L + 0.05) / 0.05 =
     * 1.05 / (L + 0.05)); above it dark icons read better.
     */
    const val EVEN_CONTRAST = 0.179f

    /** A layer over the wallpaper: its colour's luminance and how opaque it is right now. */
    data class Layer(val luminance: Float, val alpha: Float)

    /** Luminance of what is behind the bar: the wallpaper with [layers] (bottom first) on top. */
    fun behind(wallpaperDarkText: Boolean, layers: List<Layer>): Float =
        over(if (wallpaperDarkText) LIGHT_WALLPAPER else DARK_WALLPAPER, layers)

    /** Luminance of [layers] (bottom first) over a background of luminance [base]. */
    fun over(base: Float, layers: List<Layer>): Float {
        var srgb = toSrgb(base.coerceIn(0f, 1f))
        for (l in layers) {
            val a = l.alpha.coerceIn(0f, 1f)
            if (a > 0f) srgb += (toSrgb(l.luminance.coerceIn(0f, 1f)) - srgb) * a
        }
        return toLinear(srgb)
    }

    /** Whether the bar should show dark icons (Android's "light" bar appearance) over [luminance]. */
    fun darkIcons(luminance: Float): Boolean = luminance > EVEN_CONTRAST

    /** Shortcut: dark icons over the wallpaper with [layers] on top. */
    fun darkIcons(wallpaperDarkText: Boolean, layers: List<Layer>): Boolean = darkIcons(behind(wallpaperDarkText, layers))

    private fun toSrgb(l: Float): Float = if (l <= 0.0031308f) l * 12.92f else 1.055f * l.pow(1f / 2.4f) - 0.055f
    private fun toLinear(s: Float): Float = if (s <= 0.04045f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)
}
