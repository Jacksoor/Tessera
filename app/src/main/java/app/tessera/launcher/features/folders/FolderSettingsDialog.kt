package app.tessera.launcher.features.folders

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.db.FolderEntity
import app.tessera.launcher.data.db.FolderShape
import app.tessera.logic.folder.FolderPreviewStyle
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Rename + preview count/layout of a folder (arrangement is square-only). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderSettingsDialog(folder: FolderEntity, manager: FolderManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(folder.name) }
    var style by remember { mutableStateOf(previewStyleOf(folder.previewLayout)) }
    var count by remember { mutableFloatStateOf(folder.previewCount.toFloat()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.folder_settings_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.folder_settings_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.folder_settings_icon_preview), style = MaterialTheme.typography.labelLarge)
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
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (style == FolderPreviewStyle.SPATIAL) {
                    Text(stringResource(R.string.folder_preview_exact_hint), style = MaterialTheme.typography.bodySmall)
                } else if (style == FolderPreviewStyle.GRID) {
                    Text(stringResource(R.string.folder_preview_grid_hint), style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.folder_settings_preview_count, count.roundToInt()), style = MaterialTheme.typography.labelLarge)
                Slider(count, { count = it }, valueRange = 1f..9f, steps = 7)
                TextButton(onClick = { scope.launch { manager.compact(folder.id) } }) { Text(stringResource(R.string.folder_menu_tidy)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    manager.update(
                        folder.copy(
                            name = name.trim(), shape = FolderShape.SQUARE,
                            previewLayout = style.name.lowercase(), previewCount = count.roundToInt(),
                        ),
                    )
                    onDismiss()
                }
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
