package app.tessera.launcher.ui.edit

import androidx.compose.ui.platform.LocalResources
import app.tessera.launcher.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.data.db.ItemType
import app.tessera.launcher.data.db.ScreenEntity
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.ui.AppsState
import app.tessera.launcher.ui.LauncherViewModel
import app.tessera.launcher.ui.grid.CellGrid
import app.tessera.launcher.ui.grid.CellRect
import app.tessera.launcher.ui.grid.GridGeometry
import app.tessera.launcher.ui.home.rect
import app.tessera.launcher.ui.icons.AppIconImage
import app.tessera.launcher.ui.icons.ThemeEditorDialog
import app.tessera.launcher.ui.icons.LauncherIcon
import app.tessera.launcher.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Custom label + custom icon for an app. */
@Composable
fun EditAppDialog(key: AppKey, apps: AppsState, onSave: (label: String?, iconUri: String?) -> Unit, onSaveTheme: (String?) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val ov = apps.overrides[key]
    var label by remember { mutableStateOf(ov?.customLabel ?: "") }
    var iconUri by remember { mutableStateOf(ov?.customIconUri) }
    var editingTheme by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            // Copy now, while the picker's read grant is valid: the icon must not depend on another
            // app's grant or on the source file staying put (a lost grant used to blank the icon on
            // the next colour change).
            val ref = withContext(Dispatchers.IO) { ctx.graph.customIcons.importImage(uri.toString(), key) }
            if (ref != null) iconUri = ref
            else android.widget.Toast.makeText(ctx, res.getString(R.string.toast_image_unreadable), android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_app_title)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AppIconImage(apps.byKey[key], iconUri, 72.dp)
                Spacer(Modifier.height(12.dp))
                if (iconUri == null && apps.byKey[key] != null) {
                    OutlinedButton(onClick = { editingTheme = true }) {
                        Text(if (ov?.themeParams != null) stringResource(R.string.edit_app_adjust_theming_custom) else stringResource(R.string.theme_editor_title))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.edit_app_choose_icon)) }
                    if (iconUri != null) TextButton(onClick = { iconUri = null }) { Text(stringResource(R.string.edit_app_reset_icon)) }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.edit_app_label)) },
                    placeholder = { Text(apps.byKey[key]?.label ?: "") },
                    singleLine = true,
                )
            }
        },
        confirmButton = { Button(onClick = { onSave(label, iconUri); onDismiss() }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (editingTheme) apps.byKey[key]?.let { info ->
        ThemeEditorDialog(info, ov?.themeParams, onSave = onSaveTheme, onDismiss = { editingTheme = false })
    }
}

/** Rows/columns editor for one home screen with a live preview of that screen's items. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GridEditorSheet(screen: ScreenEntity, items: List<HomeItemEntity>, settings: LauncherSettings, onApply: (rows: Int, cols: Int) -> Unit, onDismiss: () -> Unit) {
    var rows by remember { mutableIntStateOf(screen.rows) }
    var cols by remember { mutableIntStateOf(screen.cols) }
    val misfits = items.count { !it.rect().fitsIn(cols, rows) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, properties = app.tessera.launcher.ui.SystemBars.sheetProperties(sheet)) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding()) {
            Text(stringResource(R.string.page_grid_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            // Live preview
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth(0.62f).aspectRatio(0.56f).align(Alignment.CenterHorizontally),
            ) {
                Box(Modifier.padding(10.dp)) {
                    GridLines(rows, cols)
                    CellGrid(rows, cols, items.filter { it.rect().fitsIn(cols, rows) }, key = { it.id }, cell = { it.rect() },
                        modifier = Modifier.fillMaxSize()) { item ->
                        PreviewItem(item, settings)
                    }
                }
            }
            if (misfits > 0) {
                Text(pluralStringResource(R.plurals.page_grid_misfits, misfits, misfits), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp).align(Alignment.CenterHorizontally))
            }
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.page_grid_columns, cols), style = MaterialTheme.typography.titleSmall)
            Slider(value = cols.toFloat(), onValueChange = { cols = it.roundToInt() }, valueRange = 2f..10f, steps = 7)
            Text(stringResource(R.string.page_grid_rows, rows), style = MaterialTheme.typography.titleSmall)
            Slider(value = rows.toFloat(), onValueChange = { rows = it.roundToInt() }, valueRange = 2f..12f, steps = 9)
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onApply(rows, cols); onDismiss() }) { Text(stringResource(R.string.action_apply)) }
            }
        }
    }
}

@Composable
private fun GridLines(rows: Int, cols: Int) {
    val c = MaterialTheme.colorScheme.outlineVariant
    CellGrid(rows, cols, (0 until rows * cols).toList(), key = { it }, cell = { CellRect(it % cols, it / cols) },
        modifier = Modifier.fillMaxSize(), animateMoves = false) {
        Box(Modifier.fillMaxSize().padding(3.dp).border(1.dp, c.copy(alpha = 0.5f), RoundedCornerShape(10.dp)))
    }
}

@Composable
private fun PreviewItem(item: HomeItemEntity, settings: LauncherSettings) {
    when (item.type) {
        ItemType.APP, ItemType.SHORTCUT -> item.componentKey?.let { ck ->
            LauncherIcon(icon = { AppIconImage(AppKey(ck, item.userSerial), 28.dp) }, label = null, iconSize = 28.dp)
        }
        ItemType.FOLDER -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(28.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape))
        }
        ItemType.WIDGET -> Box(Modifier.fillMaxSize().padding(3.dp).background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(10.dp)))
    }
    @Suppress("UNUSED_EXPRESSION") settings
}

/**
 * Free resize/move frame over a widget. Snaps to cells; provider min/max are ignored.
 * The item is updated live while dragging.
 */
/** Alpha of the black scrim around the widget being resized (the bar icons follow it). */
const val WIDGET_RESIZE_SCRIM = 0.25f

@Composable
fun WidgetResizeOverlay(item: HomeItemEntity, geometry: GridGeometry?, vm: LauncherViewModel, onDone: () -> Unit) {
    geometry ?: return
    val density = LocalDensity.current
    val rect = geometry.rectOf(item.rect())
    val primary = MaterialTheme.colorScheme.primary
    var padding by remember(item.id) { mutableFloatStateOf(item.widgetPaddingDp.toFloat()) }
    val tuning = app.tessera.launcher.hooks.WidgetTuning
    var scale by remember(item.id) { mutableFloatStateOf(tuning.scale(item.appWidgetId)) }
    val pulse by animateFloatAsState(1f, spring(), label = "frame")

    val latest by rememberUpdatedState(item)
    fun tryApply(r: CellRect) {
        val it = latest
        if (r != it.rect() && r.spanX >= 1 && r.spanY >= 1 && vm.isFree(it.container, r, it.id)) {
            vm.updateItem(it.copy(cellX = r.x, cellY = r.y, spanX = r.spanX, spanY = r.spanY))
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { detectDragGestures { _, _ -> } }) {
        // Scrim tap area: anything outside the frame finishes.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = WIDGET_RESIZE_SCRIM)).pointerInput(Unit) {
            detectTapGestures { onDone() }
        })
        val wDp = with(density) { rect.width.toDp() }
        val hDp = with(density) { rect.height.toDp() }
        // Frame = the widget's exact rect (drag inside to move).
        val cur by rememberUpdatedState(item)
        Box(
            Modifier
                .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                .size(wDp, hDp)
                .border((2.5f * pulse).dp, primary, RoundedCornerShape(16.dp))
                .pointerInput(item.id) {
                    var acc = Offset.Zero
                    detectDragGestures(onDragStart = { acc = Offset.Zero }) { c, d ->
                        c.consume(); acc += d
                        val dx = (acc.x / geometry.cellWidth).roundToInt()
                        val dy = (acc.y / geometry.cellHeight).roundToInt()
                        if (dx != 0 || dy != 0) {
                            tryApply(cur.rect().copy(x = cur.cellX + dx, y = cur.cellY + dy))
                            acc -= Offset(dx * geometry.cellWidth, dy * geometry.cellHeight)
                        }
                    }
                }
        )
        // Handles: placed at each edge's midpoint but clamped so the whole touch target stays on
        // screen (the knob moves inward at a screen edge), and excluded from the system back gesture.
        val screenW = constraints.maxWidth.toFloat()
        val screenH = constraints.maxHeight.toFloat()
        val t = with(density) { HANDLE_TOUCH.toPx() }
        // All four knobs sit inside the frame, inset by the same amount (knob centre 16dp from the edge).
        val inset = with(density) { HANDLE_INSET.toPx() }
        fun place(cx: Float, cy: Float) = IntOffset(
            (cx - t / 2).coerceIn(0f, (screenW - t).coerceAtLeast(0f)).roundToInt(),
            (cy - t / 2).coerceIn(0f, (screenH - t).coerceAtLeast(0f)).roundToInt(),
        )
        Handle(place(rect.left + inset, rect.center.y), item.id) { d ->
            val n = (d.x / geometry.cellWidth).roundToInt(); if (n == 0) false else {
                tryApply(cur.rect().copy(x = cur.cellX + n, spanX = cur.spanX - n)); true }
        }
        Handle(place(rect.right - inset, rect.center.y), item.id) { d ->
            val n = (d.x / geometry.cellWidth).roundToInt(); if (n == 0) false else {
                tryApply(cur.rect().copy(spanX = cur.spanX + n)); true }
        }
        Handle(place(rect.center.x, rect.top + inset), item.id) { d ->
            val n = (d.y / geometry.cellHeight).roundToInt(); if (n == 0) false else {
                tryApply(cur.rect().copy(y = cur.cellY + n, spanY = cur.spanY - n)); true }
        }
        Handle(place(rect.center.x, rect.bottom - inset), item.id) { d ->
            val n = (d.y / geometry.cellHeight).roundToInt(); if (n == 0) false else {
                tryApply(cur.rect().copy(spanY = cur.spanY + n)); true }
        }
        // Padding control
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                // live preview: the widget reads these while dragging; persisted on release
                Text(stringResource(R.string.widget_padding, padding.roundToInt()), style = MaterialTheme.typography.titleSmall)
                Slider(
                    value = padding,
                    onValueChange = { padding = it; tuning.livePadding[item.id] = it.roundToInt() },
                    valueRange = tuning.PADDING_MIN.toFloat()..tuning.PADDING_MAX.toFloat(),
                    onValueChangeFinished = {
                        vm.updateItem(item.copy(widgetPaddingDp = padding.roundToInt()))
                        tuning.livePadding.remove(item.id)
                    },
                )
                item.appWidgetId?.let { wid ->
                    Text(stringResource(R.string.widget_scale, (scale * 100).roundToInt()), style = MaterialTheme.typography.titleSmall)
                    Slider(
                        value = scale,
                        onValueChange = { scale = (it * 20).roundToInt() / 20f; tuning.scales[wid] = scale },
                        valueRange = tuning.SCALE_MIN..tuning.SCALE_MAX,
                        onValueChangeFinished = { tuning.persistScale(wid, scale) },
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onDone) { Text(stringResource(R.string.action_done)) }
                }
            }
        }
    }
}

/** Touch target of a resize handle (the visible knob is smaller). */
private val HANDLE_TOUCH = 56.dp
private val HANDLE_INSET = 16.dp

/** Drag handle; [onDelta] gets accumulated px and returns true once it applied a step (resets accumulation). */
@Composable
private fun Handle(at: IntOffset, id: Long, onDelta: (Offset) -> Boolean) {
    val delta by rememberUpdatedState(onDelta)
    Box(
        Modifier
            .offset { at }
            .size(HANDLE_TOUCH)
            // Gesture navigation: keep the back gesture from eating handle drags at screen edges.
            .systemGestureExclusion()
            .pointerInput(id) {
                var acc = Offset.Zero
                detectDragGestures(onDragStart = { acc = Offset.Zero }) { c, d ->
                    c.consume(); acc += d
                    if (delta(acc)) acc = Offset.Zero
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(22.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .border(3.dp, MaterialTheme.colorScheme.onPrimary, CircleShape)
        )
    }
}
