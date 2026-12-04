package app.tessera.launcher.features.feedback

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.data.db.ScreenEntity
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.settings.SettingsActivity
import app.tessera.launcher.ui.LauncherUi
import app.tessera.launcher.ui.drag.DragPayload
import app.tessera.launcher.ui.drag.LocalDragController
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

/**
 * Watches the launcher's UI state (through [LauncherHooks.rootOverlay]) and the settings route to
 * log recent actions and to describe the surface at capture time. Never logs gesture shapes or text
 * typed into search; sensitive names are redacted when the report is written.
 */
object FeedbackTrace {
    @Volatile private var ui: LauncherUi? = null
    @Volatile private var screens: List<ScreenEntity> = emptyList()
    @Volatile var drawerTab: DrawerTabEntity? = null
    @Volatile private var settingsRoute: String? = null
    /** Kept current from [Feedback.install]. */
    @Volatile var settings: LauncherSettings? = null

    /** Composed inside the launcher root (one instance). */
    @Composable
    fun LauncherObserver(u: LauncherUi) {
        val context = LocalContext.current
        val graph = context.graph
        ui = u
        val scr by graph.db.screens().observeAll().collectAsState(emptyList())
        screens = scr
        val drag = LocalDragController.current

        LaunchedEffect(u) { snapshotFlow { u.currentPage }.distinctUntilChanged().drop(1).collect { Feedback.action("home page ${it + 1}") } }
        LaunchedEffect(u) { snapshotFlow { u.drawerTargetOpen }.distinctUntilChanged().drop(1).collect { Feedback.action(if (it) "drawer opened" else "drawer closed") } }
        LaunchedEffect(u) { snapshotFlow { u.drawerSearch.isNotEmpty() }.distinctUntilChanged().drop(1).collect { if (it) Feedback.action("drawer search started") } }
        LaunchedEffect(u) { snapshotFlow { u.editMode }.distinctUntilChanged().drop(1).collect { Feedback.action("edit mode ${if (it) "on" else "off"}") } }
        LaunchedEffect(u) {
            snapshotFlow { u.openFolder?.item?.folderId }.distinctUntilChanged().drop(1).collect { id ->
                Feedback.action(if (id != null) "folder $id opened" else "folder closed")
            }
        }
        LaunchedEffect(u) {
            snapshotFlow { u.menu?.let { it::class.simpleName } }.distinctUntilChanged().drop(1).collect { m ->
                Feedback.action(if (m != null) "long-press menu ($m)" else "menu closed")
            }
        }
        LaunchedEffect(Unit) {
            // never which tab or how: just that hidden tabs were revealed / locked again
            var before = LauncherHooks.unlockedTabs.value.size
            LauncherHooks.unlockedTabs.collect { now ->
                if (now.size > before) Feedback.action("unlock") else if (now.isEmpty() && before > 0) Feedback.action("relock")
                before = now.size
            }
        }
        LaunchedEffect(u) { snapshotFlow { u.dialog != null }.distinctUntilChanged().drop(1).collect { if (it) Feedback.action("dialog opened") } }
        LaunchedEffect(u) { snapshotFlow { u.resizingWidget }.distinctUntilChanged().drop(1).collect { if (it != null) Feedback.action("widget resize started (item $it)") } }
        LaunchedEffect(u) { snapshotFlow { u.gridEditorFor?.id }.distinctUntilChanged().drop(1).collect { if (it != null) Feedback.action("grid editor opened (screen $it)") } }
        LaunchedEffect(u) { snapshotFlow { u.widgetPickerOpen }.distinctUntilChanged().drop(1).collect { if (it) Feedback.action("widget picker opened") } }
        LaunchedEffect(drag) {
            var last: String? = null
            var lastHover: String? = null
            snapshotFlow { Triple(drag.payload, drag.hover, drag.hoverZone) }.collect { (p, hover, zone) ->
                if (p != null) {
                    val desc = when (p) {
                        is DragPayload.NewApp -> "app ${p.key.packageName} from drawer"
                        is DragPayload.Existing -> "${p.item.type.name.lowercase()} ${p.key?.packageName ?: "#${p.item.id}"} from container ${p.item.container} (${p.item.cellX},${p.item.cellY})"
                    }
                    if (last == null) Feedback.action("drag started: $desc")
                    last = desc
                    lastHover = zone?.name?.let { "zone $it" } ?: hover?.let { "container ${it.container} cell (${it.cell.x},${it.cell.y})" }
                } else if (last != null) {
                    Feedback.action("drag ended over ${lastHover ?: "nothing"}")
                    last = null
                }
            }
        }
    }

    @Composable
    fun SettingsObserver(route: String?) {
        LaunchedEffect(route) {
            settingsRoute = route
            Feedback.action("settings page ${route ?: "?"}")
        }
    }

    fun surface(activity: Activity): List<String> {
        val extras = LauncherHooks.reportExtras.values.flatMap { runCatching { it() }.getOrDefault(emptyList()) }
        if (activity is SettingsActivity) return listOf("Surface: settings", "Settings page: ${settingsRoute ?: "main"}") + extras
        val u = ui ?: return listOf("Surface: ${activity.javaClass.simpleName}")
        val page = u.currentPage
        val screen = screens.sortedBy { it.position }.getOrNull(page)
        val out = ArrayList<String>()
        val drawerOpen = u.drawerTargetOpen || u.drawerProgress.value > 0.5f
        out += "Surface: " + when {
            u.openFolder != null -> "folder open over home"
            drawerOpen -> "app drawer"
            u.editMode -> "home (edit mode)"
            else -> "home"
        }
        out += "Page: ${page + 1} of ${screens.size}" + (screen?.let { ", grid ${it.cols}×${it.rows} (screen id ${it.id})" } ?: "")
        out += "Drawer: " + if (drawerOpen) {
            "open, tab ${drawerTab?.let { if (it.sensitive) "(sensitive tab)" else it.name } ?: "All"}" +
                (if (u.drawerSearch.isNotEmpty()) ", search active (${u.drawerSearch.length} chars)" else "")
        } else "closed"
        out += "Folder: " + (u.openFolder?.item?.let { "folder ${it.folderId} open (container ${it.container}, cell ${it.cellX},${it.cellY})" } ?: "none")
        out += "Edit mode: ${u.editMode}"
        u.menu?.let { out += "Menu: ${it::class.simpleName}" }
        if (u.dialog != null) out += "Dialog: open"
        u.resizingWidget?.let { out += "Widget resize: item $it" }
        u.gridEditorFor?.let { out += "Grid editor: screen ${it.id}" }
        if (u.widgetPickerOpen) out += "Widget picker: open"
        out += "Sensitive tabs unlocked: ${LauncherHooks.unlockedTabs.value.size}"
        out += extras
        return out
    }

    fun settings(): List<String> {
        val base = settings?.toString()?.removePrefix("LauncherSettings(")?.removeSuffix(")")?.split(", ")?.map { it.replace("=", ": ") }.orEmpty()
        return base + listOf(
            "Shake to report: ${Feedback.shakeOn}",
            "Tabs hidden from All: ${LauncherHooks.tabsHiddenFromAll.size}",
        )
    }
}
