package app.tessera.launcher.features

import app.tessera.launcher.R
import android.app.Application
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import app.tessera.launcher.features.backup.BackupRoutes
import app.tessera.launcher.features.backup.BackupScreen
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.Tune
import app.tessera.launcher.data.db.ItemType
import app.tessera.launcher.features.categorize.Categorization
import app.tessera.launcher.features.categorize.NewAppsHeader
import app.tessera.launcher.features.categorize.QuickSortContent
import app.tessera.launcher.features.categorize.moveToTabContributor
import app.tessera.launcher.features.folders.FolderManager
import app.tessera.launcher.features.folders.FolderSettingsDialog
import app.tessera.launcher.features.folders.TesseraFolderIcon
import app.tessera.launcher.features.folders.TesseraFolderPopup
import app.tessera.launcher.features.importer.ImportRoutes
import app.tessera.launcher.features.importer.NeoImportScreen
import app.tessera.launcher.features.onboarding.OnboardingOverlay
import app.tessera.launcher.features.importer.NovaImportScreen
import app.tessera.launcher.features.sensitive.HomeReveal
import app.tessera.launcher.features.home.HomePage
import app.tessera.launcher.features.widgets.WidgetScales
import app.tessera.launcher.features.sensitive.HiddenAppsGuard
import app.tessera.launcher.features.sensitive.RevealLock
import app.tessera.launcher.features.sensitive.SensitiveTabs
import app.tessera.launcher.features.sensitive.TabVisibilityScreen
import app.tessera.launcher.features.tabs.DrawerTabMenu
import app.tessera.launcher.features.tabs.TabVisibility
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.AppMenuAction
import app.tessera.launcher.hooks.AppMenuContributor
import app.tessera.launcher.hooks.FolderMenuContributor
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.hooks.SettingsPageEntry
import app.tessera.launcher.features.feedback.Feedback
import app.tessera.launcher.features.feedback.CrashCapture
import app.tessera.launcher.features.feedback.FeedbackSettingsScreen
import app.tessera.launcher.features.feedback.FeedbackSnackbarHost
import app.tessera.launcher.features.feedback.FeedbackTrace
import androidx.compose.material.icons.outlined.BugReport
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Entry point for the features module (folders, sensitive tabs, categorization, import).
 * Called once from TesseraApp.onCreate.
 */
object Features {
    fun install(app: Application) {
        // first: crash capture (uncaught-exception handler; picks up the previous run's crash)
        CrashCapture.install(app)
        val folders = FolderManager(app)

        // ---------------- folders
        LauncherHooks.folderIcon = { TesseraFolderIcon(it) }
        LauncherHooks.folderPopup = { TesseraFolderPopup(it) }
        LauncherHooks.onDropOnItem = { drop ->
            val t = drop.target
            when {
                drop.draggedItem?.id == t.id -> false
                t.type == ItemType.FOLDER && t.folderId != null -> {
                    folders.addToFolder(t.folderId, drop.dropped, drop.draggedItem); true
                }
                t.type == ItemType.APP && t.componentKey != null &&
                    !(t.componentKey == drop.dropped.componentKey && t.userSerial == drop.dropped.userSerial) -> {
                    folders.createFolder(t, drop.dropped, drop.draggedItem); true
                }
                else -> false
            }
        }
        LauncherHooks.folderMenuContributors += FolderMenuContributor { folder, _ ->
            listOf(
                AppMenuAction("folder_settings", app.getString(R.string.folder_menu_settings), Icons.Outlined.Tune) { host ->
                    host.showDialog { dismiss -> FolderSettingsDialog(folder, folders, dismiss) }
                },
                AppMenuAction("folder_tidy", app.getString(R.string.folder_menu_tidy), Icons.Outlined.CleaningServices) { host ->
                    app.graph.appScope.launch { folders.compact(folder.id) }
                    host.toast(app.getString(R.string.folder_tidied_toast))
                },
            )
        }
        LauncherHooks.appMenuContributors += AppMenuContributor { ctx ->
            val fid = ctx.folderId ?: return@AppMenuContributor emptyList()
            listOf(
                AppMenuAction("folder_remove", app.getString(R.string.folder_menu_remove_app), Icons.Outlined.Logout) { _ ->
                    app.graph.appScope.launch {
                        val slot = app.graph.db.folders().getSlots(fid)
                            .firstOrNull { it.componentKey == ctx.app.key.componentKey && it.userSerial == ctx.app.key.userSerial }
                        slot?.let { folders.removeSlot(fid, it.slotIndex) }
                    }
                },
            )
        }

        // ---------------- categorization
        LauncherHooks.appMenuContributors += moveToTabContributor(app)
        LauncherHooks.drawerHeader = { p ->
            FeedbackTrace.drawerTab = p.currentTab
            androidx.compose.runtime.LaunchedEffect(p.currentTab?.id) {
                Feedback.action("drawer tab " + (p.currentTab?.let { if (it.sensitive) "(sensitive tab)" else "\"${it.name}\"" } ?: "All"))
            }
            HomeReveal.ApplyPendingTab(p)
            NewAppsHeader(app, p)
        }
        Categorization.install(app)

        // ---------------- tabs: sensitive + hidden from All
        TabVisibility.install(app)

        // ---------------- feedback reports (shake / Settings › Report an issue…)
        Feedback.install(app)
        LauncherHooks.rootOverlay = { ui -> FeedbackTrace.LauncherObserver(ui); FeedbackSnackbarHost(crashPrompt = true) }
        // ---------------- introduction on the first start (over the launcher, below the feedback snackbar)
        LauncherHooks.onboarding = { s -> OnboardingOverlay(s) }
        LauncherHooks.settingsOverlay = { route -> FeedbackTrace.SettingsObserver(route); FeedbackSnackbarHost() }
        SensitiveTabs.install(app)
        // optional fingerprint / screen-lock check before hidden tabs show, and on the settings that expose them
        RevealLock.install(app)
        LauncherHooks.guardReveal = { context, scope, reveal -> RevealLock.runGuarded(context, scope, reveal) }
        LauncherHooks.hiddenAppsGuard = { content -> HiddenAppsGuard(content) }
        HomePage.install(app)
        WidgetScales.install(app)
        // Debug builds only: `adb shell am broadcast -a app.tessera.launcher.debug.FOLDER_ADD --el folder <id> --ei count <n>`
        // adds the next n launchable apps through the real addToFolder (edge-aware growth) — for on-device checks.
        if (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            androidx.core.content.ContextCompat.registerReceiver(app, object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                    val fid = i.getLongExtra("folder", -1L)
                    val n = i.getIntExtra("count", 1)
                    app.graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val inside = app.graph.db.folders().getSlots(fid).map { it.componentKey }.toSet()
                        app.graph.apps.apps.value.filter { it.key.componentKey !in inside }.take(n).forEach { folders.addToFolder(fid, it.key) }
                    }
                }
            }, android.content.IntentFilter("app.tessera.launcher.debug.FOLDER_ADD"), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        }
        // folders are square-only now: convert circle/hexagon/old spiral slots once (idempotent, flagged)
        app.graph.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { folders.migrateToSquare() }
            // a folder left with one app (e.g. the others uninstalled) collapses into that app
            app.graph.db.folders().observeAllSlots()
                .map { slots -> slots.groupingBy { it.folderId }.eachCount().filterValues { it == 1 }.keys }
                .distinctUntilChanged()
                .collect { singles ->
                    if (singles.isNotEmpty()) runCatching { folders.collapseSingles() }
                        .onSuccess { if (it > 0) Feedback.action("collapsed $it one-app folder(s)") }
                }
        }
        LauncherHooks.homePagerOverscroll = { pager -> HomeReveal.overscroll(pager) }
        LauncherHooks.drawerTabMenu = { p -> DrawerTabMenu(p) }

        // ---------------- settings pages
        LauncherHooks.settingsPages += SettingsPageEntry(
            "feedback_reports", R.string.feedback_settings_title, R.string.feedback_settings_summary, Icons.Outlined.BugReport,
        ) { FeedbackSettingsScreen() }
        LauncherHooks.settingsPages += SettingsPageEntry(
            BackupRoutes.BACKUP, R.string.backup_title, R.string.backup_summary, Icons.Outlined.SettingsBackupRestore,
        ) { BackupScreen() }
        LauncherHooks.settingsPages += SettingsPageEntry(
            ImportRoutes.NEO, R.string.import_neo_title, R.string.import_summary, Icons.Outlined.Download,
        ) { NeoImportScreen() }
        LauncherHooks.settingsPages += SettingsPageEntry(
            ImportRoutes.NOVA, R.string.import_nova_title, R.string.import_summary, Icons.Outlined.Download,
        ) { NovaImportScreen() }
        LauncherHooks.settingsPages += SettingsPageEntry(
            "sensitive_tabs", R.string.tab_visibility_title, R.string.tab_visibility_summary, Icons.Outlined.Lock,
        ) { TabVisibilityScreen() }
        LauncherHooks.settingsPages += SettingsPageEntry(
            "sort_apps", R.string.sort_apps_title, R.string.sort_apps_summary, Icons.Outlined.AutoAwesome,
        ) { QuickSortContent(app, lazy = false) }
    }
}
