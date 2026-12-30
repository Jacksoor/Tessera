package app.tessera.logic.home

/**
 * Wallpaper offsets for the home pages (WallpaperManager.setWallpaperOffsets): x runs from 0 on the
 * first page to 1 on the last one, 0.5 with a single page. Only real pages count, so the extra
 * "new page" of edit mode and overscroll past either end don't move the wallpaper.
 */
object WallpaperScroll {
    const val CENTRE = 0.5f

    /** Horizontal offset for [page] + [fraction] (the pager's offset towards the next page) of [pages]. */
    fun offset(page: Int, fraction: Float, pages: Int): Float {
        if (pages <= 1) return CENTRE
        return ((page + fraction) / (pages - 1)).coerceIn(0f, 1f)
    }

    /** Step between pages for setWallpaperOffsetSteps; 0 (no steps) with a single page. */
    fun step(pages: Int): Float = if (pages <= 1) 0f else 1f / (pages - 1)
}
