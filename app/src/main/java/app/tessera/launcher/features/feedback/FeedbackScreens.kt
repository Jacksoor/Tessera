package app.tessera.launcher.features.feedback

import androidx.compose.ui.platform.LocalResources
import app.tessera.launcher.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.tessera.launcher.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Snackbar for "Report saved"; drawn over the launcher and the settings (root overlays). Over the
 * launcher ([crashPrompt]) it also shows the one-time "Tessera crashed last time" with Report.
 */
@Composable
fun FeedbackSnackbarHost(crashPrompt: Boolean = false) {
    val state = remember { SnackbarHostState() }
    val activity = androidx.activity.compose.LocalActivity.current
    val crashedText = stringResource(R.string.feedback_crashed_last_time)
    val reportText = stringResource(R.string.feedback_action_report)
    LaunchedEffect(Unit) { Feedback.snackbar.collect { state.showSnackbar(it, withDismissAction = true) } }
    if (crashPrompt) LaunchedEffect(Unit) {
        if (CrashCapture.lastCrash == null || CrashCapture.announced) return@LaunchedEffect
        CrashCapture.announced = true
        kotlinx.coroutines.delay(600) // let the home screen settle first
        val r = state.showSnackbar(crashedText, actionLabel = reportText, withDismissAction = true, duration = SnackbarDuration.Indefinite)
        if (r == SnackbarResult.ActionPerformed && activity != null) {
            kotlinx.coroutines.delay(350) // the snackbar leaves the screen before the screenshot
            Feedback.reportCrash(activity)
        } else CrashCapture.consume()
    }
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 96.dp), contentAlignment = Alignment.BottomCenter) {
        SnackbarHost(state)
    }
}

/** Settings › Feedback reports (page contract: no own scroll container). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FeedbackSettingsScreen() {
    val context = LocalContext.current
    val res = LocalResources.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var shakeOn by remember { mutableStateOf(Feedback.shakeOn) }
    var confirmDelete by remember { mutableStateOf<List<String>?>(null) }
    var busy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selection by remember { mutableStateOf<Set<String>?>(null) } // null = not in selection mode
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val reports by produceState(emptyList<SavedReport>(), refresh) { value = withContext(Dispatchers.IO) { FeedbackStore.list(app) } }
    var github by remember { mutableStateOf<SavedReport?>(null) } // report whose GitHub preview is open
    val targets = remember { ReportTargets.available(app) } // extra report targets (local overlay)

    fun sendTo(target: ReportTarget, list: List<SavedReport>, afterSent: () -> Unit = {}) {
        if (list.isEmpty() || busy.isNotEmpty()) return
        busy = list.map { it.name }.toSet()
        scope.launch {
            runCatching { ReportTargets.send(context, target, list) }
                .onSuccess { Feedback.action("feedback: sent ${list.size} report(s) to ${target.id}"); selection = null; afterSent() }
                .onFailure { Feedback.snackbar.tryEmit(res.getString(R.string.feedback_send_failed, it.message.orEmpty())) }
            busy = emptySet()
            refresh++
        }
    }

    // "Save & send to <target>" on the report screen: send the new report once the list is here, then
    // close the list again, so finishing the send (or coming back from the target) lands on home
    LaunchedEffect(reports) {
        val (name, id) = Feedback.pendingTarget ?: return@LaunchedEffect
        val r = reports.firstOrNull { it.name == name } ?: return@LaunchedEffect
        Feedback.pendingTarget = null
        targets.firstOrNull { it.id == id }?.let { sendTo(it, listOf(r)) { (context as? Activity)?.finish() } }
    }

    fun shareImage(list: List<SavedReport>) {
        if (list.isEmpty() || busy.isNotEmpty()) return
        busy = list.map { it.name }.toSet()
        scope.launch {
            runCatching { FeedbackStore.shareAsImage(context, list) }
                .onSuccess { Feedback.action("feedback: shared ${list.size} report(s) as image"); selection = null }
                .onFailure { Feedback.snackbar.tryEmit(res.getString(R.string.feedback_share_failed, it.message.orEmpty())) }
            busy = emptySet()
        }
    }

    // "Save & report on GitHub" on the report screen: open the preview once the list is here
    LaunchedEffect(reports) {
        val name = Feedback.pendingGitHub ?: return@LaunchedEffect
        val r = reports.firstOrNull { it.name == name } ?: return@LaunchedEffect
        Feedback.pendingGitHub = null
        github = r
    }

    androidx.activity.compose.BackHandler(enabled = selection != null) { selection = null }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val sel = selection
        if (sel != null) {
            // selection bar
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { selection = null }) { Icon(Icons.Outlined.Close, stringResource(R.string.action_cancel)) }
                        Text(pluralStringResource(R.plurals.selected_count, sel.size, sel.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        IconButton(enabled = sel.isNotEmpty(), onClick = { confirmDelete = sel.toList() }) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_delete_selected)) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selection = reports.map { it.name }.toSet() }) { Text(stringResource(R.string.action_select_all)) }
                        FilledTonalButton(enabled = sel.isNotEmpty() && busy.isEmpty(), onClick = { shareImage(reports.filter { it.name in sel }) }) {
                            Icon(Icons.Outlined.Image, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (busy.isNotEmpty()) stringResource(R.string.feedback_rendering) else stringResource(R.string.feedback_share_as_image))
                        }
                    }
                    if (targets.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selection = reports.filter { r -> targets.none { it.id in r.sentTo } }.map { it.name }.toSet() }) { Text(stringResource(R.string.feedback_select_unsent)) }
                        targets.forEach { t ->
                            FilledTonalButton(enabled = sel.isNotEmpty() && busy.isEmpty(), onClick = { sendTo(t, reports.filter { it.name in sel }) }) {
                                Icon(Icons.AutoMirrored.Outlined.Send, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (busy.isNotEmpty()) stringResource(R.string.feedback_rendering) else stringResource(R.string.feedback_send_to, t.label))
                            }
                        }
                    }
                }
            }
        } else {
            ListItem(
                headlineContent = { Text(stringResource(R.string.feedback_shake_title)) },
                supportingContent = { Text(stringResource(R.string.feedback_shake_summary)) },
                trailingContent = {
                    Switch(shakeOn, { on ->
                        shakeOn = on
                        scope.launch { app.graph.settings.set(Feedback.SHAKE_KEY, on.toString()) }
                    })
                },
            )
            FilledTonalButton(
                onClick = { (context as? Activity)?.let { Feedback.startFromSettings(it) } },
                modifier = Modifier.padding(horizontal = 16.dp),
            ) {
                Icon(Icons.Outlined.BugReport, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.feedback_report_issue))
            }
            Text(
                (listOf(stringResource(R.string.feedback_info)) +
                    targets.map { stringResource(R.string.feedback_info_target, it.label) } +
                    stringResource(R.string.feedback_info_select)).joinToString(" "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            // Title on its own line, actions below it: side by side they squeezed the title into
            // one syllable per line in longer languages.
            Text(stringResource(R.string.feedback_saved_reports, reports.size), style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                targets.singleOrNull()?.let { t ->
                    val unsent = reports.filter { t.id !in it.sentTo }
                    if (unsent.isNotEmpty()) TextButton(enabled = busy.isEmpty(), onClick = { sendTo(t, unsent) }) { Text(stringResource(R.string.feedback_send_all_unsent, unsent.size)) }
                }
                if (reports.isNotEmpty()) TextButton(onClick = { confirmDelete = reports.map { it.name } }) { Text(stringResource(R.string.action_delete_all)) }
            }
        }
        if (reports.isEmpty()) {
            Text(stringResource(R.string.feedback_no_reports), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium)
        }
        reports.forEach { r ->
            val selected = sel?.contains(r.name) == true
            fun toggle() { selection = (selection ?: emptySet()).let { if (r.name in it) it - r.name else it + r.name } }
            Card(
                colors = if (selected) CardDefaults.cardColors(MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                    .combinedClickable(
                        onClick = { if (sel != null) toggle() },
                        onLongClick = { if (sel == null) selection = setOf(r.name) else toggle() },
                    ),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (sel != null) {
                        Checkbox(selected, { toggle() })
                        Spacer(Modifier.width(4.dp))
                    }
                    Thumb(r)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(r.time)), style = MaterialTheme.typography.titleSmall)
                        Text(r.note.ifBlank { stringResource(R.string.feedback_no_note) }, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            listOfNotNull("report.md", stringResource(R.string.feedback_part_crash).takeIf { r.hasCrash }, stringResource(R.string.feedback_part_screenshot).takeIf { r.hasScreenshot }, stringResource(R.string.feedback_part_log).takeIf { r.hasLog }).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ReportTargets.all.filter { it.id in r.sentTo }.forEach { t ->
                            Text(stringResource(R.string.feedback_sent_to, t.label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (sel == null && targets.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    targets.forEach { t ->
                        TextButton(enabled = busy.isEmpty(), onClick = { sendTo(t, listOf(r)) }) {
                            Icon(Icons.AutoMirrored.Outlined.Send, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (r.name in busy) stringResource(R.string.feedback_rendering) else if (t.id in r.sentTo) stringResource(R.string.feedback_send_again_to, t.label) else stringResource(R.string.feedback_send_to, t.label))
                        }
                    }
                }
                if (sel == null) Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { github = r }) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.feedback_report_on_github))
                    }
                    if (r.name in busy) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    else IconButton(enabled = busy.isEmpty(), onClick = { shareImage(listOf(r)) }) { Icon(Icons.Outlined.Image, stringResource(R.string.feedback_share_as_image)) }
                    IconButton(onClick = { FeedbackStore.shareFiles(context, r) }) { Icon(Icons.Outlined.Share, stringResource(R.string.feedback_share_files)) }
                    IconButton(onClick = { confirmDelete = listOf(r.name) }) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_delete)) }
                }
            }
        }
    }

    github?.let { r -> GitHubReportDialog(r) { github = null } }

    confirmDelete?.let { names ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(if (names.size == 1) stringResource(R.string.feedback_delete_one_title) else pluralStringResource(R.plurals.feedback_delete_title, names.size, names.size)) },
            text = { Text(if (names.size == 1) stringResource(R.string.feedback_delete_one_text) else pluralStringResource(R.plurals.feedback_delete_text, names.size, names.size)) },
            confirmButton = {
                TextButton(onClick = {
                    names.forEach { FeedbackStore.delete(app, it) }
                    confirmDelete = null; selection = null; refresh++
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun Thumb(r: SavedReport) {
    val bmp by produceState<ImageBitmap?>(null, r.name) {
        value = withContext(Dispatchers.IO) {
            if (!r.hasScreenshot) null else runCatching {
                val f = java.io.File(r.dir, "screenshot.png")
                val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 }
                android.graphics.BitmapFactory.decodeFile(f.path, o)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val m = Modifier.size(56.dp, 96.dp).clip(RoundedCornerShape(10.dp))
    bmp?.let { Image(it, null, m, contentScale = ContentScale.Crop) }
        ?: Box(m, contentAlignment = Alignment.Center) { Icon(Icons.Outlined.BugReport, null) }
}
