package app.tessera.logic.home

import app.tessera.logic.home.BarIcons.Layer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarIconsTest {
    // Material surfaces: a light theme's surfaceContainerLow, a dark theme's
    private val lightSurface = 0.92f
    private val darkSurface = 0.012f

    @Test fun followsTheWallpaperNotTheTheme() {
        // the bug: light system theme over a dark wallpaper gave dark icons
        assertFalse(BarIcons.darkIcons(wallpaperDarkText = false, layers = emptyList()))
        assertTrue(BarIcons.darkIcons(wallpaperDarkText = true, layers = emptyList()))
    }

    @Test fun openDrawerFollowsItsSurface() {
        assertTrue(BarIcons.darkIcons(false, listOf(Layer(lightSurface, 0.97f))))
        assertFalse(BarIcons.darkIcons(true, listOf(Layer(darkSurface, 0.97f))))
    }

    @Test fun drawerSwitchesOnceWhileFading() {
        // the drawer fading in over a dark wallpaper: dark icons from some point on, never back
        var last = false
        var switches = 0
        for (i in 0..100) {
            val now = BarIcons.darkIcons(false, listOf(Layer(lightSurface, 0.97f * i / 100f)))
            if (now != last) switches++
            last = now
        }
        assertEquals(1, switches)
        assertTrue(last)
    }

    @Test fun dimOverALightWallpaper() {
        // the open folder's light dim (with blur) keeps a light wallpaper light; the strong one doesn't
        assertTrue(BarIcons.darkIcons(true, listOf(Layer(0f, 0.28f))))
        assertFalse(BarIcons.darkIcons(true, listOf(Layer(0f, 0.5f))))
        // a dim never makes a dark wallpaper light
        assertFalse(BarIcons.darkIcons(false, listOf(Layer(0f, 0.28f))))
    }

    @Test fun layersStackInOrder() {
        // a scrim over the drawer darkens the drawer, not the wallpaper below it
        val drawerThenScrim = BarIcons.behind(false, listOf(Layer(lightSurface, 1f), Layer(0f, 0.25f)))
        val scrimThenDrawer = BarIcons.behind(false, listOf(Layer(0f, 0.25f), Layer(lightSurface, 1f)))
        assertTrue(drawerThenScrim < scrimThenDrawer)
        assertEquals(lightSurface, scrimThenDrawer, 1e-4f)
    }

    @Test fun invisibleLayersChangeNothing() {
        assertEquals(BarIcons.behind(true, emptyList()), BarIcons.behind(true, listOf(Layer(0f, 0f), Layer(1f, -1f))), 1e-6f)
    }
}
