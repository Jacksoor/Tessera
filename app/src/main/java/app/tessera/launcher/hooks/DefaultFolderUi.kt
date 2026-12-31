package app.tessera.launcher.hooks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import app.tessera.launcher.data.apps.AppKey

/** Minimal fallbacks; the features module replaces these via [LauncherHooks]. */
object DefaultFolderUi {
    @Composable
    fun Icon(p: FolderIconParams) {
        Box(
            Modifier.size(p.iconSizeDp.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val inner = p.iconSizeDp * 0.34f
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                p.slots.take(4).chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        row.forEach { p.appIcon(AppKey(it.componentKey, it.userSerial), inner) }
                    }
                }
            }
        }
    }

    @Composable
    fun Popup(p: FolderPopupParams) {
        // Full-size layer in root coordinates: dim + tap outside to dismiss.
        androidx.compose.runtime.DisposableEffect(Unit) {
            LauncherHooks.overlayDim.value = 0.3f
            onDispose { LauncherHooks.overlayDim.value = 0f }
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f))
                .pointerInput(Unit) { detectTapGestures { p.dismiss() } }
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 8.dp,
                modifier = Modifier.offset {
                    IntOffset((p.anchor.center.x - 150.dp.toPx()).toInt().coerceAtLeast(16),
                        (p.anchor.top - 260.dp.toPx()).toInt().coerceAtLeast(120))
                },
            ) {
                Column(Modifier.padding(16.dp).width(268.dp)) {
                    Text(p.folder.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        p.slots.forEach { s ->
                            val key = AppKey(s.componentKey, s.userSerial)
                            Column(
                                Modifier.width(60.dp).clickable { p.launch(key); p.dismiss() },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                p.appIcon(key, 48f)
                                Text(p.appLabel(key), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
