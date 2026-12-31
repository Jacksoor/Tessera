package app.tessera.launcher.features.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.util.Log
import app.tessera.launcher.R
import app.tessera.launcher.features.feedback.Feedback
import app.tessera.launcher.features.importer.ImportBusy
import app.tessera.launcher.features.importer.ImportErrorCard
import app.tessera.launcher.features.importer.ImportListToggle
import app.tessera.launcher.features.sensitive.RevealLock
import app.tessera.logic.backup.BackupException
import app.tessera.logic.backup.BackupFile
import app.tessera.logic.backup.BackupProblem
import app.tessera.logic.backup.BackupSummary
import app.tessera.logic.backup.ImportSkip
import app.tessera.launcher.graph
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Settings route of the backup page (registered in Features, opened by the introduction too). */
object BackupRoutes {
    const val BACKUP = "backup"
}

private sealed interface ExportState {
    data object Idle : ExportState
    data object Working : ExportState
    data class Done(val result: BackupExportResult) : ExportState
    data class Error(val message: String) : ExportState
}

private sealed interface RestoreState {
    data object Idle : RestoreState
    data object Loading : RestoreState
    data class Preview(val preview: BackupPreview) : RestoreState
    data object Writing : RestoreState
    data class Done(val result: BackupImportResult) : RestoreState
    data class Error(val message: String) : RestoreState
}

/**
 * Settings › Backup: export everything to one file (storage access framework, no permission), and
 * restore it: read, preview (counts, apps not installed here), confirm, replace in one go.
 * While hidden tabs are protected by the screen lock, both export (the file names their apps) and
 * replacing them ask for it first.
 */
@Composable
fun BackupScreen() {
    val context = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val app = context.applicationContext
    val manager = remember { BackupManager(app) }
    var export by remember { mutableStateOf<ExportState>(ExportState.Idle) }
    var restore by remember { mutableStateOf<RestoreState>(RestoreState.Idle) }
    var confirm by remember { mutableStateOf<BackupPreview?>(null) }

    // The file is a zip, but saved as application/octet-stream: with application/zip the system's
    // file picker appends ".zip" to a name ending in ".tessera".
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupFile.SAVE_MIME)) { uri ->
        if (uri == null) { export = ExportState.Idle; return@rememberLauncherForActivityResult }
        export = ExportState.Working
        scope.launch {
            // in the app scope: leaving the screen (or rotating it) doesn't cut the file off
            export = runCatching { app.graph.appScope.async { manager.export(uri) }.await() }.fold(
                { Feedback.action("backup exported"); ExportState.Done(it) },
                { logFailure("export", it); ExportState.Error(res.getString(R.string.backup_export_failed, it.message ?: it.javaClass.simpleName)) },
            )
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        restore = RestoreState.Loading
        scope.launch {
            restore = runCatching { manager.read(uri) }.fold(
                { RestoreState.Preview(it) },
                { logFailure("reading a backup", it); RestoreState.Error(errorText(res, it)) },
            )
        }
    }
    val busy = export == ExportState.Working || restore == RestoreState.Loading || restore == RestoreState.Writing

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.backup_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Heading(stringResource(R.string.backup_export_heading))
        FilledTonalButton(enabled = !busy, onClick = {
            scope.launch {
                if (manager.protectedSetup() && !RevealLock.authenticate(context, res.getString(R.string.backup_prompt_export))) return@launch
                exporter.launch(BackupManager.suggestedName())
            }
        }) {
            Icon(Icons.Outlined.SaveAlt, null)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.backup_export_action))
        }
        Text(stringResource(R.string.backup_export_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AnimatedContent(export, label = "export") { s ->
            when (s) {
                ExportState.Idle -> {}
                ExportState.Working -> ImportBusy(stringResource(R.string.backup_exporting))
                is ExportState.Error -> ImportErrorCard(s.message)
                is ExportState.Done -> Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.backup_exported), style = MaterialTheme.typography.titleMedium)
                        Text(countsLine(s.result.summary))
                        if (s.result.unreadableIcons > 0) Text(
                            pluralStringResource(R.plurals.backup_icons_unreadable, s.result.unreadableIcons, s.result.unreadableIcons),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        Heading(stringResource(R.string.backup_restore_heading))
        FilledTonalButton(enabled = !busy, onClick = { picker.launch(arrayOf("*/*")) }) {
            Icon(Icons.Outlined.FileOpen, null)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.import_choose_file))
        }
        AnimatedContent(restore, label = "restore") { s ->
            when (s) {
                RestoreState.Idle -> {}
                RestoreState.Loading -> ImportBusy(stringResource(R.string.import_reading))
                RestoreState.Writing -> ImportBusy(stringResource(R.string.backup_restoring))
                is RestoreState.Error -> ImportErrorCard(s.message)
                is RestoreState.Preview -> PreviewContent(s.preview) { confirm = s.preview }
                is RestoreState.Done -> Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.backup_restored), style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOf(
                                pluralStringResource(R.plurals.import_pages, s.result.pages, s.result.pages),
                                pluralStringResource(R.plurals.import_items, s.result.items, s.result.items),
                                pluralStringResource(R.plurals.import_folders, s.result.folders, s.result.folders),
                                pluralStringResource(R.plurals.import_tabs, s.result.tabs, s.result.tabs),
                            ).joinToString(" · "),
                        )
                        if (s.result.widgetsToAdd > 0) Text(
                            pluralStringResource(R.plurals.backup_widgets_to_add, s.result.widgetsToAdd, s.result.widgetsToAdd),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }

    confirm?.let { p ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(Icons.Outlined.FileOpen, null) },
            title = { Text(stringResource(R.string.backup_confirm_title)) },
            text = { Text(stringResource(R.string.backup_confirm_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        if (manager.protectedSetup() && !RevealLock.authenticate(context, res.getString(R.string.backup_prompt_import))) return@launch
                        restore = RestoreState.Writing
                        // in the app scope: a restore that started always finishes
                        restore = runCatching { app.graph.appScope.async { manager.apply(p) }.await() }.fold(
                            { Feedback.action("backup restored"); RestoreState.Done(it) },
                            { logFailure("restore", it); RestoreState.Error(res.getString(R.string.backup_restore_failed, it.javaClass.simpleName)) },
                        )
                    }
                }) { Text(stringResource(R.string.backup_confirm_replace)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

private const val TAG = "TesseraBackup"

/** Only the kind of failure: messages of a broken file can quote it (names in hidden tabs). */
private fun logFailure(what: String, t: Throwable) {
    val kind = (t as? BackupException)?.problem?.javaClass?.simpleName ?: t.javaClass.simpleName
    Log.w(TAG, "$what failed: $kind")
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun countsLine(s: BackupSummary): String = listOf(
    stringResource(
        R.string.import_pages_with_grid, pluralStringResource(R.plurals.import_pages, s.pages, s.pages),
        s.firstGrid?.let { stringResource(R.string.grid_size, it.first, it.second) } ?: "–",
    ),
    stringResource(R.string.import_dock_count, s.dock),
    pluralStringResource(R.plurals.import_folders, s.folders, s.folders),
    pluralStringResource(R.plurals.import_tabs, s.tabs, s.tabs),
).joinToString(" · ")

@Composable
private fun PreviewContent(p: BackupPreview, onReplace: () -> Unit) {
    val s = p.summary
    val plan = p.plan
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.backup_preview_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.backup_preview_from, formatDate(p.archive.manifest.createdAt), p.archive.manifest.appVersionName),
                    style = MaterialTheme.typography.bodySmall)
                Text(countsLine(s))
                Text(
                    listOf(
                        pluralStringResource(R.plurals.backup_widgets, s.widgets, s.widgets),
                        pluralStringResource(R.plurals.import_hidden_apps, s.hiddenApps, s.hiddenApps),
                        pluralStringResource(R.plurals.import_custom_labels, s.customLabels, s.customLabels),
                        pluralStringResource(R.plurals.backup_custom_icons, s.customIcons, s.customIcons),
                        pluralStringResource(R.plurals.backup_settings, s.settings, s.settings),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (s.hiddenTabs > 0) androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(pluralStringResource(R.plurals.backup_hidden_tabs, s.hiddenTabs, s.hiddenTabs), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (plan.missing.isNotEmpty()) {
            Text(pluralStringResource(R.plurals.backup_missing, p.missingNames.size, p.missingNames.size),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            ImportListToggle(stringResource(R.string.import_show_list), stringResource(R.string.import_hide_list), p.missingNames)
        }
        if (plan.rememberedInTabs.isNotEmpty()) {
            Text(pluralStringResource(R.plurals.backup_remembered, plan.rememberedInTabs.size, plan.rememberedInTabs.size),
                style = MaterialTheme.typography.bodyMedium)
        }
        if (plan.widgetCount > 0) {
            Text(stringResource(R.string.backup_widgets_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val notes = plan.skipped.map { skipText(it) }
        ImportListToggle(pluralStringResource(R.plurals.import_show_skipped, notes.size, notes.size), stringResource(R.string.import_hide_skipped), notes)
        Button(
            onClick = onReplace, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError),
        ) { Text(stringResource(R.string.backup_replace_action)) }
    }
}

@Composable
private fun skipText(s: ImportSkip): String = when (s) {
    is ImportSkip.Folder -> stringResource(R.string.backup_skip_folder, s.name)
    is ImportSkip.OutsideGrid -> stringResource(R.string.backup_skip_outside, s.page + 1)
    ImportSkip.WorkProfileMissing -> stringResource(R.string.backup_skip_work)
}

private fun formatDate(iso: String): String = runCatching {
    val instant = java.time.Instant.parse(iso)
    java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
        .withZone(java.time.ZoneId.systemDefault()).format(instant)
}.getOrDefault(iso)

private fun errorText(res: android.content.res.Resources, t: Throwable): String = when (val p = (t as? BackupException)?.problem) {
    is BackupProblem.Corrupt -> res.getString(R.string.backup_error_corrupt)
    BackupProblem.NotABackup -> res.getString(R.string.backup_error_not_backup)
    is BackupProblem.NewerFormat -> res.getString(R.string.backup_error_newer)
    null -> res.getString(R.string.backup_error_other, t.message ?: t.javaClass.simpleName)
}
