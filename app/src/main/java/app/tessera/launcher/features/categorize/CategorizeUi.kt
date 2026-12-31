package app.tessera.launcher.features.categorize

import app.tessera.launcher.ui.SystemBars
import app.tessera.launcher.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.app.Application
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.AppMenuAction
import app.tessera.launcher.hooks.AppMenuContributor
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.ui.icons.AppIconImage
import kotlinx.coroutines.launch

/** Long-press "Move to tab…" (Nova style). */
fun moveToTabContributor(app: Application) = AppMenuContributor { ctx ->
    listOfNotNull(
        AppMenuAction("mark_seen", app.getString(R.string.menu_mark_seen), Icons.Outlined.Visibility) { _ ->
            app.graph.apps.markSeen(ctx.app.key)
        }.takeIf { app.graph.apps.newKeys.value.contains(ctx.app.key) },
        AppMenuAction("move_to_tab", app.getString(R.string.menu_move_to_tab), Icons.AutoMirrored.Outlined.DriveFileMove) { host ->
            host.showDialog { dismiss -> MoveToTabDialog(app, ctx.app, dismiss) }
        },
    )
}

/**
 * "Move “App” to": a Material 3 dialog with a fixed width that opens at its final size (it waits
 * for the tab data instead of growing as it arrives; no animateContentSize). One row per tab with a
 * radio mark on the current tab, the suggested tab highlighted (or offered as a new tab), then
 * "New tab…" (inline name field) and "Remove from tab". The list scrolls only when it is taller
 * than the screen allows.
 */
@Composable
fun MoveToTabDialog(app: Application, info: AppInfo, dismiss: () -> Unit) {
    val graph = app.graph
    val scope = rememberCoroutineScope()
    val unlocked by LauncherHooks.unlockedTabs.collectAsState()
    // both lists at once, so the dialog never opens half-filled
    val data by produceState<Pair<List<DrawerTabEntity>, List<app.tessera.launcher.data.db.TabMembershipEntity>>?>(null) {
        kotlinx.coroutines.flow.combine(graph.db.tabs().observeTabs(), graph.db.tabs().observeMembership()) { t, m -> t to m }
            .collect { value = it }
    }
    var newName by remember { mutableStateOf<String?>(null) }
    val (tabs, members) = data ?: return

    val visible = tabs.filter { !it.sensitive || it.id in unlocked }.sortedBy { it.position }
    val current = members.filter { it.componentKey == info.key.componentKey && it.userSerial == info.key.userSerial }.map { it.tabId }.toSet()
    val context = LocalContext.current
    val suggestion = remember(tabs, members) { Categorization.suggest(context, info, Categorization.tabDescriptors(tabs, members, graph.apps.apps.value.map { it.key }.toSet())) }
    val suggestedId = suggestion?.tabId?.takeIf { it !in current }
    val suggestNew = suggestion?.takeIf { it.tabId == null && visible.none { t -> t.name.equals(it.tabName, ignoreCase = true) } }

    fun move(id: Long) = scope.launch { Categorization.moveToTab(app, info.key, id); dismiss() }
    fun create(name: String) = scope.launch { Categorization.createTabAndMove(app, info.key, name.trim()); dismiss() }

    AlertDialog(
        onDismissRequest = dismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 420.dp).fillMaxWidth(),
        title = { Text(stringResource(R.string.move_to_tab_title, info.label), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                suggestNew?.let { sg ->
                    TabRow(
                        title = sg.tabName, subtitle = stringResource(R.string.move_to_tab_suggested_new), selected = false, highlighted = true,
                        leading = { Icon(Icons.Outlined.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary) },
                        onClick = { create(sg.tabName) },
                    )
                }
                visible.forEach { t ->
                    TabRow(
                        title = t.name,
                        subtitle = when {
                            t.id == suggestedId -> stringResource(R.string.move_to_tab_suggested)
                            t.id in current -> stringResource(R.string.move_to_tab_current)
                            else -> null
                        },
                        selected = t.id in current,
                        highlighted = t.id == suggestedId,
                        trailing = if (t.sensitive) ({ Icon(Icons.Outlined.Lock, stringResource(R.string.move_to_tab_sensitive), Modifier.size(18.dp)) }) else null,
                        onClick = { if (t.id in current && current.size == 1) dismiss() else move(t.id) },
                    )
                }
                androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 4.dp))
                if (newName == null) {
                    TabRow(
                        title = stringResource(R.string.move_to_tab_new), subtitle = null, selected = false, highlighted = false,
                        leading = { Icon(Icons.Outlined.Add, null) },
                        onClick = { newName = "" },
                    )
                } else {
                    OutlinedTextField(
                        newName!!, { newName = it }, label = { Text(stringResource(R.string.move_to_tab_new_name)) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    )
                }
                TabRow(
                    title = stringResource(R.string.move_to_tab_remove), subtitle = if (current.isEmpty()) stringResource(R.string.move_to_tab_not_in_tab) else null, selected = false, highlighted = false,
                    enabled = current.isNotEmpty(),
                    leading = { Icon(Icons.Outlined.RemoveCircleOutline, null) },
                    onClick = { scope.launch { Categorization.removeFromTabs(app, info.key); dismiss() } },
                )
            }
        },
        confirmButton = {
            if (newName != null) TextButton(enabled = !newName.isNullOrBlank(), onClick = { create(newName!!) }) { Text(stringResource(R.string.action_create)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** One row of [MoveToTabDialog]: radio mark (or [leading]), title, optional subtitle; highlighted = suggested. */
@Composable
private fun TabRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    highlighted: Boolean,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clip(shape)
            .then(if (highlighted) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            if (leading != null) leading() else androidx.compose.material3.RadioButton(selected = selected, onClick = null, enabled = enabled)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (highlighted) MaterialTheme.colorScheme.onSecondaryContainer else color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(
                subtitle, style = MaterialTheme.typography.labelMedium,
                color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
    }
}

/**
 * Quick-sort list for uncategorized apps: new apps first, then every app that is in no tab.
 * Each row offers the suggested tab (preselected look) and all other tabs as chips.
 */
@Composable
fun QuickSortContent(
    app: Application,
    includeAllUncategorized: Boolean = true,
    onDone: (() -> Unit)? = null,
    /** false when hosted in an already scrolling container (settings page). */
    lazy: Boolean = true,
) {
    val graph = app.graph
    val scope = rememberCoroutineScope()
    val apps by graph.apps.apps.collectAsState()
    val tabs by graph.db.tabs().observeTabs().collectAsState(emptyList())
    val members by graph.db.tabs().observeMembership().collectAsState(emptyList())
    val news by graph.db.newApps().observeAll().collectAsState(emptyList())
    val overrides by graph.db.overrides().observeAll().collectAsState(emptyList())

    val hidden = overrides.filter { it.hidden }.map { AppKey(it.componentKey, it.userSerial) }.toSet()
    val inTab = members.map { AppKey(it.componentKey, it.userSerial) }.toSet()
    val newKeys = news.map { AppKey(it.componentKey, it.userSerial) }
    val byKey = apps.associateBy { it.key }
    val list: List<AppInfo> = (newKeys.mapNotNull { byKey[it] } +
        if (includeAllUncategorized) apps.filter { it.key !in inTab && it.key !in hidden } else emptyList())
        .distinctBy { it.key }
    val open = tabs.filter { !it.sensitive }
    val descriptors = remember(tabs, members, apps) { Categorization.tabDescriptors(tabs, members, apps.map { it.key }.toSet()) }
    val context = LocalContext.current
    val suggestions = remember(list, descriptors) { list.associate { it.key to Categorization.suggest(context, it, descriptors) } }

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.sort_apps_count, list.size, list.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            val acceptable = list.filter { suggestions[it.key]?.tabId != null }
            if (acceptable.isNotEmpty()) {
                Button(onClick = {
                    scope.launch { acceptable.forEach { a -> Categorization.moveToTab(app, a.key, suggestions[a.key]!!.tabId!!) } }
                }) { Text(pluralStringResource(R.plurals.sort_accept_suggestions, acceptable.size, acceptable.size)) }
            }
        }
        if (list.isEmpty()) {
            Text(stringResource(R.string.sort_all_sorted), Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge)
            onDone?.let { TextButton(onClick = it, modifier = Modifier.padding(horizontal = 16.dp)) { Text(stringResource(R.string.action_close)) } }
        }
        val row: @Composable (AppInfo) -> Unit = { a ->
                val s = suggestions[a.key]
                val isNew = a.key in newKeys
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).animateContentSize()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIconImage(a.key, 40.dp)
                        Text(a.label, Modifier.padding(start = 12.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (isNew) Badge { Text(stringResource(R.string.badge_new)) }
                        TextButton(onClick = { scope.launch { Categorization.dismissNew(app, a.key) } }, enabled = isNew) { Text(stringResource(R.string.action_skip)) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 52.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (s != null && s.tabId == null) {
                            AssistChip(
                                onClick = { scope.launch { Categorization.createTabAndMove(app, a.key, s.tabName) } },
                                label = { Text(stringResource(R.string.sort_new_tab_chip, s.tabName)) },
                                leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp)) },
                            )
                        }
                        val ordered = open.sortedByDescending { it.id == s?.tabId }
                        ordered.forEach { t: DrawerTabEntity ->
                            FilterChip(
                                selected = t.id == s?.tabId,
                                onClick = { scope.launch { Categorization.moveToTab(app, a.key, t.id) } },
                                label = { Text(t.name) },
                                leadingIcon = if (t.id == s?.tabId) { { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp)) } } else null,
                            )
                        }
                    }
                }
        }
        if (lazy) LazyColumn { items(list, key = { it.key.toString() }) { row(it) } }
        else Column { list.forEach { key(it.key.toString()) { row(it) } } }
    }
}

/** Drawer header chip: "N new apps · Sort" → quick-sort sheet. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun NewAppsHeader(app: Application, p: app.tessera.launcher.hooks.DrawerHeaderParams) {
    if (p.newApps.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        AssistChip(
            onClick = {
                p.host.showDialog { dismiss ->
                    val sheet = androidx.compose.material3.rememberModalBottomSheetState()
                    androidx.compose.material3.ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet,
                        properties = SystemBars.sheetProperties(sheet)) {
                        QuickSortContent(app, includeAllUncategorized = false, onDone = dismiss)
                    }
                }
            },
            label = { Text(pluralStringResource(R.plurals.new_apps_chip, p.newApps.size, p.newApps.size)) },
            leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp)) },
        )
    }
}

@Composable
private fun clearItem() = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)
