package app.tessera.launcher.features.sensitive

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.features.tabs.TabActions
import app.tessera.launcher.features.tabs.TabVisibility
import app.tessera.launcher.ui.reorder.ReorderableColumn
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.logic.tabs.TabOrder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Settings › Tab visibility: the side of the hidden tabs (segmented control, or drag the Sensitive
 * tabs group above/below the tabs), tab order (drag), per-tab Sensitive + Hide from All, and the
 * reveal pull distance, and the optional fingerprint / screen-lock check ([RevealLock]), which also
 * guards this page while hidden tabs exist.
 */
@Composable
fun TabVisibilityScreen() {
    val tabs by LocalContext.current.graph.db.tabs().observeTabs().collectAsState(null)
    RevealLock.Guarded(
        guarded = tabs?.any { it.sensitive },
        title = "Open Tab visibility",
        locked = { unlock -> RevealLock.LockedPage("Hidden tabs are protected. Unlock to change them.", unlock) },
    ) { TabVisibilityContent() }
}

@Composable
private fun TabVisibilityContent() {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val tabs by graph.db.tabs().observeTabs().collectAsState(emptyList())
    val settings by graph.settings.settings.collectAsState(null)
    var reveal by remember { mutableFloatStateOf(SensitiveTabs.REVEAL_DEFAULT) }
    LaunchedEffect(Unit) {
        graph.settings.raw.first()[SensitiveTabs.REVEAL_THRESHOLD_KEY]?.toFloatOrNull()?.let {
            reveal = it.coerceIn(SensitiveTabs.REVEAL_RANGE)
        }
    }

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Sensitive tabs are hidden in the drawer and lock again when the drawer closes or the screen turns off. " +
                "\"Hide its apps from All\" keeps a tab's apps out of the All page.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        val lockOn by graph.settings.raw.map { it[RevealLock.KEY] == "true" }.collectAsState(false)
        val toggleLock = { on: Boolean -> scope.launch { RevealLock.setRequired(context, on) }; Unit }
        Row(
            Modifier.fillMaxWidth().clickable { toggleLock(!lockOn) }.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Require fingerprint or screen lock to reveal", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Asks before hidden tabs appear, and before this page or Hidden apps open.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(lockOn, { on -> toggleLock(on) })
        }
        // the side of the hidden tabs is the stored setting; dragging the group block just writes it
        val side = settings?.sensitiveRevealSide ?: TabOrder.Side.RIGHT
        val setSide = { s: TabOrder.Side -> if (s != side) scope.launch { TabActions.setSide(app, s) } }
        SectionLabel("Hidden tabs side")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            listOf(TabOrder.Side.LEFT to "Left", TabOrder.Side.RIGHT to "Right").forEachIndexed { i, (s, label) ->
                SegmentedButton(
                    selected = side == s, onClick = { setSide(s) },
                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                ) { Text(label, maxLines = 1) }
            }
        }
        Text(
            if (side == TabOrder.Side.LEFT) "Before All. Reveal them by pulling right on the first tab, or on the first home page."
            else "After the last tab. Reveal them by pulling left on the last tab, or on the last home page.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        if (tabs.isEmpty()) Text("No drawer tabs yet.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium)
        else {
            // drawer order, left to right: the hidden group before All (LEFT) or after the last tab (RIGHT)
            val ordered = TabActions.displayOrder(tabs, side)
            val visible = ordered.filter { !it.sensitive }
            val hidden = ordered.filter { it.sensitive }
            val save = { newVisible: List<Long>, newHidden: List<Long> -> scope.launch { TabActions.applyOrder(app, newVisible + newHidden) } }
            Text(
                "Drag ≡ (or long-press a tab) to change the drawer order. Drag the Sensitive tabs group above or below the tabs to put it before All or after the last tab.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            val groups = buildList {
                if (visible.isNotEmpty()) add(GROUP_VISIBLE)
                if (hidden.isNotEmpty()) add(if (side == TabOrder.Side.LEFT) 0 else size, GROUP_HIDDEN)
            }
            ReorderableColumn(
                groups, key = { it }, longPressDrag = false, spacing = 12.dp,
                onReorder = { keys -> setSide(if (keys.first() == GROUP_HIDDEN) TabOrder.Side.LEFT else TabOrder.Side.RIGHT) },
            ) { group, dragging, handle ->
                if (group == GROUP_VISIBLE) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Tabs (after All)")
                    ReorderableColumn(visible, key = { it.id }, onReorder = { ids -> save(ids, hidden.map { it.id }) }) { tab, d, h ->
                        TabCard(
                            tab, d, h,
                            onSensitive = { on -> scope.launch { TabActions.setSensitive(app, tab.id, on) } },
                            onHideFromAll = { hide -> scope.launch { TabVisibility.set(app, tab.id, hide) } },
                        )
                    }
                } else Column(
                    Modifier.background(
                        if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                        RoundedCornerShape(12.dp),
                    ).padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.DragHandle, contentDescription = "Drag the group above or below the tabs",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = handle.padding(start = 4.dp).size(48.dp).padding(12.dp),
                        )
                        Text("Sensitive tabs", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text(
                            if (side == TabOrder.Side.LEFT) "before All" else "after the last tab",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 16.dp),
                        )
                    }
                    ReorderableColumn(hidden, key = { it.id }, onReorder = { ids -> save(visible.map { it.id }, ids) }) { tab, d, h ->
                        TabCard(
                            tab, d, h,
                            onSensitive = { on -> scope.launch { TabActions.setSensitive(app, tab.id, on) } },
                            onHideFromAll = { hide -> scope.launch { TabVisibility.set(app, tab.id, hide) } },
                        )
                    }
                }
            }
        }

        Text("Reveal pull distance", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
        Text(
            "How far to keep pulling before hidden tabs appear (a short pull just stretches). " +
                "Pulls that start at the screen edge are the system back gesture and never count.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Slider(
                reveal, { reveal = it }, valueRange = SensitiveTabs.REVEAL_RANGE,
                onValueChangeFinished = { scope.launch { graph.settings.set(SensitiveTabs.REVEAL_THRESHOLD_KEY, "%.2f".format(java.util.Locale.ROOT, reveal)) } },
                modifier = Modifier.weight(1f),
            )
            Text("${(reveal * 100).roundToInt()} %", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

private const val GROUP_VISIBLE = 0L
private const val GROUP_HIDDEN = 1L

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp))
}

@Composable
private fun TabCard(
    tab: DrawerTabEntity,
    dragging: Boolean,
    handle: Modifier,
    onSensitive: (Boolean) -> Unit,
    onHideFromAll: (Boolean) -> Unit,
) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        colors = if (dragging) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest) else CardDefaults.cardColors(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.DragHandle, contentDescription = "Drag to reorder",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = handle.padding(start = 4.dp).size(48.dp).padding(12.dp),
            )
            Column(Modifier.weight(1f).padding(top = 12.dp, bottom = 12.dp, end = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tab.name, style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sensitive (hidden until revealed)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(tab.sensitive, onSensitive)
                }
                if (!tab.sensitive) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Hide its apps from All", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(tab.id in LauncherHooks.tabsHiddenFromAll, onHideFromAll)
                    }
                }
            }
        }
    }
}
