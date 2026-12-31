package app.tessera.launcher.settings

import androidx.compose.ui.platform.LocalResources
import androidx.compose.material.icons.rounded.Language
import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import android.content.Intent
import app.tessera.launcher.BuildConfig
import android.os.Build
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
import androidx.compose.material.icons.rounded.School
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
        /** With [EXTRA_ROUTE]: show only that page; leaving it closes Settings (the introduction's import). */
        const val EXTRA_SINGLE = "single"
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val s by graph.settings.settings.collectAsState(LauncherSettings())
            val smoke = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
                intent.getBooleanExtra("smoke", false)
            // features hook: EXTRA_ROUTE opens that page on top of the main page (e.g. Feedback reports); fresh start only
            val single = intent.getBooleanExtra(EXTRA_SINGLE, false)
            val route = if (savedInstanceState == null || single) intent.getStringExtra(EXTRA_ROUTE) else null
            TesseraTheme(dynamicColor = s.dynamicColor) { SettingsNav(s, smoke, route, single) { finish() } }
        }
    }
}

private object Routes {
    const val MAIN = "main"; const val HOME = "home"; const val DOCK = "dock"; const val DRAWER = "drawer"
    const val FOLDERS = "folders"; const val ICONS = "icons"; const val ABOUT = "about"
}

@Composable
private fun SettingsNav(s: LauncherSettings, smoke: Boolean, startRoute: String? = null, single: Boolean = false, onExit: () -> Unit) {
    val nav = rememberNavController()
    // single: the page is the start destination, so back from it (button or gesture) closes Settings
    val singleRoute = startRoute?.takeIf { single }
    if (startRoute != null && singleRoute == null) androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { nav.navigate(startRoute) } }
    val back: () -> Unit = { if (nav.previousBackStackEntry == null) onExit() else nav.popBackStack() }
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
        nav, singleRoute ?: Routes.MAIN,
        enterTransition = { slideInHorizontally { it / 4 } + fadeIn() },
        exitTransition = { fadeOut() },
        popEnterTransition = { fadeIn() },
        popExitTransition = { slideOutHorizontally { it / 4 } + fadeOut() },
    ) {
        composable(Routes.MAIN) { MainPage(onBack = onExit) { nav.navigate(it) } }
        composable(Routes.HOME) { HomePage(s) { back() } }
        composable(Routes.DOCK) { DockPage(s) { back() } }
        composable(Routes.DRAWER) { DrawerPage(s) { back() } }
        composable(Routes.FOLDERS) { FoldersPage(s) { back() } }
        composable(Routes.ICONS) { IconsPage(s) { back() } }
        composable(Routes.ABOUT) { AboutPage(onBack = back, onExit = onExit) }
        LauncherHooks.settingsPages.forEach { page ->
            composable(page.route) { SettingsScaffold(stringResource(page.title), { back() }) { page.content() } /* contract: see SettingsPageEntry */ }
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
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back))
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
    SettingsScaffold(stringResource(R.string.app_name), onBack) {
        PreferenceGroup(stringResource(R.string.settings_group_look), listOf(
            { i, l -> PreferenceItem(stringResource(R.string.settings_home_title), stringResource(R.string.settings_home_summary), i, l, Icons.Rounded.Home) { go(Routes.HOME) } },
            { i, l -> PreferenceItem(stringResource(R.string.settings_dock_title), stringResource(R.string.settings_dock_summary), i, l, Icons.Rounded.Dock) { go(Routes.DOCK) } },
            { i, l -> PreferenceItem(stringResource(R.string.settings_drawer_title), stringResource(R.string.settings_drawer_summary), i, l, Icons.Rounded.Apps) { go(Routes.DRAWER) } },
            { i, l -> PreferenceItem(stringResource(R.string.settings_folders_title), stringResource(R.string.settings_folders_summary), i, l, Icons.Rounded.Folder) { go(Routes.FOLDERS) } },
            { i, l -> PreferenceItem(stringResource(R.string.settings_icons_title), stringResource(R.string.settings_icons_summary), i, l, Icons.Rounded.Palette) { go(Routes.ICONS) } },
        ))
        if (LauncherHooks.settingsPages.isNotEmpty()) {
            PreferenceGroup(stringResource(R.string.settings_group_features), LauncherHooks.settingsPages.map { p ->
                { i: Int, l: Int -> PreferenceItem(stringResource(p.title), stringResource(p.summary), i, l, p.icon) { go(p.route) } }
            })
        }
        PreferenceGroup(stringResource(R.string.settings_group_other), listOf(
            { i, l -> PreferenceItem(stringResource(R.string.settings_default_home_title), stringResource(R.string.settings_default_home_summary), i, l, Icons.Rounded.Home) {
                ctx.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } },
            { i, l -> PreferenceItem(stringResource(R.string.settings_about_title), stringResource(R.string.settings_about_summary), i, l, Icons.Rounded.Info) { go(Routes.ABOUT) } },
        ))
    }
}

@Composable
private fun HomePage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>(); val setI = pref<Int>()
    SettingsScaffold(stringResource(R.string.settings_home_title), onBack) {
        PreferenceGroup(stringResource(R.string.settings_group_labels), listOf(
            { i, l -> SwitchPref(stringResource(R.string.settings_hide_app_labels), stringResource(R.string.settings_hide_app_labels_home_summary), s.hideAppLabels, i, l) { setB(Keys.hideAppLabels, it) } },
            { i, l -> SwitchPref(stringResource(R.string.settings_hide_folder_labels), stringResource(R.string.settings_hide_folder_labels_home_summary), s.hideFolderLabels, i, l) { setB(Keys.hideFolderLabels, it) } },
        ))
        PreferenceGroup(stringResource(R.string.settings_group_default_grid), listOf(
            { i, l -> SliderPref(stringResource(R.string.settings_columns), s.defaultHomeCols.toFloat(), 2f..10f, 7, i, l) { setI(Keys.defaultHomeCols, it.roundToInt()) } },
            { i, l -> SliderPref(stringResource(R.string.settings_rows), s.defaultHomeRows.toFloat(), 2f..12f, 9, i, l) { setI(Keys.defaultHomeRows, it.roundToInt()) } },
        ))
        PreferenceGroup(stringResource(R.string.settings_group_wallpaper), listOf(
            { i, l -> SwitchPref(stringResource(R.string.settings_wallpaper_scroll), stringResource(R.string.settings_wallpaper_scroll_summary), s.wallpaperScroll, i, l) { setB(Keys.wallpaperScroll, it) } },
        ))
        Text(stringResource(R.string.settings_home_grid_hint),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun DockPage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>(); val setI = pref<Int>()
    SettingsScaffold(stringResource(R.string.settings_dock_title), onBack) {
        PreferenceGroup(null, listOf(
            { i, l -> SwitchPref(stringResource(R.string.settings_show_dock), stringResource(R.string.settings_show_dock_summary), s.dockEnabled, i, l) { setB(Keys.dockEnabled, it) } },
            { i, l -> SliderPref(stringResource(R.string.settings_columns), s.dockColumns.toFloat(), 3f..8f, 4, i, l) { setI(Keys.dockColumns, it.roundToInt()) } },
        ))
    }
}

@Composable
private fun DrawerPage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>(); val setI = pref<Int>()
    SettingsScaffold(stringResource(R.string.settings_drawer_title), onBack) {
        PreferenceGroup(stringResource(R.string.settings_group_scrolling), listOf(
            { i, l -> SwitchPref(stringResource(R.string.settings_continuous_scrolling), if (s.drawerContinuous) stringResource(R.string.settings_continuous_scrolling_on) else stringResource(R.string.settings_continuous_scrolling_off),
                s.drawerContinuous, i, l) { setB(Keys.drawerContinuous, it) } },
        ))
        PreferenceGroup(stringResource(R.string.settings_group_grid), listOf(
            { i, l -> SliderPref(stringResource(R.string.settings_columns), s.drawerCols.toFloat(), 3f..8f, 4, i, l) { setI(Keys.drawerCols, it.roundToInt()) } },
            { i, l -> SliderPref(stringResource(R.string.settings_rows), s.drawerRows.toFloat(), 3f..10f, 6, i, l) { setI(Keys.drawerRows, it.roundToInt()) } },
        ))
        PreferenceGroup(stringResource(R.string.settings_group_labels), listOf(
            { i, l -> SwitchPref(stringResource(R.string.settings_hide_app_labels), stringResource(R.string.settings_hide_app_labels_drawer_summary), s.hideDrawerLabels, i, l) { setB(Keys.hideDrawerLabels, it) } },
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
    PreferenceGroup(stringResource(R.string.settings_group_hidden_apps), hidden.map { o ->
        { i: Int, l: Int ->
            val label = o.customLabel ?: apps.firstOrNull { it.key.componentKey == o.componentKey && it.key.userSerial == o.userSerial }?.label
                ?: o.componentKey.substringBefore('/')
            PreferenceItem(label, stringResource(R.string.settings_hidden_app_summary), i, l, Icons.Rounded.Apps) {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) { g.db.overrides().upsert(o.copy(hidden = false)) }
            }
        }
    })
}

@Composable
private fun FoldersPage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>()
    SettingsScaffold(stringResource(R.string.settings_folders_title), onBack) {
        PreferenceGroup(null, listOf(
            { i, l -> SwitchPref(stringResource(R.string.settings_hide_folder_labels), stringResource(R.string.settings_hide_folder_labels_summary), s.hideFolderLabels, i, l) { setB(Keys.hideFolderLabels, it) } },
        ))
    }
}

@Composable
private fun IconsPage(s: LauncherSettings, onBack: () -> Unit) {
    val setB = pref<Boolean>(); val setS = pref<String>(); val setF = pref<Float>()
    val ctx = LocalContext.current
    val res = LocalResources.current
    SettingsScaffold(stringResource(R.string.settings_icons_title), onBack) {
        // Material You colours come from Android 12 on; below, Tessera always uses its own palette
        if (Build.VERSION.SDK_INT >= 31) PreferenceGroup(stringResource(R.string.settings_group_colors), listOf(
            { i, l -> SwitchPref(stringResource(R.string.settings_material_you), stringResource(R.string.settings_material_you_summary), s.dynamicColor, i, l) { setB(Keys.dynamicColor, it) } },
            { i, l -> PreferenceItem(stringResource(R.string.settings_wallpaper_style), stringResource(R.string.settings_wallpaper_style_summary), i, l, Icons.Rounded.Palette) {
                openWallpaperAndStyle(ctx)
            } },
        ))
        PreferenceGroup(stringResource(R.string.settings_group_icons), listOf(
            { i, l -> SwitchPref(stringResource(R.string.settings_themed_icons), stringResource(R.string.settings_themed_icons_summary), s.iconTheme == IconTheme.THEMED, i, l) {
                ctx.graph.icons.invalidate()
                setS(Keys.iconTheme, if (it) IconTheme.THEMED.name else IconTheme.ORIGINAL.name)
            } },
            { i, l -> SliderPref(stringResource(R.string.settings_icon_size), s.iconSizeScale, 0.7f..1.3f, 11, i, l, format = { pct -> res.getString(R.string.percent, (pct * 100).roundToInt()) }) {
                setF(Keys.iconSizeScale, it)
            } },
        ))
        CustomIconsSection()
        IconThemingSection(s)
    }
}

/**
 * Android's own "Wallpaper & style" screen, where the Material You colours are picked. Asks for
 * ACTION_SET_WALLPAPER from the phone's wallpaper picker (Pixel, AOSP) when there is one, so other
 * apps that handle the action (a gallery) don't come up first.
 */
private fun openWallpaperAndStyle(ctx: android.content.Context) {
    val intent = Intent(Intent.ACTION_SET_WALLPAPER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val pickers = listOf("com.google.android.apps.wallpaper", "com.android.wallpaper", "com.android.wallpaper.picker")
    @Suppress("DEPRECATION") // the flags overload is API 33+
    val handlers = ctx.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }
    val picker = pickers.firstOrNull { it in handlers }
    runCatching { ctx.startActivity(if (picker != null) Intent(intent).setPackage(picker) else intent) }
}

@Composable
private fun AboutPage(onBack: () -> Unit, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
    SettingsScaffold(stringResource(R.string.settings_about_title), onBack) {
        PreferenceGroup(null, listOfNotNull<@Composable (Int, Int) -> Unit>(
            { i, l -> PreferenceItem(if (BuildConfig.DEV_BUILD) stringResource(R.string.about_app_dev_build) else stringResource(R.string.app_name), stringResource(R.string.about_version, version.orEmpty()), i, l, Icons.Rounded.Info) },
            // per-app languages exist from Android 13 on; below, Tessera follows the phone's language
            if (Build.VERSION.SDK_INT >= 33) { i, l -> PreferenceItem(stringResource(R.string.about_language_title), stringResource(R.string.about_language_summary), i, l, Icons.Rounded.Language) {
                // some Android 13+ builds don't offer the per-app language screen: fall back to App info
                val uri = android.net.Uri.fromParts("package", ctx.packageName, null)
                runCatching { ctx.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, uri)) }
                    .recoverCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)) }
            } } else null,
            { i, l -> PreferenceItem(stringResource(R.string.about_show_intro_title), stringResource(R.string.about_show_intro_summary), i, l, Icons.Rounded.School) {
                // the launcher shows the introduction again once the stored version is 0
                scope.launch {
                    ctx.graph.settings.set(Keys.onboardingVersion, 0)
                    ctx.startActivity(Intent(ctx, app.tessera.launcher.MainActivity::class.java))
                    onExit()
                }
            } },
        ))
    }
}
