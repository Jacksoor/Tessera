package app.tessera.launcher.ui.icons

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.graph
import app.tessera.launcher.util.StartupTrace
import app.tessera.launcher.ui.AppsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val LocalIconMode = compositionLocalOf { IconMode.THEMED }
val LocalIconColors = compositionLocalOf { IconColors(0xFF333333.toInt(), 0xFFFFFFFF.toInt()) }
val LocalAppsState = compositionLocalOf { AppsState() }

/** Material You colors for themed icons (Pixel style: tonal plate + accent glyph). */
@Composable
fun rememberIconColors(dark: Boolean): IconColors {
    val cs = MaterialTheme.colorScheme
    return remember(cs, dark) {
        // Mid tone (3-level icons) = the true midpoint, so tonal structure stays legible on the plate.
        // Dark plate is lifted toward the accent so it stays visible on dark drawer/wallpaper backgrounds.
        if (dark) IconColors(
            androidx.core.graphics.ColorUtils.blendARGB(cs.surfaceContainerHighest.toArgb(), cs.primary.toArgb(), 0.12f),
            cs.primary.toArgb(),
        )
        else IconColors(cs.primaryContainer.toArgb(), cs.onPrimaryContainer.toArgb())
    }
}

@Composable
fun AppIconImage(key: AppKey, size: Dp, modifier: Modifier = Modifier) {
    val apps = LocalAppsState.current
    val app = apps.byKey[key]
    AppIconImage(app, apps.overrides[key]?.customIconUri, size, modifier, apps.overrides[key]?.iconStyle)
}

@Composable
fun AppIconImage(app: AppInfo?, customUri: String?, size: Dp, modifier: Modifier = Modifier, styleOverride: String? = null) {
    val loader = LocalContext.current.graph.icons
    val mode = LocalIconMode.current
    val colors = LocalIconColors.current
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
    // Reading these states makes icons follow the theming policy / newly computed scores.
    // Recompose when tuned/manual theme params change.
    @Suppress("UNUSED_VARIABLE") val tuning = loader.scoreVersion
    val cacheKey = app?.let { loader.cacheKey(it, mode, colors, px, customUri, styleOverride) }
    val slot = app?.let { loader.slotKey(it, mode, colors, px, customUri) }
    // Exact hit (preloaded from disk or pre-warmed): drawn in the first frame, no state change.
    val exact = remember(cacheKey) { cacheKey?.let { loader.cached(it) } }
    // Per slot: what is on screen now. Survives key changes (new tuning), so an icon never goes
    // blank; starts from the slot's last bitmap (e.g. before a version bump) when there is no exact hit.
    var shown by remember(slot) { mutableStateOf<ImageBitmap?>(exact ?: slot?.let { loader.peekSlot(it) }) }
    if (exact != null && shown !== exact) shown = exact
    if (exact == null && app != null) {
        LaunchedEffect(cacheKey) {
            shown = withContext(Dispatchers.IO) { loader.load(app, mode, colors, px, customUri, styleOverride) }
        }
    }
    if (app != null) StartupTrace.icon("${app.key}@$px", shown != null)
    Box(modifier.size(size)) {
        androidx.compose.animation.Crossfade(targetState = shown, animationSpec = androidx.compose.animation.core.tween(180), label = "icon") { b ->
            if (b != null) Image(b, contentDescription = null, modifier = Modifier.fillMaxSize())
            // Nothing rendered yet: the plate alone, so the slot is never empty.
            else Box(Modifier.fillMaxSize().padding(size * 0.04f).background(androidx.compose.ui.graphics.Color(colors.background), androidx.compose.foundation.shape.CircleShape))
        }
    }
}

// White labels over the wallpaper: a tight key shadow plus a wide ambient one (drawn as two layers,
// like Launcher3) keep them readable on light wallpapers in both themes.
private val labelKeyShadow = Shadow(Color.Black.copy(alpha = 0.75f), offset = androidx.compose.ui.geometry.Offset(0f, 1.5f), blurRadius = 3f)
private val labelAmbientShadow = Shadow(Color.Black.copy(alpha = 0.55f), blurRadius = 10f)

/** Icon + optional label, as used in every grid cell. */
@Composable
fun LauncherIcon(
    icon: @Composable (Dp) -> Unit,
    label: String?,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    onWallpaper: Boolean = true,
    badge: Boolean = false,
    pressed: Boolean = false,
) {
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "press")
    Column(
        modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
            icon(iconSize)
            if (badge) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-2).dp)
                        .size(10.dp)
                        .background(MaterialTheme.colorScheme.tertiary, CircleShape)
                )
            }
        }
        if (label != null) {
            val base = TextStyle(
                fontSize = 12.sp,
                color = if (onWallpaper) Color.White else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            val labelText = @Composable { style: TextStyle ->
                Text(label, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp), contentAlignment = Alignment.Center) {
                if (onWallpaper) {
                    labelText(base.copy(shadow = labelAmbientShadow))
                    labelText(base.copy(shadow = labelKeyShadow))
                } else labelText(base)
            }
        }
    }
}

@Composable
fun ProvideIconTheme(mode: IconMode, dark: Boolean, apps: AppsState, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalIconMode provides mode,
        LocalIconColors provides rememberIconColors(dark),
        LocalAppsState provides apps,
        content = content,
    )
}
