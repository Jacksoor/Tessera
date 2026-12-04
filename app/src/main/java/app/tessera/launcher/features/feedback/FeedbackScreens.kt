package app.tessera.launcher.features.feedback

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
    val activity = LocalContext.current as? Activity
    LaunchedEffect(Unit) { Feedback.snackbar.collect { state.showSnackbar(it, withDismissAction = true) } }
    if (crashPrompt) LaunchedEffect(Unit) {
        if (CrashCapture.lastCrash == null || CrashCapture.announced) return@LaunchedEffect
        CrashCapture.announced = true
        kotlinx.coroutines.delay(600) // let the home screen settle first
        val r = state.showSnackbar("Tessera crashed last time", actionLabel = "Report", withDismissAction = true, duration = SnackbarDuration.Indefinite)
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

    fun sendTo(target: ReportTarget, list: List<SavedReport>) {
        if (list.isEmpty() || busy.isNotEmpty()) return
        busy = list.map { it.name }.toSet()
        scope.launch {
            runCatching { ReportTargets.send(context, target, list) }
                .onSuccess { Feedback.action("feedback: sent ${list.size} report(s) to ${target.id}"); selection = null }
                .onFailure { Feedback.snackbar.tryEmit("Couldn't send: ${it.message}") }
            busy = emptySet()
            refresh++
        }
    }

    // "Save & send to <target>" on the report screen: send the new report once the list is here
    LaunchedEffect(reports) {
        val (name, id) = Feedback.pendingTarget ?: return@LaunchedEffect
        val r = reports.firstOrNull { it.name == name } ?: return@LaunchedEffect
        Feedback.pendingTarget = null
        targets.firstOrNull { it.id == id }?.let { sendTo(it, listOf(r)) }
    }

    fun shareImage(list: List<SavedReport>) {
        if (list.isEmpty() || busy.isNotEmpty()) return
        busy = list.map { it.name }.toSet()
        scope.launch {
            runCatching { FeedbackStore.shareAsImage(context, list) }
                .onSuccess { Feedback.action("feedback: shared ${list.size} report(s) as image"); selection = null }
                .onFailure { Feedback.snackbar.tryEmit("Couldn't share: ${it.message}") }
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
                        IconButton(onClick = { selection = null }) { Icon(Icons.Outlined.Close, "Cancel") }
                        Text("${sel.size} selected", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        IconButton(enabled = sel.isNotEmpty(), onClick = { confirmDelete = sel.toList() }) { Icon(Icons.Outlined.Delete, "Delete selected") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selection = reports.map { it.name }.toSet() }) { Text("Select all") }
                        FilledTonalButton(enabled = sel.isNotEmpty() && busy.isEmpty(), onClick = { shareImage(reports.filter { it.name in sel }) }) {
                            Icon(Icons.Outlined.Image, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (busy.isNotEmpty()) "Rendering…" else "Share as image")
                        }
                    }
                    if (targets.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selection = reports.filter { r -> targets.none { it.id in r.sentTo } }.map { it.name }.toSet() }) { Text("Select unsent") }
                        targets.forEach { t ->
                            FilledTonalButton(enabled = sel.isNotEmpty() && busy.isEmpty(), onClick = { sendTo(t, reports.filter { it.name in sel }) }) {
                                Icon(Icons.AutoMirrored.Outlined.Send, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (busy.isNotEmpty()) "Rendering…" else "Send to ${t.label}")
                            }
                        }
                    }
                }
            }
        } else {
            ListItem(
                headlineContent = { Text("Shake to report") },
                supportingContent = { Text("A firm shake while Tessera is open opens the report screen") },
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
                Text("Report an issue…")
            }
            Text(
                "Reports stay on this phone (Android/data/app.tessera.launcher/files/feedback) until you share them. " +
                    "\"Report on GitHub\" shows what will be public, then opens a prefilled issue. " +
                    "\"Share as image\" sends one picture per report with the whole report embedded. " +
                    targets.joinToString("") { "\"Send to ${it.label}\" sends that picture to ${it.label}. " } +
                    "Long-press a report to select several.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Saved reports (${reports.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                targets.singleOrNull()?.let { t ->
                    val unsent = reports.filter { t.id !in it.sentTo }
                    if (unsent.isNotEmpty()) TextButton(enabled = busy.isEmpty(), onClick = { sendTo(t, unsent) }) { Text("Send all unsent (${unsent.size})") }
                }
                if (reports.isNotEmpty()) TextButton(onClick = { confirmDelete = reports.map { it.name } }) { Text("Delete all") }
            }
        }
        if (reports.isEmpty()) {
            Text("No reports yet.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium)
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
                        Text(r.note.ifBlank { "(no note)" }, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            listOfNotNull("report.md", "crash".takeIf { r.hasCrash }, "screenshot".takeIf { r.hasScreenshot }, "log".takeIf { r.hasLog }).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ReportTargets.all.filter { it.id in r.sentTo }.forEach { t ->
                            Text("Sent to ${t.label} ✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (sel == null && targets.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    targets.forEach { t ->
                        TextButton(enabled = busy.isEmpty(), onClick = { sendTo(t, listOf(r)) }) {
                            Icon(Icons.AutoMirrored.Outlined.Send, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (r.name in busy) "Rendering…" else if (t.id in r.sentTo) "Send again to ${t.label}" else "Send to ${t.label}")
                        }
                    }
                }
                if (sel == null) Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { github = r }) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Report on GitHub")
                    }
                    if (r.name in busy) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    else IconButton(enabled = busy.isEmpty(), onClick = { shareImage(listOf(r)) }) { Icon(Icons.Outlined.Image, "Share as image") }
                    IconButton(onClick = { FeedbackStore.shareFiles(context, r) }) { Icon(Icons.Outlined.Share, "Share files…") }
                    IconButton(onClick = { confirmDelete = listOf(r.name) }) { Icon(Icons.Outlined.Delete, "Delete") }
                }
            }
        }
    }

    github?.let { r -> GitHubReportDialog(r) { github = null } }

    confirmDelete?.let { names ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(if (names.size == 1) "Delete this report?" else "Delete ${names.size} reports?") },
            text = { Text(if (names.size == 1) "The report will be deleted from this phone." else "${names.size} saved reports will be deleted from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    names.forEach { FeedbackStore.delete(app, it) }
                    confirmDelete = null; selection = null; refresh++
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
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
