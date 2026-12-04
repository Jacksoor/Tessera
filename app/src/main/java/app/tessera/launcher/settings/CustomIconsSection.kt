package app.tessera.launcher.settings

import app.tessera.launcher.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.graph
import app.tessera.launcher.ui.icons.AppIconImage
import app.tessera.launcher.ui.icons.LocalIconColors
import app.tessera.launcher.ui.icons.rememberIconColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Settings › Icons & theme › "Custom icons: N": every app with a picked icon image, with Reset
 * per icon. Icons whose image can't be read are marked (they show the app's normal icon).
 */
@Composable
fun CustomIconsSection() {
    val g = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val overrides by g.db.overrides().observeAll().collectAsState(emptyList())
    val apps by g.apps.apps.collectAsState()
    val unreadable by g.customIcons.unreadable.collectAsState()
    val custom = overrides.filter { it.customIconUri != null }
    var open by remember { mutableStateOf(false) }

    val broken = custom.count { "${it.componentKey}#${it.userSerial}" in unreadable }
    PreferenceGroup(null, listOf(
        { i, l ->
            PreferenceItem(
                stringResource(R.string.custom_icons_count, custom.size),
                when {
                    custom.isEmpty() -> stringResource(R.string.custom_icons_how)
                    broken > 0 -> pluralStringResource(R.plurals.custom_icons_broken, broken, broken)
                    else -> stringResource(R.string.custom_icons_tap)
                },
                i, l, Icons.Rounded.Image,
                onClick = if (custom.isEmpty()) null else ({ open = true }),
            )
        },
    ))

    if (open && custom.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.custom_icons_title)) },
            text = {
                CompositionLocalProvider(LocalIconColors provides rememberIconColors(isSystemInDarkTheme())) {
                    Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        custom.forEach { o ->
                            val key = AppKey(o.componentKey, o.userSerial)
                            val app = apps.firstOrNull { it.key == key }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                AppIconImage(app, o.customIconUri, 40.dp)
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                    Text(o.customLabel ?: app?.label ?: o.componentKey.substringBefore('/'),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                    if (key.toString() in unreadable) Text(stringResource(R.string.custom_icons_unreadable),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                    else if (app == null) Text(stringResource(R.string.custom_icons_not_installed), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        g.db.overrides().upsert(o.copy(customIconUri = null))
                                        g.customIcons.clearUnreadable(key)
                                        g.icons.invalidate()
                                    }
                                }) { Text(stringResource(R.string.action_reset)) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_done)) } },
        )
    }
}
