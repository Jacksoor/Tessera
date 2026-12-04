package app.tessera.launcher.features.feedback

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.tessera.launcher.ui.theme.TesseraTheme
import kotlinx.coroutines.launch

/** The report screen: preview, note, include-log, Discard / Save. Save closes it and shows a snackbar. */
class FeedbackActivity : ComponentActivity() {
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val capture = Feedback.pending?.takeIf { it.id == intent.getLongExtra(EXTRA_ID, -1) }
        if (capture == null) { finish(); return }
        enableEdgeToEdge()
        setContent {
            TesseraTheme {
                ReportScreen(
                    capture,
                    onDiscard = { done = true; Feedback.action("feedback report discarded"); finish() },
                    onSaved = { name, then ->
                        done = true
                        Feedback.action("feedback report saved" + when (then) { null -> ""; GITHUB -> " (and report on GitHub)"; else -> " (and send to $then)" })
                        if (then != null) {
                            // the list opens with this report's GitHub preview, or sends it to the target;
                            // closing the preview or finishing the send returns to the list
                            if (then == GITHUB) Feedback.pendingGitHub = name else Feedback.pendingTarget = name to then
                            startActivity(
                                android.content.Intent(this, app.tessera.launcher.settings.SettingsActivity::class.java)
                                    .putExtra(app.tessera.launcher.settings.SettingsActivity.EXTRA_ROUTE, "feedback_reports")
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK),
                            )
                        } else {
                            Feedback.snackbar.tryEmit(getString(R.string.feedback_saved_snackbar, name))
                        }
                        finish()
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        // Discard by Back/task removal too; a rotation keeps the capture
        if (!isChangingConfigurations) Feedback.finished()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ID = "capture_id"
        /** "Save & report on GitHub"; any other follow-up is a [ReportTarget.id]. */
        const val GITHUB = "github"
    }
}

@Composable
private fun ReportScreen(capture: PendingCapture, onDiscard: () -> Unit, onSaved: (name: String, then: String?) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val targets = remember { ReportTargets.available(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var note by rememberSaveable { mutableStateOf("") }
    var includeLog by rememberSaveable { mutableStateOf(true) }
    var phase by remember { mutableStateOf<Int?>(null) } // null idle, else the string of "Preparing…" or "Saving…"
    var error by remember { mutableStateOf<String?>(null) }

    BackHandler { if (phase == null) onDiscard() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(stringResource(R.string.feedback_report_title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
                Text(
                    stringResource(
                        R.string.feedback_captured,
                        java.text.DateFormat.getTimeInstance().format(java.util.Date(capture.snapshot.capturedAt)),
                        when (capture.snapshot.trigger) {
                            Feedback.TRIGGER_SHAKE -> stringResource(R.string.feedback_trigger_shake)
                            Feedback.TRIGGER_SETTINGS -> stringResource(R.string.feedback_trigger_settings)
                            Feedback.TRIGGER_CRASH -> stringResource(R.string.feedback_trigger_crash)
                            else -> capture.snapshot.trigger
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                capture.snapshot.crash?.let { crash ->
                    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.feedback_crash_attached), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(
                                app.tessera.logic.feedback.CrashText.summary(crash, frames = 2).take(4).joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer,
                                maxLines = 6, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                val shot = capture.screenshot
                if (shot != null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Image(
                            shot.asImageBitmap(), stringResource(R.string.feedback_screenshot),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.heightIn(max = 320.dp).clip(RoundedCornerShape(16.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
                        )
                    }
                } else {
                    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.VisibilityOff, null)
                            Spacer(Modifier.width(12.dp))
                            Text(if (capture.snapshot.screenshotOmitted != null) stringResource(R.string.feedback_no_screenshot_sensitive) else stringResource(R.string.feedback_no_screenshot))
                        }
                    }
                }
                OutlinedTextField(
                    note, { note = it }, label = { Text(stringResource(R.string.feedback_what_happened)) },
                    minLines = 3, modifier = Modifier.fillMaxWidth(), enabled = phase == null,
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.feedback_include_log)) },
                    supportingContent = { Text(stringResource(R.string.feedback_include_log_summary)) },
                    trailingContent = { Switch(includeLog, { includeLog = it }, enabled = phase == null) },
                )
                Text(
                    stringResource(R.string.feedback_report_privacy),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let {
                    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
                        Text(stringResource(R.string.feedback_save_failed, it), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
            fun save(then: String?) {
                error = null
                phase = if (capture.prepared.isCompleted) R.string.feedback_saving else R.string.feedback_preparing
                scope.launch {
                    runCatching {
                        capture.prepared.await()
                        phase = R.string.feedback_saving
                        FeedbackStore.save(context.applicationContext, capture, note, includeLog)
                    }.onSuccess { onSaved(it, then) }.onFailure { error = it.message ?: it.toString(); phase = null }
                }
            }
            // extra report targets (local overlay) above the standard buttons
            if (targets.isNotEmpty()) Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                targets.forEach { t -> Button(onClick = { save(t.id) }, enabled = phase == null) { Text(stringResource(R.string.feedback_save_and_send_to, t.label)) } }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                phase?.let {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.weight(1f))
                }
                if (phase == null) TextButton(onClick = onDiscard) { Text(stringResource(R.string.action_discard)) }
                OutlinedButton(onClick = { save(null) }, enabled = phase == null) { Text(stringResource(R.string.action_save)) }
                Button(onClick = { save(FeedbackActivity.GITHUB) }, enabled = phase == null) { Text(stringResource(R.string.feedback_save_and_report_github)) }
            }
        }
    }
}
