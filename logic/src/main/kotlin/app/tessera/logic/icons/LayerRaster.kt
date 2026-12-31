package app.tessera.logic.icons

/**
 * How an icon layer gets to a small size. A drawable's own insets and paddings are often fixed in
 * dp, not relative to its bounds (Drive's monochrome layer is an `<inset>` of 26 dp on each side of
 * the 108 dp layer): drawn straight into small bounds they swallow its content, and a folder preview
 * shows an empty plate. So a layer is drawn at least at its natural size and then scaled down, in
 * halving steps so a large reduction still averages every pixel (one bilinear step from 300 px to
 * 40 px would skip most of them).
 */
object LayerRaster {
    /** Size to draw a layer at for [target] px: its [natural] size when that is larger. */
    fun drawSize(target: Int, natural: Int): Int = maxOf(target, natural)

    /**
     * Intermediate sizes from [from] px down towards [to] px, each half the one before, as long as
     * it stays at least [to]; the last step to [to] itself is left to the caller. Empty when [from]
     * is less than twice [to].
     */
    fun halvings(from: Int, to: Int): List<Int> {
        if (to <= 0) return emptyList()
        val out = ArrayList<Int>()
        var s = from
        while (s / 2 >= to) {
            s /= 2
            out += s
        }
        return out
    }
}
