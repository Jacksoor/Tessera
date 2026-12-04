package app.tessera.launcher.ui.menu

import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.graphics.drawable.toBitmap

data class MenuEntry(
    val label: String,
    val icon: ImageVector?,
    val onClick: () -> Unit,
)

data class ShortcutEntry(val info: ShortcutInfo)

/** Popup positioned above (or below) the anchor, horizontally centered and kept on screen. */
private class AnchorPositionProvider(val anchor: Rect, val marginPx: Int) : PopupPositionProvider {
    var above = true
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchor.center.x - popupContentSize.width / 2f).toInt()
            .coerceIn(marginPx, (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx))
        val yAbove = anchor.top.toInt() - popupContentSize.height - marginPx / 2
        val y = if (yAbove > marginPx * 3) yAbove.also { above = true }
        else (anchor.bottom.toInt() + marginPx / 2).also { above = false }
        return IntOffset(x, y)
    }
}

/**
 * Material You long-press menu (deep shortcuts on top, then actions). Springs out of the anchor.
 */
@Composable
fun ItemMenuPopup(
    anchor: Rect,
    title: String?,
    shortcuts: List<ShortcutInfo>,
    entries: List<MenuEntry>,
    onShortcut: (ShortcutInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val provider = remember(anchor) { AnchorPositionProvider(anchor, 24) }
    val state = remember { MutableTransitionState(false) }
    LaunchedEffect(Unit) { state.targetState = true }
    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        AnimatedVisibility(
            visibleState = state,
            enter = scaleIn(spring(dampingRatio = 0.7f, stiffness = 700f), initialScale = 0.6f,
                transformOrigin = TransformOrigin(0.5f, if (provider.above) 1f else 0f)) + fadeIn(),
            exit = scaleOut() + fadeOut(),
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp,
                shadowElevation = 8.dp,
                modifier = Modifier.widthIn(min = 200.dp, max = 300.dp),
            ) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    if (title != null) {
                        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    shortcuts.take(4).forEach { s -> ShortcutRow(s) { onShortcut(s); onDismiss() } }
                    if (shortcuts.isNotEmpty() && entries.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    entries.forEach { e ->
                        MenuRow(e.label, e.icon) { onDismiss(); e.onClick() }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutRow(info: ShortcutInfo, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val icon = remember(info.id) {
        runCatching {
            ctx.getSystemService(LauncherApps::class.java).getShortcutIconDrawable(info, ctx.resources.displayMetrics.densityDpi)
                ?.toBitmap(96, 96)?.asImageBitmap()
        }.getOrNull()
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Image(icon, null, Modifier.size(24.dp)) else Spacer(Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Text((info.shortLabel ?: info.longLabel ?: "").toString(), style = MaterialTheme.typography.bodyLarge, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun MenuRow(label: String, icon: ImageVector?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        else Spacer(Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
