package app.tessera.launcher.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

@Composable
fun TesseraTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= 31 ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        // Android 11 has no Material You colours: use Tessera's own palette instead
        Build.VERSION.SDK_INT < 31 -> if (darkTheme) TesseraDark else TesseraLight
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme) {
        // The launcher draws over the wallpaper without a root Surface, so LocalContentColor would stay
        // at its Color.Black default: any Text/Icon in a translucent container (whose contentColorFor()
        // falls back to LocalContentColor) turned black on dark surfaces. Default to onSurface instead.
        CompositionLocalProvider(LocalContentColor provides scheme.onSurface, content = content)
    }
}

// Tessera's fixed palette (Android 11, without Material You), taken from the mosaic app icon: teal as
// primary, sky blue as secondary, coral as tertiary, and neutrals tinted towards the icon's navy.

private val TesseraLight = lightColorScheme(
    primary = Color(0xFF006A60), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF9EF2E4), onPrimaryContainer = Color(0xFF00201C),
    inversePrimary = Color(0xFF53DBC9),
    secondary = Color(0xFF006590), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCAE6FF), onSecondaryContainer = Color(0xFF001E2E),
    tertiary = Color(0xFFA43C21), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDBD1), onTertiaryContainer = Color(0xFF3B0900),
    background = Color(0xFFF8F9FF), onBackground = Color(0xFF181C22),
    surface = Color(0xFFF8F9FF), onSurface = Color(0xFF181C22),
    surfaceVariant = Color(0xFFDEE3EB), onSurfaceVariant = Color(0xFF42474E),
    surfaceTint = Color(0xFF006A60),
    inverseSurface = Color(0xFF2D3138), inverseOnSurface = Color(0xFFEFF0F8),
    outline = Color(0xFF72777F), outlineVariant = Color(0xFFC2C7CF),
    surfaceBright = Color(0xFFF8F9FF), surfaceDim = Color(0xFFD8DAE2),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF2F3FB),
    surfaceContainer = Color(0xFFECEDF5), surfaceContainerHigh = Color(0xFFE6E8EF),
    surfaceContainerHighest = Color(0xFFE0E2EA),
)

private val TesseraDark = darkColorScheme(
    primary = Color(0xFF53DBC9), onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF005048), onPrimaryContainer = Color(0xFF9EF2E4),
    inversePrimary = Color(0xFF006A60),
    secondary = Color(0xFF8DCDFF), onSecondary = Color(0xFF00344E),
    secondaryContainer = Color(0xFF004C6E), onSecondaryContainer = Color(0xFFCAE6FF),
    tertiary = Color(0xFFFFB4A1), onTertiary = Color(0xFF5F1500),
    tertiaryContainer = Color(0xFF842510), onTertiaryContainer = Color(0xFFFFDBD1),
    background = Color(0xFF10131A), onBackground = Color(0xFFE0E2EC),
    surface = Color(0xFF10131A), onSurface = Color(0xFFE0E2EC),
    surfaceVariant = Color(0xFF42474E), onSurfaceVariant = Color(0xFFC2C7CF),
    surfaceTint = Color(0xFF53DBC9),
    inverseSurface = Color(0xFFE0E2EC), inverseOnSurface = Color(0xFF2D3138),
    outline = Color(0xFF8C9199), outlineVariant = Color(0xFF42474E),
    surfaceBright = Color(0xFF363940), surfaceDim = Color(0xFF10131A),
    surfaceContainerLowest = Color(0xFF0B0E15), surfaceContainerLow = Color(0xFF191C22),
    surfaceContainer = Color(0xFF1D2026), surfaceContainerHigh = Color(0xFF272A31),
    surfaceContainerHighest = Color(0xFF32353C),
)
