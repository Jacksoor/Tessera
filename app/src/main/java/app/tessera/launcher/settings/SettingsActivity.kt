package app.tessera.launcher.settings

import android.content.Intent
import app.tessera.launcher.BuildConfig
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Dock
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.tessera.launcher.data.settings.IconTheme
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.data.settings.SettingsRepository.Keys
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.ui.theme.TesseraTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class SettingsActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ROUTE = "route"
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val s by graph.settings.settings.collectAsState(LauncherSettings())
            val smoke = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
                intent.getBooleanExtra("smoke", false)
            // features hook: EXTRA_ROUTE opens that page on top of the main page (e.g. Feedback reports); fresh start only
            val route = if (savedInstanceState == null) intent.getStringExtra(EXTRA_ROUTE) else null
            TesseraTheme(dynamicColor = s.dynamicColor) { SettingsNav(s, smoke, route) { finish() } }
        }
    }
}

private object Routes {
    const val MAIN = "main"; const val HOME = "home"; const val DOCK = "dock"; const val DRAWER = "drawer"
    const val FOLDERS = "folders"; const val ICONS = "icons"; const val ABOUT = "about"
}

@Composable
private fun SettingsNav(s: LauncherSettings, smoke: Boolean, startRoute: String? = null, onExit: () -> Unit) {
    val nav = rememberNavController()
    if (startRoute != null) androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { nav.navigate(startRoute) } }
    if (smoke) {
        // Debug-only: visit every page once so a page breaking the scroll contract crashes here.
        androidx.compose.runtime.LaunchedEffect(Unit) {
            val routes = listOf(Routes.HOME, Routes.DOCK, Routes.DRAWER, Routes.FOLDERS, Routes.ICONS, Routes.ABOUT) +
                LauncherHooks.settingsPages.map { it.route }
            for (r in routes) {
                nav.navigate(r); kotlinx.coroutines.delay(700)
                android.util.Log.i("SettingsSmoke", "visited $r")
                nav.popBackStack(); kotlinx.coroutines.delay(300)
            }
            android.util.Log.i("SettingsSmoke", "OK ${routes.size} pages")
        }
    }
    NavHost(
        nav, Routes.MAIN,
        enterTransition = { slideInHorizontally { it / 4 } + fadeIn() },
        exitTransition = { fadeOut() },
        popEnterTransition = { fadeIn() },
        popExitTransition = { slideOutHorizontally { it / 4 } + fadeOut() },
    ) {
        composable(Routes.MAIN) { MainPage(onBack = onExit) { nav.navigate(it) } }
        composable(Routes.HOME) { HomePage(s) { nav.popBackStack() } }
        composable(Routes.DOCK) { DockPage(s) { nav.popBackStack() } }
        composable(Routes.DRAWER) { DrawerPage(s) { nav.popBackStack() } }
        composable(Routes.FOLDERS) { FoldersPage(s) { nav.popBackStack() } }
        composable(Routes.ICONS) { IconsPage(s) { nav.popBackStack() } }
        composable(Routes.ABOUT) { AboutPage { nav.popBackStack() } }
        LauncherHooks.settingsPages.forEach { page ->
            composable(page.route) { SettingsScaffold(page.title, { nav.popBackStack() }) { page.content() } /* contract: see SettingsPageEntry */ }
        }
    }
    val current by nav.currentBackStackEntryAsState()
    LauncherHooks.settingsOverlay(current?.destination?.route)
}

// ----------------------------------------------------------------------- building blocks (NeoLauncher style)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(behavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    FilledTonalIconButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                },
                scrollBehavior = behavior,
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pad).padding(horizontal = 16.dp),
        ) {
            content()
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
fun GroupItemShape(index: Int, lastIndex: Int) = RoundedCornerShape(
    topStart = if (index == 0) 24.dp else 6.dp, topEnd = if (index == 0) 24.dp else 6.dp,
    bottomStart = if (index == lastIndex) 24.dp else 6.dp, bottomEnd = if (index == lastIndex) 24.dp else 6.dp,
)

/** A titled group of items; children are laid out with NeoLauncher's joined-card look. */
@Composable
fun PreferenceGroup(heading: String?, items: List<@Composable (shapeIndex: Int, last: Int) -> Unit>) {
    if (heading != null) {
        Text(heading, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 10.dp))
    } else Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEachIndexed { i, item -> item(i, items.lastIndex) }
    }
}

@Composable
fun PreferenceItem(
    title: String, summary: String = "", index: Int = 0, last: Int = 0,
    icon: ImageVector? = null, end: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null,
) {
    ListItem(
        modifier = Modifier.fillMaxWidth().clip(GroupItemShape(index, last))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        leadingContent = icon?.let { { Icon(it, null, tint = MaterialTheme.colorScheme.primary) } },
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        supportingContent = if (summary.isNotEmpty()) { { Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant) } } else null,
        trailingContent = end,
    )
}

@Composable
fun SwitchPref(title: String, summary: String, value: Boolean, index: Int, last: Int, onChange: (Boolean) -> Unit) {
    PreferenceItem(title, summary, index, last, end = { Switch(value, onChange) }, onClick = { onChange(!value) })
}

@Composable
fun SliderPref(title: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, index: Int, last: Int,
               format: (Float) -> String = { it.roundToInt().toString() }, onChange: (Float) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value) }
    Column(
        Modifier.fillMaxWidth().clip(GroupItemShape(index, last))
            .then(Modifier.padding(0.dp))
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
            headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
            trailingContent = { Text(format(v), style = MaterialTheme.typography.labelLarge) },
            supportingContent = {
                Slider(v, { v = it }, valueRange = range, steps = steps, onValueChangeFinished = { onChange(v) })
            },
        )
    }
}

@Composable
private fun <T> pref(): (Preferences.Key<T>, T) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    return { k, v -> scope.launch { ctx.graph.settings.set(k, v) } }
}

// ----------------------------------------------------------------------- pages

@Composable
private fun MainPage(onBack: () -> Unit, go: (String) -> Unit) {
    val ctx = LocalContext.current
    SettingsScaffold("Tessera", onBack) {
        PreferenceGroup("Look & layout", listOf(
            { i, l -> PreferenceItem("Home screen", "Grid, labels, pages", i, l, Icons.Rounded.Home) { go(Routes.HOME) } },
            { i, l -> PreferenceItem("Dock", "Columns, visibility", i, l, Icons.Rounded.Dock) { go(Routes.DOCK) } },
            { i, l -> PreferenceItem("App drawer", "Grid, tabs, labels", i, l, Icons.Rounded.Apps) { go(Routes.DRAWER) } },
            { i, l -> PreferenceItem("Folders", "Labels and look", i, l, Icons.Rounded.Folder) { go(Routes.FOLDERS) } },
            { i, l -> PreferenceItem("Icons & theme", "Themed icons, Material You", i, l, Icons.Rounded.Palette) { go(Routes.ICONS) } },
        ))
        if (LauncherHooks.settingsPages.isNotEmpty()) {
            PreferenceGroup("Features", LauncherHooks.settingsPages.map { p ->
                { i: Int, l: Int -> PreferenceItem(p.title, p.summary, i, l, p.icon) { go(p.route) } }
            })
        }
        PreferenceGroup("Other", listOf(
            { i, l -> PreferenceItem("Default home app", "Make Tessera your launcher", i, l, Icons.Rounded.Home) {
                ctx.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } },
            { i, l -> PreferenceItem("About", "Version", i, l, Icons.Rounded.Info) { go(Routes.ABOUT) } },
        ))
    }
}

@Composable
private fun HomePage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>(); val setI = pref<Int>()
    SettingsScaffold("Home screen", onBack) {
        PreferenceGroup("Labels", listOf(
            { i, l -> SwitchPref("Hide app labels", "On home screens", s.hideAppLabels, i, l) { setB(Keys.hideAppLabels, it) } },
            { i, l -> SwitchPref("Hide folder labels", "On home screens and dock", s.hideFolderLabels, i, l) { setB(Keys.hideFolderLabels, it) } },
        ))
        PreferenceGroup("Default grid for new pages", listOf(
            { i, l -> SliderPref("Columns", s.defaultHomeCols.toFloat(), 2f..10f, 7, i, l) { setI(Keys.defaultHomeCols, it.roundToInt()) } },
            { i, l -> SliderPref("Rows", s.defaultHomeRows.toFloat(), 2f..12f, 9, i, l) { setI(Keys.defaultHomeRows, it.roundToInt()) } },
        ))
        Text("Each page has its own grid: long-press empty space → grid button on the page.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun DockPage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>(); val setI = pref<Int>()
    SettingsScaffold("Dock", onBack) {
        PreferenceGroup(null, listOf(
            { i, l -> SwitchPref("Show dock", "Pinned row at the bottom of every page", s.dockEnabled, i, l) { setB(Keys.dockEnabled, it) } },
            { i, l -> SliderPref("Columns", s.dockColumns.toFloat(), 3f..8f, 4, i, l) { setI(Keys.dockColumns, it.roundToInt()) } },
        ))
    }
}

@Composable
private fun DrawerPage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>(); val setI = pref<Int>()
    SettingsScaffold("App drawer", onBack) {
        PreferenceGroup("Scrolling", listOf(
            { i, l -> SwitchPref("Continuous scrolling", if (s.drawerContinuous) "Smooth list with fling" else "Paged: one screen at a time",
                s.drawerContinuous, i, l) { setB(Keys.drawerContinuous, it) } },
        ))
        PreferenceGroup("Grid", listOf(
            { i, l -> SliderPref("Columns", s.drawerCols.toFloat(), 3f..8f, 4, i, l) { setI(Keys.drawerCols, it.roundToInt()) } },
            { i, l -> SliderPref("Rows", s.drawerRows.toFloat(), 3f..10f, 6, i, l) { setI(Keys.drawerRows, it.roundToInt()) } },
        ))
        PreferenceGroup("Labels", listOf(
            { i, l -> SwitchPref("Hide app labels", "In the app drawer", s.hideDrawerLabels, i, l) { setB(Keys.hideDrawerLabels, it) } },
        ))
        HiddenAppsGroup()
    }
}

/** Apps hidden via the drawer menu; tap to unhide. */
@Composable
private fun HiddenAppsGroup() {
    val g = LocalContext.current.graph
    val overrides by g.db.overrides().observeAll().collectAsState(emptyList())
    val apps by g.apps.apps.collectAsState()
    val hidden = overrides.filter { it.hidden }
    if (hidden.isEmpty()) return
    LauncherHooks.hiddenAppsGuard { HiddenAppsList(hidden, apps) }
}

@Composable
private fun HiddenAppsList(
    hidden: List<app.tessera.launcher.data.db.AppOverrideEntity>,
    apps: List<app.tessera.launcher.data.apps.AppInfo>,
) {
    val g = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    PreferenceGroup("Hidden apps", hidden.map { o ->
        { i: Int, l: Int ->
            val label = o.customLabel ?: apps.firstOrNull { it.key.componentKey == o.componentKey && it.key.userSerial == o.userSerial }?.label
                ?: o.componentKey.substringBefore('/')
            PreferenceItem(label, "Tap to show in the drawer again", i, l, Icons.Rounded.Apps) {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) { g.db.overrides().upsert(o.copy(hidden = false)) }
            }
        }
    })
}

@Composable
private fun FoldersPage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>()
    SettingsScaffold("Folders", onBack) {
        PreferenceGroup(null, listOf(
            { i, l -> SwitchPref("Hide folder labels", "Folder names under folder icons", s.hideFolderLabels, i, l) { setB(Keys.hideFolderLabels, it) } },
        ))
    }
}

@Composable
private fun IconsPage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>(); val setS = pref<String>(); val setF = pref<Float>()
    val ctx = LocalContext.current
    SettingsScaffold("Icons & theme", onBack) {
        PreferenceGroup("Icons", listOf(
            { i, l -> SwitchPref("Themed icons", "Monochrome icons tinted with Material You", s.iconTheme == IconTheme.THEMED, i, l) {
                ctx.graph.icons.invalidate()
                setS(Keys.iconTheme, if (it) IconTheme.THEMED.name else IconTheme.ORIGINAL.name)
            } },
            { i, l -> SliderPref("Icon size", s.iconSizeScale, 0.7f..1.3f, 11, i, l, format = { "${(it * 100).roundToInt()}%" }) {
                setF(Keys.iconSizeScale, it)
            } },
        ))
        CustomIconsSection()
        IconThemingSection(s)
        PreferenceGroup("Colors", listOf(
            { i, l -> SwitchPref("Material You", "Use wallpaper-based dynamic colors", s.dynamicColor, i, l) { setB(Keys.dynamicColor, it) } },
        ))
    }
}

@Composable
private fun AboutPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
    SettingsScaffold("About", onBack) {
        PreferenceGroup(null, listOf(
            { i, l -> PreferenceItem(if (BuildConfig.DEV_BUILD) "Tessera · Dev build" else "Tessera", "Version $version", i, l, Icons.Rounded.Info) },
        ))
    }
}
