package app.tessera.launcher.features.importer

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

/** Settings page: pick a NeoLauncher backup, preview what will be imported, import. */
@Composable
fun NeoImportScreen() {
    val context = LocalContext.current
    val importer = remember { NeoImporter(context.applicationContext) }
    ImportScreen(
        intro = "Import home screens, dock, folders and drawer tabs from a NeoLauncher backup (.zbk). " +
            "Create it in NeoLauncher under Settings → Backups with \"Home screen\" and \"Settings\" checked.",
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
        intro = "Import home screens, dock, folders, drawer tabs and hidden apps from a Nova Launcher backup (.novabackup). " +
            "Create it in Nova Settings → Backup & import settings → Backup.",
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
            Text("Choose backup file")
        }

        AnimatedContent(state, label = "import") { s ->
            when (s) {
                ImportState.Idle -> {}
                ImportState.Loading, ImportState.Writing -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Spacer(Modifier.size(12.dp))
                    Text(if (s == ImportState.Loading) "Reading backup…" else "Importing…")
                }
                is ImportState.Error -> Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
                    Text(s.message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                }
                is ImportState.Preview -> PreviewContent(s.preview, options, { options = it }) {
                    state = ImportState.Writing
                    scope.launch {
                        state = runCatching { apply(s.preview, options) }
                            .fold({ ImportState.Done(it) }, { ImportState.Error(it.message ?: it.toString()) })
                    }
                }
                is ImportState.Done -> Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Import finished", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${plural(s.result.pages, "page")} · ${plural(s.result.items, "item")} · " +
                                "${plural(s.result.folders, "folder")} · ${plural(s.result.tabs, "tab")}",
                        )
                        if (s.result.notes.isNotEmpty()) {
                            Text("Notes", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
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
    var showSkipped by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(p.meta?.name ?: "${p.source} backup", style = MaterialTheme.typography.titleMedium)
                p.meta?.let { Text(it.timestamp, style = MaterialTheme.typography.bodySmall) }
                Text(
                    "${plural(l.pages.size, "page")} (${l.pages.firstOrNull()?.let { "${it.columns}×${it.rows}" } ?: "–"}) · " +
                        "dock ${count(l.dock)} · $folderCount folders · ${l.tabs.size} tabs",
                )
                Text("${l.hiddenApps.size} hidden apps · ${l.customLabels.size} custom labels", style = MaterialTheme.typography.bodySmall)
                if (p.missingApps.isNotEmpty()) {
                    Text("${appCount(p.missingApps.size)} ${if (p.missingApps.size == 1) "is" else "are"} not installed here and will be skipped", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (p.meta?.hasSettings == false || !p.hasPrefs) {
                    Text(
                        if (p.source == NovaImporter.SOURCE) "Backup has no settings: the grid size is guessed from the layout."
                        else "Backup has no settings: drawer tabs, hidden apps and grid size can't be imported.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (p.databaseName == null) {
                    Text("Backup has no home screen database.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        OptionRow("Replace home screens & dock", "Current layout will be deleted", options.replaceLayout, p.databaseName != null) {
            onOptions(options.copy(replaceLayout = it))
        }
        OptionRow("Import drawer tabs", null, options.importTabs, l.tabs.isNotEmpty()) { onOptions(options.copy(importTabs = it)) }
        if (options.importTabs) {
            val missing = p.missingApps.toSet()
            l.tabs.forEachIndexed { i, t ->
                ListItem(
                    headlineContent = { Text(t.name) },
                    supportingContent = {
                        Text(
                            appCount(t.apps.size) + t.apps.count { it.flattened in missing }.let { m ->
                                when {
                                    m == 0 -> ""
                                    m == t.apps.size -> " · none installed"
                                    else -> " · $m not installed"
                                }
                            } + when {
                                t.sensitive -> " · sensitive (hidden until revealed)"
                                t.hideFromAllApps -> " · hidden from All"
                                else -> ""
                            },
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
                        "${p.tabConflicts.size} " + (if (p.tabConflicts.size == 1) "app is" else "apps are") +
                            " in several tabs. Tessera keeps each app in one tab: the first selected one in ${p.source}'s order.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { showConflicts = !showConflicts }) { Text(if (showConflicts) "Hide list" else "Show list") }
                    if (showConflicts) p.tabConflicts.forEach { c ->
                        Text("• ${c.label}: ${c.keptIn} (not in ${c.removedFrom.joinToString()})", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        OptionRow("Hidden apps", null, options.importHidden, l.hiddenApps.isNotEmpty()) { onOptions(options.copy(importHidden = it)) }
        OptionRow("Custom app labels", null, options.importLabels, l.customLabels.isNotEmpty()) { onOptions(options.copy(importLabels = it)) }
        OptionRow("Label visibility, drawer columns, dock size", null, options.importSettings, p.hasPrefs) { onOptions(options.copy(importSettings = it)) }

        val skippedAll = l.skipped + p.missingApps.map { "Not installed: $it" }
        if (skippedAll.isNotEmpty()) {
            TextButton(onClick = { showSkipped = !showSkipped }) { Text(if (showSkipped) "Hide skipped items" else "Show ${skippedAll.size} skipped items") }
            if (showSkipped) skippedAll.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }
        Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("Import") }
    }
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

private fun appCount(n: Int) = plural(n, "app")

private fun plural(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"
