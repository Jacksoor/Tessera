package app.tessera.launcher.features.folders

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.FolderEntity
import app.tessera.launcher.data.db.FolderShape
import app.tessera.launcher.data.db.FolderSlotEntity
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.FolderIconParams
import app.tessera.launcher.ui.icons.AppIconImage
import app.tessera.logic.folder.Cell
import app.tessera.logic.folder.FolderLattice
import app.tessera.logic.folder.FolderPreview
import app.tessera.logic.folder.FolderPreviewStyle
import app.tessera.logic.folder.PreviewWindow
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.roundToInt

/** Preview sizes offered: 1, 2×2, 3×3 (a 4×4 grid makes the icons too small inside a folder icon). */
private val SIDES = listOf(1, 2, 3)

/** Rename + preview style, size and (Exact) window of a folder (arrangement is square-only). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderSettingsDialog(folder: FolderEntity, manager: FolderManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val slots by remember(folder.id) { context.graph.db.folders().observeSlots(folder.id) }.collectAsState(initial = emptyList())
    var name by remember { mutableStateOf(folder.name) }
    var style by remember { mutableStateOf(previewStyleOf(folder.previewLayout)) }
    var side by remember { mutableIntStateOf(previewSideOf(folder.previewCount)) }
    var window by remember { mutableStateOf(folder.previewWindow) }
    val draft = folder.copy(
        name = name.trim(), shape = FolderShape.SQUARE,
        previewLayout = style.name.lowercase(), previewCount = side * side,
        previewWindowX = window?.x, previewWindowY = window?.y,
    )
    val lattice = slots.isNotEmpty() && slots.all { FolderLattice.isLattice(it.slotIndex) }
    val cells = remember(slots, lattice) { if (lattice) slots.map { FolderLattice.decode(it.slotIndex) } else emptyList() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.folder_settings_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.folder_settings_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.folder_settings_icon_preview), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    // live preview of the folder icon with the choices so far
                    if (slots.isNotEmpty()) TesseraFolderIcon(FolderIconParams(draft, slots, 48f) { k, s -> AppIconImage(k, s.dp) })
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    FolderPreviewStyle.entries.forEachIndexed { i, s ->
                        SegmentedButton(style == s, { style = s }, SegmentedButtonDefaults.itemShape(i, FolderPreviewStyle.entries.size), icon = {}) {
                            Text(
                                stringResource(
                                    when (s) {
                                        FolderPreviewStyle.GRID -> R.string.folder_preview_grid
                                        FolderPreviewStyle.STACK -> R.string.folder_preview_stack
                                        FolderPreviewStyle.SPATIAL -> R.string.folder_preview_exact
                                    },
                                ),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (style == FolderPreviewStyle.SPATIAL) {
                    Text(stringResource(R.string.folder_preview_exact_hint), style = MaterialTheme.typography.bodySmall)
                } else if (style == FolderPreviewStyle.GRID) {
                    Text(stringResource(R.string.folder_preview_grid_hint), style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.folder_settings_preview_size), style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SIDES.forEachIndexed { i, n ->
                        SegmentedButton(side == n, { side = n }, SegmentedButtonDefaults.itemShape(i, SIDES.size), icon = {}) {
                            Text(if (n == 1) "1" else "$n×$n", maxLines = 1)
                        }
                    }
                }
                if (style == FolderPreviewStyle.SPATIAL && lattice && FolderPreview.spatialWindow(cells, side * side) != null) {
                    WindowPicker(cells, slots, side, window) { window = it }
                }
                TextButton(onClick = { scope.launch { manager.compact(folder.id) } }) { Text(stringResource(R.string.folder_menu_tidy)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    manager.update(draft)
                    onDismiss()
                }
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * Which part of a folder too large for its preview the Exact preview shows: a map of the folder's
 * lattice (its apps' icons in miniature) with a [side]×[side] frame on the window. Dragging moves the
 * frame cell by cell, a tap centres it on the tapped cell; "Automatic" goes back to the automatic window.
 * [window] is the chosen top-left cell (null = automatic); a chosen window that holds no app any more
 * shows the automatic one, and stays stored until the user picks another.
 */
@Composable
private fun WindowPicker(cells: List<Cell>, slots: List<FolderSlotEntity>, side: Int, window: Cell?, onWindow: (Cell?) -> Unit) {
    val count = side * side
    val auto = FolderPreview.spatialWindow(cells, count) ?: return
    val shown = FolderPreview.spatialWindow(cells, count, window) ?: return
    val isAuto = window == null || cells.none { it in PreviewWindow(window.x, window.y, auto.w, auto.h) }
    // map: the folder's bounding box, grown to hold the automatic window (which may hang over an edge)
    val minX = minOf(cells.minOf { it.x }, auto.x0); val maxX = maxOf(cells.maxOf { it.x }, auto.x0 + auto.w - 1)
    val minY = minOf(cells.minOf { it.y }, auto.y0); val maxY = maxOf(cells.maxOf { it.y }, auto.y0 + auto.h - 1)
    val cols = maxX - minX + 1; val rows = maxY - minY + 1
    fun clamp(c: Cell) = Cell(c.x.coerceIn(minX, maxX - auto.w + 1), c.y.coerceIn(minY, maxY - auto.h + 1))
    val byCell = remember(cells, slots) { cells.indices.associateBy({ cells[it] }, { AppKey(slots[it].componentKey, slots[it].userSerial) }) }
    val current by rememberUpdatedState(Cell(shown.x0, shown.y0))
    val pick by rememberUpdatedState(onWindow)
    val hint = stringResource(R.string.folder_preview_window_hint)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.folder_preview_window), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            FilterChip(selected = isAuto, onClick = { onWindow(null) }, label = { Text(stringResource(R.string.folder_preview_window_auto), maxLines = 1) })
        }
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val cell: Dp = minOf(36.dp, maxWidth / cols, 240.dp / rows)
            val bounds = listOf(minX, minY, maxX, maxY, side, cell)
            Box(
                Modifier
                    .size(cell * cols, cell * rows)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(10.dp))
                    .semantics { contentDescription = hint }
                    .pointerInput(bounds) {
                        detectTapGestures { pos ->
                            val cx = minX + floor(pos.x / cell.toPx()).toInt()
                            val cy = minY + floor(pos.y / cell.toPx()).toInt()
                            pick(clamp(Cell(cx - (side - 1) / 2, cy - (side - 1) / 2)))
                        }
                    }
                    .pointerInput(bounds) {
                        var start = current
                        var moved = Offset.Zero
                        detectDragGestures(
                            onDragStart = { start = current; moved = Offset.Zero },
                            onDrag = { change, delta ->
                                change.consume()
                                moved += delta
                                val next = clamp(Cell(start.x + (moved.x / cell.toPx()).roundToInt(), start.y + (moved.y / cell.toPx()).roundToInt()))
                                if (next != current) pick(next)
                            },
                        )
                    },
            ) {
                // the window's fill behind the icons
                Box(
                    Modifier
                        .offset(cell * (shown.x0 - minX), cell * (shown.y0 - minY))
                        .size(cell * shown.w, cell * shown.h)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), RoundedCornerShape(8.dp)),
                )
                for (y in minY..maxY) for (x in minX..maxX) {
                    val c = Cell(x, y)
                    val inside = c in shown
                    Box(
                        Modifier.offset(cell * (x - minX), cell * (y - minY)).size(cell).alpha(if (inside) 1f else 0.4f),
                        contentAlignment = Alignment.Center,
                    ) {
                        val key = byCell[c]
                        if (key != null) AppIconImage(key, cell * 0.78f)
                        else Box(Modifier.size(cell * 0.3f).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50)))
                    }
                }
                // the frame on top
                Box(
                    Modifier
                        .offset(cell * (shown.x0 - minX), cell * (shown.y0 - minY))
                        .size(cell * shown.w, cell * shown.h)
                        .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)),
                )
            }
        }
        Text(hint, style = MaterialTheme.typography.bodySmall)
    }
}
