package app.tessera.launcher.ui

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import app.tessera.logic.home.BarIcons
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Status and navigation bar icon colours of the launcher. They follow what is actually behind the
 * bars ([BarIcons]): the wallpaper on the home screen, the drawer's surface, the open folder's dim
 * and so on, not the system theme. Settings and Feedback have their own opaque surfaces and keep
 * following their theme (enableEdgeToEdge).
 */
object SystemBars {
    /** Whether the home wallpaper supports dark text (WallpaperColors); kept current by MainActivity. */
    val wallpaperDarkText = MutableStateFlow(false)

    /**
     * A surface over the whole launcher that knows its own bar icons (the introduction). The newest
     * one wins while it is in the list; remove it when it goes and the launcher's own choice returns.
     */
    class Override(val darkIcons: Boolean)

    val overrides = mutableStateListOf<Override>()

    /** Luminance behind the status bar in the launcher window right now (sheets in their own windows add to it). */
    var launcherStatusLuminance by mutableFloatStateOf(BarIcons.DARK_WALLPAPER)
        private set

    /**
     * Whether [colors] (of the home wallpaper) support dark text. Null (a live wallpaper that doesn't
     * report colours) counts as dark: light icons, like Android's own default. Before Android 12 the
     * hint isn't readable; there the main colour's luminance decides.
     */
    fun supportsDarkText(colors: WallpaperColors?): Boolean = when {
        colors == null -> false
        Build.VERSION.SDK_INT >= 31 -> (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
        else -> colors.primaryColor.luminance() > 0.6f
    }

    /** The home wallpaper's colours: the system wallpaper's, else the lock screen's (a live wallpaper may report none). */
    fun wallpaperColors(wm: WallpaperManager): WallpaperColors? = runCatching {
        wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: wm.getWallpaperColors(WallpaperManager.FLAG_LOCK)
    }.getOrNull()

    /**
     * Keeps the launcher window's bar icons in step with what is behind each bar: [status] and [nav]
     * list the layers over the wallpaper (bottom first) and are read as snapshot state, so the icons
     * change in the frame the layers do.
     */
    @Composable
    fun LauncherWindowIcons(status: () -> List<BarIcons.Layer>, nav: () -> List<BarIcons.Layer>) {
        val window = LocalActivity.current?.window ?: return
        val view = LocalView.current
        val wallpaperDark = wallpaperDarkText.collectAsState()
        val statusLayers = rememberUpdatedState(status)
        val navLayers = rememberUpdatedState(nav)
        LaunchedEffect(window, view) {
            val controller = WindowCompat.getInsetsController(window, view)
            snapshotFlow {
                val statusLum = BarIcons.behind(wallpaperDark.value, statusLayers.value())
                val navLum = BarIcons.behind(wallpaperDark.value, navLayers.value())
                Triple(statusLum, navLum, overrides.lastOrNull())
            }.distinctUntilChanged().collect { (statusLum, navLum, override) ->
                launcherStatusLuminance = statusLum
                val darkStatus = override?.darkIcons ?: BarIcons.darkIcons(statusLum)
                val darkNav = override?.darkIcons ?: BarIcons.darkIcons(navLum)
                // set only on change: each set is a call into the window manager
                if (controller.isAppearanceLightStatusBars != darkStatus) controller.isAppearanceLightStatusBars = darkStatus
                if (controller.isAppearanceLightNavigationBars != darkNav) controller.isAppearanceLightNavigationBars = darkNav
            }
        }
    }

    /**
     * Bar icons for a ModalBottomSheet (its own full-screen window): Material picks them from the
     * theme, but above the sheet is its scrim over the launcher, until the sheet is pulled up under
     * the status bar. The navigation bar always sits on the sheet.
     */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun sheetProperties(
        sheetState: SheetState,
        containerColor: Color = BottomSheetDefaults.ContainerColor,
        scrimAlpha: Float = SHEET_SCRIM_ALPHA,
    ): ModalBottomSheetProperties {
        val statusPx = WindowInsets.statusBars.getTop(LocalDensity.current)
        val surface = containerColor.luminance()
        val underStatusBar by remember(sheetState, statusPx) {
            derivedStateOf { (runCatching { sheetState.requireOffset() }.getOrNull() ?: Float.MAX_VALUE) < statusPx / 2f }
        }
        val scrim = BarIcons.Layer(0f, scrimAlpha)
        val statusLayers = if (underStatusBar) listOf(scrim, BarIcons.Layer(surface, 1f)) else listOf(scrim)
        return ModalBottomSheetProperties(
            isAppearanceLightStatusBars = BarIcons.darkIcons(BarIcons.over(launcherStatusLuminance, statusLayers)),
            isAppearanceLightNavigationBars = BarIcons.darkIcons(surface),
        )
    }

    /** Material's sheet scrim: BottomSheetDefaults.ScrimColor is the theme's scrim (black) at 32 %. */
    private const val SHEET_SCRIM_ALPHA = 0.32f
}
