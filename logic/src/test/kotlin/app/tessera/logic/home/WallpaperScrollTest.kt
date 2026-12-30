package app.tessera.logic.home

import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperScrollTest {
    private val eps = 1e-5f

    @Test fun firstAndLastPage() {
        assertEquals(0f, WallpaperScroll.offset(0, 0f, 3), eps)
        assertEquals(0.5f, WallpaperScroll.offset(1, 0f, 3), eps)
        assertEquals(1f, WallpaperScroll.offset(2, 0f, 3), eps)
    }

    @Test fun followsTheSwipe() {
        assertEquals(0.25f, WallpaperScroll.offset(0, 0.5f, 3), eps)
        assertEquals(0.75f, WallpaperScroll.offset(2, -0.5f, 3), eps)
    }

    @Test fun singlePageStaysCentred() {
        assertEquals(0.5f, WallpaperScroll.offset(0, 0.3f, 1), eps)
        assertEquals(0f, WallpaperScroll.step(1), eps)
    }

    @Test fun editModePageAndOverscrollStayInRange() {
        // edit mode adds a 4th page to 3 real ones: it stays at the last real page's offset
        assertEquals(1f, WallpaperScroll.offset(3, 0f, 3), eps)
        assertEquals(1f, WallpaperScroll.offset(2, 0.4f, 3), eps)
        assertEquals(0f, WallpaperScroll.offset(0, -0.4f, 3), eps)
    }

    @Test fun steps() {
        assertEquals(0.5f, WallpaperScroll.step(3), eps)
        assertEquals(1f, WallpaperScroll.step(2), eps)
    }
}
