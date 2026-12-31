package app.tessera.launcher.features.importer

import app.tessera.launcher.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import app.tessera.logic.neo.ImportedItem
import kotlinx.coroutines.launch

private sealed interface ImportState {
    data object Idle : ImportState
    data object Loading : ImportState
    data class Preview(val preview: NeoImportPreview) : ImportState
    data object Writing : ImportState
    data class Done(val result: NeoImportResult) : ImportState
    data class Error(val message: String) : ImportState
}

/** Settings routes of the two import pages (registered in Features, opened by the introduction too). */
object ImportRoutes {
    const val NEO = "neo_import"
    const val NOVA = "nova_import"
}

/** Settings page: pick a NeoLauncher backup, preview what will be imported, import. */
@Composable
fun NeoImportScreen() {
    val context = LocalContext.current
    val importer = remember { NeoImporter(context.applicationContext) }
    ImportScreen(
        intro = stringResource(R.string.import_neo_intro),
        read = importer::read,
        apply = importer::apply,
    )
}

/** Settings page: the same flow for a Nova Launcher backup (.novabackup). */
@Composable
fun NovaImportScreen() {
    val context = LocalContext.current
    val importer = remember { NovaImporter(context.applicationContext) }
    ImportScreen(
        intro = stringResource(R.string.import_nova_intro),
        read = importer::read,
        apply = importer::apply,
    )
}

/** Pick a backup file, preview what will be imported, import. Shared by the NeoLauncher and Nova imports. */
@Composable
private fun ImportScreen(
    intro: String,
    read: suspend (android.net.Uri) -> NeoImportPreview,
    apply: suspend (NeoImportPreview, NeoImportOptions) -> NeoImportResult,
) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ImportState>(ImportState.Idle) }
    var options by remember { mutableStateOf(NeoImportOptions()) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        state = ImportState.Loading
        scope.launch {
            state = runCatching { read(uri) }.fold(
                onSuccess = { p ->
                    options = NeoImportOptions(
                        // a tab none of whose apps is installed here starts unchecked (it would stay empty)
                        selectedTabs = p.layout.tabs.withIndex()
                            .filter { (_, t) -> t.selectedByDefault && (t.apps.isEmpty() || t.apps.any { it.flattened !in p.missingApps }) }
                            .map { it.index }.toSet(),
                    )
                    ImportState.Preview(p)
                },
                onFailure = { ImportState.Error(it.message ?: it.toString()) },
            )
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            intro,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilledTonalButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = state !is ImportState.Loading && state !is ImportState.Writing) {
            Icon(Icons.Outlined.FileOpen, null)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.import_choose_file))
        }

        AnimatedContent(state, label = "import") { s ->
            when (s) {
                ImportState.Idle -> {}
                ImportState.Loading, ImportState.Writing ->
                    ImportBusy(if (s == ImportState.Loading) stringResource(R.string.import_reading) else stringResource(R.string.import_importing))
                is ImportState.Error -> ImportErrorCard(s.message)
                is ImportState.Preview -> PreviewContent(s.preview, options, { options = it }) {
                    state = ImportState.Writing
                    scope.launch {
                        state = runCatching { apply(s.preview, options) }
                            .fold({ ImportState.Done(it) }, { ImportState.Error(it.message ?: it.toString()) })
                    }
                }
                is ImportState.Done -> Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.import_finished), style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOf(
                                pluralStringResource(R.plurals.import_pages, s.result.pages, s.result.pages),
                                pluralStringResource(R.plurals.import_items, s.result.items, s.result.items),
                                pluralStringResource(R.plurals.import_folders, s.result.folders, s.result.folders),
                                pluralStringResource(R.plurals.import_tabs, s.result.tabs, s.result.tabs),
                            ).joinToString(" · "),
                        )
                        if (s.result.notes.isNotEmpty()) {
                            Text(stringResource(R.string.import_notes), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                            s.result.notes.distinct().take(30).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewContent(
    p: NeoImportPreview,
    options: NeoImportOptions,
    onOptions: (NeoImportOptions) -> Unit,
    onImport: () -> Unit,
) {
    val l = p.layout
    fun count(items: List<ImportedItem>): Int = items.sumOf { if (it is ImportedItem.Folder) 1 else 1 }
    val folderCount = l.pages.sumOf { pg -> pg.items.count { it.item is ImportedItem.Folder } } + l.dock.count { it is ImportedItem.Folder }
    val context = LocalContext.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(p.meta?.name ?: stringResource(R.string.import_backup_of, p.source), style = MaterialTheme.typography.titleMedium)
                p.meta?.let { Text(it.timestamp, style = MaterialTheme.typography.bodySmall) }
                Text(
                    listOf(
                        stringResource(R.string.import_pages_with_grid, pluralStringResource(R.plurals.import_pages, l.pages.size, l.pages.size), l.pages.firstOrNull()?.let { stringResource(R.string.grid_size, it.columns, it.rows) } ?: "–"),
                        stringResource(R.string.import_dock_count, count(l.dock)),
                        pluralStringResource(R.plurals.import_folders, folderCount, folderCount),
                        pluralStringResource(R.plurals.import_tabs, l.tabs.size, l.tabs.size),
                    ).joinToString(" · "),
                )
                Text(pluralStringResource(R.plurals.import_hidden_apps, l.hiddenApps.size, l.hiddenApps.size) + " · " + pluralStringResource(R.plurals.import_custom_labels, l.customLabels.size, l.customLabels.size), style = MaterialTheme.typography.bodySmall)
                if (p.missingApps.isNotEmpty()) {
                    Text(pluralStringResource(R.plurals.import_missing_apps, p.missingApps.size, p.missingApps.size), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (p.meta?.hasSettings == false || !p.hasPrefs) {
                    Text(
                        if (p.source == NovaImporter.SOURCE) stringResource(R.string.import_no_settings_nova)
                        else stringResource(R.string.import_no_settings_neo),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (p.databaseName == null) {
                    Text(stringResource(R.string.import_no_database), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        OptionRow(stringResource(R.string.import_option_replace), stringResource(R.string.import_option_replace_summary), options.replaceLayout, p.databaseName != null) {
            onOptions(options.copy(replaceLayout = it))
        }
        OptionRow(stringResource(R.string.import_option_tabs), null, options.importTabs, l.tabs.isNotEmpty()) { onOptions(options.copy(importTabs = it)) }
        if (options.importTabs) {
            val missing = p.missingApps.toSet()
            l.tabs.forEachIndexed { i, t ->
                ListItem(
                    headlineContent = { Text(t.name) },
                    supportingContent = {
                        Text(
                            listOfNotNull(
                                pluralStringResource(R.plurals.import_apps, t.apps.size, t.apps.size),
                                t.apps.count { it.flattened in missing }.let { m ->
                                    when {
                                        m == 0 -> null
                                        m == t.apps.size -> stringResource(R.string.import_tab_none_installed)
                                        else -> pluralStringResource(R.plurals.import_tab_not_installed, m, m)
                                    }
                                },
                                when {
                                    t.sensitive -> stringResource(R.string.import_tab_sensitive)
                                    t.hideFromAllApps -> stringResource(R.string.import_tab_hidden_from_all)
                                    else -> null
                                },
                            ).joinToString(" · "),
                        )
                    },
                    leadingContent = { if (t.sensitive) Icon(Icons.Outlined.Lock, null) },
                    trailingContent = {
                        Checkbox(i in options.selectedTabs, onCheckedChange = { c ->
                            onOptions(options.copy(selectedTabs = if (c) options.selectedTabs + i else options.selectedTabs - i))
                        })
                    },
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
        }
        if (options.importTabs && p.tabConflicts.isNotEmpty()) {
            var showConflicts by remember { mutableStateOf(false) }
            Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        pluralStringResource(R.plurals.import_conflicts, p.tabConflicts.size, p.tabConflicts.size, p.source),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { showConflicts = !showConflicts }) { Text(if (showConflicts) stringResource(R.string.import_hide_list) else stringResource(R.string.import_show_list)) }
                    if (showConflicts) p.tabConflicts.forEach { c ->
                        Text("• " + stringResource(R.string.import_conflict_row, c.label, c.keptIn, c.removedFrom.joinToString()), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        OptionRow(stringResource(R.string.import_option_hidden_apps), null, options.importHidden, l.hiddenApps.isNotEmpty()) { onOptions(options.copy(importHidden = it)) }
        OptionRow(stringResource(R.string.import_option_labels), null, options.importLabels, l.customLabels.isNotEmpty()) { onOptions(options.copy(importLabels = it)) }
        OptionRow(stringResource(R.string.import_option_settings), null, options.importSettings, p.hasPrefs) { onOptions(options.copy(importSettings = it)) }

        val skippedAll = l.skipped.map { ImportNotes.text(context, it) } + p.missingApps.map { stringResource(R.string.import_not_installed, it) }
        ImportListToggle(pluralStringResource(R.plurals.import_show_skipped, skippedAll.size, skippedAll.size), stringResource(R.string.import_hide_skipped), skippedAll)
        Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_action)) }
    }
}

/** Progress row while a backup is read or written (shared with Settings › Backup). */
@Composable
internal fun ImportBusy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(24.dp))
        Spacer(Modifier.size(12.dp))
        Text(text)
    }
}

/** Why a backup can't be read or written (shared with Settings › Backup). */
@Composable
internal fun ImportErrorCard(message: String) {
    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
        Text(message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

/** A "Show …" button that opens a bullet list; nothing when [lines] is empty (shared with Settings › Backup). */
@Composable
internal fun ImportListToggle(showLabel: String, hideLabel: String, lines: List<String>) {
    if (lines.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) { Text(if (open) hideLabel else showLabel) }
    if (open) lines.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun OptionRow(title: String, summary: String?, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = { Switch(checked && enabled, onCheckedChange = onChange, enabled = enabled) },
        modifier = Modifier.clickable(enabled = enabled) { onChange(!checked) },
    )
}

