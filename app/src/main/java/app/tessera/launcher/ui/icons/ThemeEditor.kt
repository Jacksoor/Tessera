package app.tessera.launcher.ui.icons

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.logic.icons.Extraction
import app.tessera.logic.icons.GlyphSource
import app.tessera.logic.icons.IconPlanes
import app.tessera.logic.icons.ThemeParams
import app.tessera.logic.icons.ThemeRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * "Adjust theming" editor for one app: original and themed result side by side (large), controls
 * for every [ThemeParams] field, and "Auto" to go back to the tuned values.
 * [onSave] gets the encoded params, or null for Auto.
 */
@Composable
fun ThemeEditorDialog(app: AppInfo, manual: String?, onSave: (String?) -> Unit, onDismiss: () -> Unit) {
    val loader = LocalContext.current.graph.icons
    val colors = rememberIconColors(isSystemInDarkTheme())
    val px = with(LocalDensity.current) { 140.dp.roundToPx() }
    var auto by remember { mutableStateOf(manual == null) }
    var params by remember { mutableStateOf(ThemeParams.decode(manual) ?: loader.paramsFor(app, colors)) }
    val planes by produceState<IconPlanes?>(null, app.key) { value = withContext(Dispatchers.IO) { loader.planes(app, px) } }
    val original by produceState<ImageBitmap?>(null, app.key) { value = withContext(Dispatchers.IO) { loader.loadOriginal(app, px) } }
    val themed by produceState<ImageBitmap?>(null, planes, params, colors) {
        val p = planes ?: return@produceState
        value = withContext(Dispatchers.Default) { loader.paint(ThemeRenderer.render(p, params), p.mask, colors).asImageBitmap() }
    }
    fun set(p: ThemeParams) { params = p.clamped(); auto = false }

    // Shake reports taken while this editor is open include the exact numbers.
    val latestParams by androidx.compose.runtime.rememberUpdatedState(params)
    val latestAuto by androidx.compose.runtime.rememberUpdatedState(auto)
    androidx.compose.runtime.DisposableEffect(app.key, colors) {
        LauncherHooks.reportExtras["icon_editor"] = {
            listOf(
                "Adjust theming: ${app.label} (${app.packageName}), theme ${if (loader.lightGlyph(colors)) "dark" else "light"}",
                "Theme params auto (raw): ${loader.tunedParams(app, colors)?.encode() ?: "not tuned yet"}",
                "Theme params auto (with bias): ${loader.autoParams(app, colors)?.encode() ?: "-"}",
                "Theme params current: ${latestParams.encode()}${if (latestAuto) " (Auto)" else " (Custom)"}",
                "Theme params saved manual: ${manual ?: "none"}",
                "Theme bias: ${loader.biasFor(colors).key()}",
            )
        }
        onDispose { LauncherHooks.reportExtras.remove("icon_editor") }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.padding(16.dp).fillMaxWidth()) {
            Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.theme_editor_title), style = MaterialTheme.typography.titleLarge)
                Text(app.label + " · " + if (auto) stringResource(R.string.theme_editor_auto) else stringResource(R.string.theme_editor_custom), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Preview(stringResource(R.string.theme_editor_original), original)
                    Preview(stringResource(R.string.theme_editor_themed), themed)
                }
                Spacer(Modifier.height(16.dp))

                Label(stringResource(R.string.theme_editor_source))
                Segments(
                    listOfNotNull(
                        (GlyphSource.MONOCHROME to stringResource(R.string.theme_editor_source_glyph)).takeIf { planes?.monoA != null },
                        (GlyphSource.FOREGROUND to stringResource(R.string.theme_editor_source_foreground)).takeIf { planes?.fgA != null },
                        GlyphSource.FULL to stringResource(R.string.theme_editor_source_full),
                    ), params.source,
                ) { set(params.copy(source = it)) }
                if (params.source != GlyphSource.MONOCHROME) {
                    Label(stringResource(R.string.theme_editor_glyph_from))
                    Segments(listOf(Extraction.LUMINANCE to stringResource(R.string.theme_editor_brightness), Extraction.ALPHA to stringResource(R.string.theme_editor_shape)), params.extraction) {
                        set(params.copy(extraction = it))
                    }
                }
                Label(stringResource(R.string.theme_editor_tones))
                Segments(listOf(2 to pluralStringResource(R.plurals.theme_editor_tones_n, 2, 2), 3 to pluralStringResource(R.plurals.theme_editor_tones_n, 3, 3)), params.levels) { set(params.copy(levels = it)) }
                Toggle(stringResource(R.string.theme_editor_invert), params.invert) { set(params.copy(invert = it)) }
                if (params.source != GlyphSource.MONOCHROME) Toggle(stringResource(R.string.theme_editor_remove_background), params.removeBackground) {
                    set(params.copy(removeBackground = it))
                }
                SliderRow(stringResource(R.string.theme_editor_threshold), params.threshold, 0.02f..0.98f) { set(params.copy(threshold = it)) }
                SliderRow(stringResource(R.string.theme_editor_soft_edges), params.softness, 0f..0.3f) { set(params.copy(softness = it)) }
                SliderRow(stringResource(R.string.theme_editor_contrast), params.gamma, 0.4f..2.5f) { set(params.copy(gamma = it)) }
                SliderRow(stringResource(R.string.theme_editor_size), params.scale, 0.6f..1.2f) { set(params.copy(scale = it)) }

                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        auto = true
                        params = loader.autoParams(app, colors) ?: params
                    }) { Text(stringResource(R.string.theme_editor_auto)) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onSave(if (auto) null else params.encode()); onDismiss() }) { Text(stringResource(R.string.action_save)) }
                }
            }
        }
    }
}

@Composable
private fun Preview(title: String, bmp: ImageBitmap?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) { bmp?.let { Image(it, title, Modifier.size(120.dp)) } }
        Text(title, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Label(t: String) {
    Text(t, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

@Composable
private fun <T> Segments(opts: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        opts.forEachIndexed { i, (v, l) ->
            SegmentedButton(selected = selected == v, onClick = { onSelect(v) },
                shape = SegmentedButtonDefaults.itemShape(i, opts.size)) { Text(l, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun Toggle(t: String, v: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Switch(v, onChange)
    }
}

@Composable
private fun SliderRow(t: String, v: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.padding(top = 6.dp)) {
        Row {
            Text(t, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("${(v * 100).roundToInt() / 100f}", style = MaterialTheme.typography.labelMedium)
        }
        Slider(v, onChange, valueRange = range)
    }
}
