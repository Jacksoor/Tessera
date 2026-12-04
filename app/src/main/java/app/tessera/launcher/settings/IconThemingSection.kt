package app.tessera.launcher.settings

import app.tessera.launcher.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.data.db.AppOverrideEntity
import app.tessera.launcher.data.settings.IconTheme
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.graph
import app.tessera.launcher.ui.icons.IconColors
import app.tessera.launcher.ui.icons.IconMode
import app.tessera.launcher.ui.icons.ThemeEditorDialog
import app.tessera.launcher.ui.icons.rememberIconColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Icons & theme: live preview of every app's icon (themed per app with its tuned or
 * custom parameters). Tap an icon to open the per-icon "Adjust theming" editor.
 * Placed inside the page's scrolling Column (no lazy containers).
 */
@Composable
fun IconThemingSection(s: LauncherSettings) {
    val ctx = LocalContext.current
    val g = ctx.graph
    val loader = g.icons
    val scope = rememberCoroutineScope()
    val apps by g.apps.apps.collectAsState()
    val overrides by g.db.overrides().observeAll().collectAsState(emptyList())
    LaunchedEffect(overrides) {
        loader.setManualParams(overrides.associate { "${it.componentKey}#${it.userSerial}" to it.themeParams })
    }

    @Suppress("UNUSED_VARIABLE") val v = loader.scoreVersion // recompose when tuning/overrides change
    val themed = s.iconTheme == IconTheme.THEMED
    val colors = rememberIconColors(isSystemInDarkTheme())
    LaunchedEffect(apps, colors) { loader.ensureTuned(apps, colors) }
    val visible = apps.filter { a -> overrides.none { it.componentKey == a.key.componentKey && it.userSerial == a.key.userSerial && it.hidden } }
    var editing by remember { mutableStateOf<AppInfo?>(null) }

    PreferenceGroup(stringResource(R.string.folder_settings_icon_preview), listOf(
        { i, l ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = GroupItemShape(i, l)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (themed) stringResource(R.string.icon_preview_themed)
                        else stringResource(R.string.icon_preview_off),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    val bias = loader.biasFor(colors)
                    if (themed && bias.active) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                pluralStringResource(R.plurals.icon_preview_bias, bias.edits, bias.edits),
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                            )
                            androidx.compose.material3.TextButton(onClick = { loader.resetBias() }) { Text(stringResource(R.string.action_reset)) }
                        }
                    }
                    visible.chunked(5).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { a ->
                                PreviewIcon(a, if (themed) IconMode.THEMED else IconMode.ORIGINAL, colors,
                                    custom = overrides.any { it.componentKey == a.key.componentKey && it.userSerial == a.key.userSerial && it.themeParams != null },
                                    modifier = Modifier.weight(1f)) { if (themed) editing = a }
                            }
                            repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        },
    ))

    editing?.let { app ->
        val ov = overrides.firstOrNull { it.componentKey == app.key.componentKey && it.userSerial == app.key.userSerial }
        ThemeEditorDialog(app, ov?.themeParams, onSave = { enc ->
            scope.launch(Dispatchers.IO) {
                val cur = ov ?: AppOverrideEntity(app.key.componentKey, app.key.userSerial)
                g.db.overrides().upsert(cur.copy(themeParams = enc))
            }
        }, onDismiss = { editing = null })
    }
}

@Composable
private fun PreviewIcon(app: AppInfo, mode: IconMode, colors: IconColors, custom: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val loader = LocalContext.current.graph.icons
    val px = with(LocalDensity.current) { 44.dp.roundToPx() }
    val key = loader.cacheKey(app, mode, colors, px, null)
    val bmp by produceState<ImageBitmap?>(loader.cached(key), key) {
        value = withContext(Dispatchers.IO) { loader.load(app, mode, colors, px, null) }
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            bmp?.let { Image(it, app.label, Modifier.size(44.dp)) }
        }
        Text(if (custom) stringResource(R.string.icon_preview_custom) else " ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
