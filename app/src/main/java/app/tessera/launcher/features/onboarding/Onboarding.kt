package app.tessera.launcher.features.onboarding

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.tessera.launcher.R
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.data.settings.IconTheme
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.features.feedback.Feedback
import app.tessera.launcher.features.importer.ImportRoutes
import app.tessera.launcher.graph
import app.tessera.launcher.settings.SettingsActivity
import app.tessera.launcher.ui.icons.AppIconImage
import app.tessera.launcher.ui.icons.IconMode
import app.tessera.launcher.ui.icons.LocalAppsState
import app.tessera.launcher.ui.icons.ProvideIconTheme
import app.tessera.launcher.ui.theme.TesseraTheme
import app.tessera.logic.tabs.TabOrder
import androidx.compose.foundation.isSystemInDarkTheme
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The introduction shown once over the launcher on the first start (also after an update from a
 * version without it). The version seen is stored in [SettingsRepository.Keys.onboardingVersion]:
 * absent or 0 shows every page; a later [VERSION] shows only the pages added since ([Page.since]).
 * Settings › About › Show introduction sets it back to 0.
 */
object Onboarding {
    /** Raise when adding pages, and give the new pages this number as [Page.since]. */
    const val VERSION = 1
}

private enum class Page(val since: Int) { WELCOME(1), LOOK(1), IMPORT(1), SHAKE(1), TIPS(1) }

private fun pagesAfter(seen: Int): List<Page> =
    if (seen <= 0) Page.entries.toList() else Page.entries.filter { it.since > seen }

/** Drawn above the launcher (LauncherHooks.onboarding); nothing while the current version was seen. */
@Composable
fun OnboardingOverlay(settings: LauncherSettings) {
    val ctx = LocalContext.current
    val g = ctx.graph
    // null until DataStore answered, so a returning user never sees a flash of it
    val seen by remember { g.settings.raw.map { it[SettingsRepository.Keys.onboardingVersion] ?: 0 } }.collectAsState(null)
    val show = seen.let { it != null && it < Onboarding.VERSION }
    // the page list is fixed when it opens; it stays during the fade-out after Done
    var pages by remember { mutableStateOf(emptyList<Page>()) }
    if (show && pages.isEmpty()) pages = pagesAfter(seen ?: 0)
    AnimatedVisibility(show && pages.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
        OnboardingPager(pages, settings) { how ->
            Feedback.action("onboarding $how")
            g.appScope.launch { g.settings.set(SettingsRepository.Keys.onboardingVersion, Onboarding.VERSION) }
        }
    }
    // Pages are refreshed when it opens again (Show introduction), never cleared while it fades out:
    // clearing them on Done emptied the list under the still-visible pager and crashed (index 0).
    LaunchedEffect(show) { if (show) pages = pagesAfter(seen ?: 0) }
}

@Composable
private fun OnboardingPager(pages: List<Page>, settings: LauncherSettings, finish: (how: String) -> Unit) {
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex
    LaunchedEffect(pager.currentPage) { pages.getOrNull(pager.currentPage)?.let { Feedback.action("onboarding page ${it.name.lowercase()}") } }
    // Back goes back a page; on the first one it does nothing, so the introduction isn't left by accident
    BackHandler(true) { if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
    SystemBarIcons()
    val next: () -> Unit = {
        if (last) finish("done") else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
    }
    // Surface keeps touches from reaching the home screen below
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { finish("skipped at ${pages.getOrNull(pager.currentPage)?.name?.lowercase()}") }) {
                    Text(stringResource(R.string.onboarding_skip_all))
                }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.Top) { i ->
                PageFrame {
                    when (pages.getOrNull(i)) {
                        null -> Unit
                        Page.WELCOME -> WelcomePage()
                        Page.LOOK -> LookPage(settings)
                        Page.IMPORT -> ImportPage(next)
                        Page.SHAKE -> ShakePage()
                        Page.TIPS -> TipsPage(settings)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    val first = pager.currentPage == 0
                    TextButton(
                        onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                        enabled = !first, modifier = Modifier.alpha(if (first) 0f else 1f),
                    ) { Text(stringResource(R.string.action_back)) }
                }
                PageDots(pages.size, pager.currentPage)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    Button(onClick = next) {
                        Text(stringResource(if (last) R.string.onboarding_done else R.string.onboarding_next))
                    }
                }
            }
        }
    }
}

/** Status and navigation bar icons readable on the introduction's surface; put back afterwards. */
@Composable
private fun SystemBarIcons() {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    val dark = isSystemInDarkTheme()
    DisposableEffect(window, dark) {
        val c = WindowCompat.getInsetsController(window, view)
        val status = c.isAppearanceLightStatusBars
        val nav = c.isAppearanceLightNavigationBars
        c.isAppearanceLightStatusBars = !dark
        c.isAppearanceLightNavigationBars = !dark
        onDispose { c.isAppearanceLightStatusBars = status; c.isAppearanceLightNavigationBars = nav }
    }
}

@Composable
private fun PageDots(count: Int, current: Int) {
    val desc = stringResource(R.string.onboarding_page_of, current + 1, count)
    Row(Modifier.semantics { contentDescription = desc }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { i ->
            val w by animateDpAsState(if (i == current) 20.dp else 8.dp, label = "dot")
            Box(
                Modifier.height(8.dp).width(w).clip(CircleShape).background(
                    if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                ),
            )
        }
    }
}

@Composable
private fun PageFrame(content: @Composable ColumnScope.() -> Unit) {
    // centred on the screen while it fits; scrolls from the top when it doesn't (large fonts, small screens)
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val height = maxHeight
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = height)
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                content = content,
            )
        }
    }
}

@Composable
private fun PageHeader(icon: ImageVector?, title: String, body: String) {
    if (icon != null) {
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
    }
    Spacer(Modifier.height(20.dp))
    Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(24.dp))
}

// ------------------------------------------------------------------------------------------ pages

@Composable
private fun WelcomePage() {
    val ctx = LocalContext.current
    // Tessera's own icon, from its two adaptive-icon layers
    Box(Modifier.size(112.dp).clip(RoundedCornerShape(32.dp))) {
        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
    }
    Spacer(Modifier.height(8.dp))
    PageHeader(null, stringResource(R.string.onboarding_welcome_title), stringResource(R.string.onboarding_welcome_body))
    val isDefault = rememberIsDefaultHome()
    if (isDefault) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.onboarding_is_default), style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        FilledTonalButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) } }) {
            Icon(Icons.Rounded.Home, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.onboarding_set_default))
        }
    }
}

/** Whether Tessera is the default home app; asked again whenever the launcher resumes. */
@Composable
private fun rememberIsDefaultHome(): Boolean {
    val ctx = LocalContext.current
    var held by remember { mutableStateOf(isDefaultHome(ctx)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) held = isDefaultHome(ctx) }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o) }
    }
    return held
}

private fun isDefaultHome(ctx: Context): Boolean =
    runCatching { ctx.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME) }.getOrDefault(false)

@Composable
private fun LookPage(settings: LauncherSettings) {
    val ctx = LocalContext.current
    val g = ctx.graph
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val apps = LocalAppsState.current
    val sample = remember(apps.apps) { sampleApps(apps.visibleApps(), ctx.packageName) }
    val themed = settings.iconTheme == IconTheme.THEMED
    val mode = if (themed) IconMode.THEMED else IconMode.ORIGINAL
    PageHeader(Icons.Rounded.Palette, stringResource(R.string.onboarding_look_title), stringResource(R.string.onboarding_look_body))
    // Material You exists from Android 12 on; below, Tessera always uses its own colours
    if (Build.VERSION.SDK_INT >= 31) {
        SectionLabel(stringResource(R.string.onboarding_colors_heading))
        ChoiceRow(
            selectedFirst = settings.dynamicColor,
            first = Choice(stringResource(R.string.onboarding_colors_wallpaper), stringResource(R.string.onboarding_colors_wallpaper_hint)) {
                TesseraTheme(dynamicColor = true) { ProvideIconTheme(mode, dark, apps) { ColorPreview(sample) } }
            },
            second = Choice(stringResource(R.string.onboarding_colors_tessera), stringResource(R.string.onboarding_colors_tessera_hint)) {
                TesseraTheme(dynamicColor = false) { ProvideIconTheme(mode, dark, apps) { ColorPreview(sample) } }
            },
        ) { wallpaper -> scope.launch { g.settings.set(SettingsRepository.Keys.dynamicColor, wallpaper) } }
        Spacer(Modifier.height(20.dp))
    }
    SectionLabel(stringResource(R.string.onboarding_icons_heading))
    ChoiceRow(
        selectedFirst = themed,
        first = Choice(stringResource(R.string.settings_themed_icons), stringResource(R.string.onboarding_icons_themed_hint)) {
            ProvideIconTheme(IconMode.THEMED, dark, apps) { IconPreview(sample) }
        },
        second = Choice(stringResource(R.string.onboarding_icons_original), stringResource(R.string.onboarding_icons_original_hint)) {
            ProvideIconTheme(IconMode.ORIGINAL, dark, apps) { IconPreview(sample) }
        },
    ) { useThemed ->
        g.icons.invalidate()
        scope.launch { g.settings.set(SettingsRepository.Keys.iconTheme, if (useThemed) IconTheme.THEMED.name else IconTheme.ORIGINAL.name) }
    }
    Spacer(Modifier.height(16.dp))
    Text(stringResource(R.string.onboarding_look_later), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

/** Four familiar apps for the previews (phone, messages, browser, camera…), else the first ones. */
private fun sampleApps(apps: List<AppInfo>, own: String): List<AppInfo> {
    val preferred = listOf(
        "com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer",
        "com.google.android.apps.messaging", "com.android.messaging", "com.samsung.android.messaging",
        "com.android.chrome", "org.mozilla.firefox", "app.vanadium.browser", "com.sec.android.app.sbrowser",
        "com.google.android.GoogleCamera", "com.android.camera2", "app.grapheneos.camera", "com.sec.android.app.camera",
        "com.google.android.apps.photos", "com.google.android.calendar", "com.android.settings",
    )
    val candidates = apps.filter { it.key.packageName != own && !it.isWorkProfile }
    val byPkg = candidates.associateBy { it.key.packageName }
    val picked = preferred.mapNotNull { byPkg[it] }.distinctBy { it.key }.take(4)
    return (picked + candidates.sortedBy { it.label.lowercase() }.filter { it !in picked }).take(4)
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp))
}

private class Choice(val title: String, val hint: String, val preview: @Composable () -> Unit)

/** Two side-by-side cards with a live preview each; picks [first] (true) or [second]. */
@Composable
private fun ChoiceRow(selectedFirst: Boolean, first: Choice, second: Choice, onPick: (first: Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ChoiceCard(first, selectedFirst, Modifier.weight(1f)) { if (!selectedFirst) onPick(true) }
        ChoiceCard(second, !selectedFirst, Modifier.weight(1f)) { if (selectedFirst) onPick(false) }
    }
}

@Composable
private fun ChoiceCard(choice: Choice, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.clip(RoundedCornerShape(20.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = if (selected) cs.secondaryContainer else cs.surfaceContainerLow,
        border = if (selected) BorderStroke(2.dp, cs.primary) else BorderStroke(1.dp, cs.outlineVariant),
    ) {
        Column(Modifier.padding(10.dp)) {
            choice.preview()
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
                RadioButton(selected, onClick = null, modifier = Modifier.padding(top = 2.dp, end = 6.dp).size(20.dp))
                Column {
                    Text(choice.title, style = MaterialTheme.typography.titleSmall)
                    Text(choice.hint, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}

/** A tiny app drawer in the surrounding colour scheme: two tab chips, icons and the search bar. */
@Composable
private fun ColorPreview(apps: List<AppInfo>) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainer).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(28.dp, 10.dp).clip(CircleShape).background(cs.primary))
            Box(Modifier.size(20.dp, 10.dp).clip(CircleShape).background(cs.surfaceContainerHighest))
            Box(Modifier.size(20.dp, 10.dp).clip(CircleShape).background(cs.surfaceContainerHighest))
        }
        PreviewIcons(apps, count = 3)
        Row(
            Modifier.fillMaxWidth().height(16.dp).clip(CircleShape).background(cs.surfaceContainerHighest).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(cs.tertiary))
            Spacer(Modifier.width(4.dp))
            Box(Modifier.size(24.dp, 4.dp).clip(CircleShape).background(cs.onSurfaceVariant.copy(alpha = 0.5f)))
        }
    }
}

/** App icons in the surrounding icon mode, on the colour scheme's surface. */
@Composable
private fun IconPreview(apps: List<AppInfo>) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(8.dp),
    ) { PreviewIcons(apps, count = 4) }
}

@Composable
private fun PreviewIcons(apps: List<AppInfo>, count: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        repeat(count) { i ->
            val app = apps.getOrNull(i)
            // before the app list has loaded: the empty plate AppIconImage draws for a missing app
            AppIconImage(app, customUri = null, size = if (count > 3) 30.dp else 34.dp)
        }
    }
}

@Composable
private fun ImportPage(startFresh: () -> Unit) {
    val ctx = LocalContext.current
    PageHeader(Icons.Rounded.Download, stringResource(R.string.onboarding_import_title), stringResource(R.string.onboarding_import_body))
    fun open(route: String) {
        Feedback.action("onboarding opens $route")
        ctx.startActivity(
            Intent(ctx, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_ROUTE, route)
                .putExtra(SettingsActivity.EXTRA_SINGLE, true),
        )
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { open(ImportRoutes.NEO) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(R.string.import_neo_title))
        }
        OutlinedButton(onClick = { open(ImportRoutes.NOVA) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(R.string.import_nova_title))
        }
        FilledTonalButton(onClick = startFresh, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(R.string.onboarding_import_fresh))
            Spacer(Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
        }
    }
    Spacer(Modifier.height(16.dp))
    Text(stringResource(R.string.onboarding_import_later), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

@Composable
private fun ShakePage() {
    val ctx = LocalContext.current
    val g = ctx.graph
    val scope = rememberCoroutineScope()
    val on by remember { g.settings.raw.map { it[Feedback.SHAKE_KEY] != "false" } }.collectAsState(Feedback.shakeOn)
    PageHeader(Icons.Rounded.Vibration, stringResource(R.string.onboarding_shake_title), stringResource(R.string.onboarding_shake_body))
    ListItem(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .selectable(on, role = Role.Switch) { scope.launch { g.settings.set(Feedback.SHAKE_KEY, (!on).toString()) } },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        headlineContent = { Text(stringResource(R.string.feedback_shake_title), style = MaterialTheme.typography.titleMedium) },
        supportingContent = { Text(stringResource(R.string.feedback_shake_summary)) },
        trailingContent = { Switch(on, onCheckedChange = null) },
    )
    Spacer(Modifier.height(16.dp))
    Text(stringResource(R.string.onboarding_shake_privacy), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

@Composable
private fun TipsPage(settings: LauncherSettings) {
    PageHeader(Icons.Rounded.Lightbulb, stringResource(R.string.onboarding_tips_title), stringResource(R.string.onboarding_tips_body))
    val hiddenTabs = stringResource(
        if (settings.sensitiveRevealSide == TabOrder.Side.LEFT) R.string.onboarding_tip_hidden_tabs_left
        else R.string.onboarding_tip_hidden_tabs_right,
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Tip(Icons.Rounded.VisibilityOff, hiddenTabs, top = true)
        Tip(Icons.Rounded.TouchApp, stringResource(R.string.onboarding_tip_long_press))
        Tip(Icons.Rounded.Search, stringResource(R.string.onboarding_tip_search), bottom = true)
    }
}

@Composable
private fun Tip(icon: ImageVector, text: String, top: Boolean = false, bottom: Boolean = false) {
    val big = 20.dp; val small = 6.dp
    ListItem(
        modifier = Modifier.fillMaxWidth().clip(
            RoundedCornerShape(if (top) big else small, if (top) big else small, if (bottom) big else small, if (bottom) big else small),
        ),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(text, style = MaterialTheme.typography.bodyLarge) },
    )
}
