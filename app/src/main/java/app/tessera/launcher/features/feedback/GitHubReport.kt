package app.tessera.launcher.features.feedback

import androidx.compose.ui.platform.LocalResources
import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.tessera.launcher.BuildConfig
import app.tessera.logic.feedback.GitHubIssue
import app.tessera.logic.feedback.IssueDraft
import app.tessera.logic.feedback.IssueField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Report on GitHub": a full-screen preview of exactly what the prefilled issue form will contain
 * (GitHub issues are public), then the issue form in the browser. Nothing leaves the phone until
 * the user submits the form on GitHub. Screenshot and log are never in the link; they can be shared
 * separately and attached by hand.
 */
@Composable
fun GitHubReportDialog(report: SavedReport, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val res = LocalResources.current
    val repo = BuildConfig.GITHUB_REPO
    val md by produceState<String?>(null, report.name) {
        value = withContext(Dispatchers.IO) { runCatching { FeedbackStore.reportMd(report) }.getOrDefault("") }
    }
    var title by rememberSaveable(report.name) { mutableStateOf<String?>(null) } // null: the default title
    var includeActivity by rememberSaveable(report.name) { mutableStateOf(false) }
    val text = md
    val draft: IssueDraft? = remember(text, title, includeActivity) {
        text?.let { GitHubIssue.fit(repo, it, title, includeActivity) }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // full-screen dialog window: status/navigation bar icons must follow the theme like the activity's
        val view = LocalView.current
        val lightBars = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                WindowCompat.getInsetsController(w, view).apply {
                    isAppearanceLightStatusBars = lightBars
                    isAppearanceLightNavigationBars = lightBars
                }
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close)) }
                    Text(stringResource(R.string.feedback_report_on_github), style = MaterialTheme.typography.titleLarge)
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.tertiaryContainer)) {
                        Row(Modifier.padding(16.dp)) {
                            Icon(Icons.Outlined.Public, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                stringResource(R.string.github_public_notice),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                    if (draft == null) {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else {
                        OutlinedTextField(
                            title ?: draft.title, { title = it.replace('\n', ' ') },
                            label = { Text(stringResource(R.string.github_field_title)) },
                            placeholder = { Text(draft.title) },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.github_include_details)) },
                            supportingContent = { Text(stringResource(R.string.github_include_details_summary)) },
                            trailingContent = { Switch(includeActivity, { includeActivity = it }) },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                        )
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                draft.fields.forEach { FieldPreview(it) }
                            }
                        }
                        if (draft.shortened) {
                            Text(
                                stringResource(R.string.github_shortened),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(stringResource(R.string.github_not_sent), style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (report.hasLog) stringResource(R.string.github_not_sent_with_log) else stringResource(R.string.github_not_sent_screenshot),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = report.hasScreenshot || report.hasLog || report.hasCrash,
                                onClick = { FeedbackStore.shareFiles(context, report, listOf("screenshot.png", "logcat.txt", "crash.txt")) },
                            ) {
                                Icon(Icons.Outlined.Share, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.feedback_share_files))
                            }
                            TextButton(onClick = {
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("Tessera report", text.orEmpty()))
                                Feedback.action("feedback: copied full report")
                            }) {
                                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.github_copy_full_report))
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                    Button(enabled = draft != null, onClick = {
                        val d = draft ?: return@Button
                        if (FeedbackStore.openInBrowser(context, GitHubIssue.url(repo, d))) {
                            Feedback.action("feedback: opened GitHub issue form")
                            onDismiss()
                        } else {
                            Toast.makeText(context, res.getString(R.string.github_no_browser), Toast.LENGTH_LONG).show()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.github_open))
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldPreview(f: IssueField) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(f.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
            if (f.value.isEmpty()) {
                Text(
                    stringResource(R.string.github_field_empty), Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(f.value, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
