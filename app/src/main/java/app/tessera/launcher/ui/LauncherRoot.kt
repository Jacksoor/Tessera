package app.tessera.launcher.ui

import androidx.compose.ui.platform.LocalResources
import app.tessera.launcher.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import app.tessera.logic.home.BarIcons
import app.tessera.launcher.ui.edit.WIDGET_RESIZE_SCRIM
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.graph
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.data.db.ItemType
import app.tessera.launcher.data.settings.IconTheme
import app.tessera.launcher.hooks.AppMenuContext
import app.tessera.launcher.hooks.AppMenuHost
import app.tessera.launcher.hooks.DropOnItem
import app.tessera.launcher.hooks.FolderIconParams
import app.tessera.launcher.hooks.FolderPopupParams
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.hooks.MenuSource
import app.tessera.launcher.ui.drag.DragController
import app.tessera.launcher.ui.drag.DragPayload
import app.tessera.launcher.ui.drag.DropTarget
import app.tessera.launcher.ui.drag.DropZone
import app.tessera.launcher.ui.drag.LocalDragController
import app.tessera.launcher.ui.drawer.AppDrawer
import app.tessera.launcher.ui.edit.EditAppDialog
import app.tessera.launcher.ui.edit.GridEditorSheet
import app.tessera.launcher.ui.edit.WidgetResizeOverlay
import app.tessera.launcher.ui.home.BASE_ICON_DP
import app.tessera.launcher.ui.home.HomeActions
import app.tessera.launcher.ui.home.HomeContent
import app.tessera.launcher.ui.icons.AppIconImage
import app.tessera.launcher.ui.icons.IconMode
import app.tessera.launcher.ui.icons.ProvideIconTheme
import app.tessera.launcher.ui.menu.ItemMenuPopup
import app.tessera.launcher.ui.menu.MenuEntry
import app.tessera.launcher.ui.theme.TesseraTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet

/** Callbacks only the activity can serve. */
class ActivityActions(
    val bindWidget: (AppWidgetProviderInfo, container: Long) -> Unit,
    /** Bind a provider into an existing (imported, unbound) widget item, keeping its cells. */
    val bindWidgetInto: (HomeItemEntity, AppWidgetProviderInfo) -> Unit,
    val openSettings: () -> Unit,
    val openWallpaper: () -> Unit,
    val expandNotifications: () -> Unit,
    /** Re-open the provider's configuration screen for an existing widget (if it has one). */
    val reconfigureWidget: (appWidgetId: Int) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherRoot(vm: LauncherViewModel, activity: ActivityActions, homePresses: kotlinx.coroutines.flow.Flow<Unit>) {
    val settings by vm.settings.collectAsState()
    val home by vm.home.collectAsState()
    val apps by vm.apps.collectAsState()
    val drawer by vm.drawer.collectAsState()
    val ui = remember { LauncherUi() }
    val drag = remember { DragController() }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val res = LocalResources.current
    val dark = isSystemInDarkTheme()

    TesseraTheme(dynamicColor = settings.dynamicColor) {
        ProvideIconTheme(if (settings.iconTheme == IconTheme.THEMED) IconMode.THEMED else IconMode.ORIGINAL, dark, apps) {
            CompositionLocalProvider(LocalLauncherUi provides ui, LocalDragController provides drag) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val heightPx = constraints.maxHeight.toFloat()
                    ui.screenWidthPx = constraints.maxWidth.toFloat()
                    val pager = rememberPagerState { home.screens.size + if (ui.editMode) 1 else 0 }
                    WallpaperScrollEffect(pager, home.screens.size, settings.wallpaperScroll)
                    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle

                    fun setDrawer(open: Boolean, velocity: Float = 0f) {
                        ui.drawerTargetOpen = open
                        scope.launch {
                            ui.drawerProgress.animateTo(if (open) 1f else 0f, spring(dampingRatio = 0.86f, stiffness = 420f), -velocity / heightPx)
                        }
                    }
                    LaunchedEffect(Unit) {
                        snapshotFlow { ui.drawerTargetOpen }.collect { open ->
                            if ((ui.drawerProgress.targetValue == 1f) != open)
                                ui.drawerProgress.animateTo(if (open) 1f else 0f, spring(dampingRatio = 0.86f, stiffness = 420f))
                        }
                    }
                    LaunchedEffect(Unit) {
                        homePresses.collect {
                            // Home: close overlays, leave edit mode, then go to the home page (features hook);
                            // snap when coming back from another app, animate when already in front.
                            ui.menu = null; ui.openFolder = null; ui.resizingWidget = null
                            if (ui.drawerTargetOpen || ui.drawerProgress.value > 0f) setDrawer(false)
                            if (ui.editMode) ui.editMode = false
                            val target = LauncherHooks.homePageIndex(home.screens)
                            if (pager.currentPage != target) {
                                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) pager.animateScrollToPage(target)
                                else pager.scrollToPage(target)
                            }
                        }
                    }
                    // Cold start lands on the home page once screens and the setting are loaded.
                    var landedHome by remember { mutableStateOf(false) }
                    LaunchedEffect(home.screens.isNotEmpty(), LauncherHooks.homeScreenLoaded) {
                        if (!landedHome && home.screens.isNotEmpty() && LauncherHooks.homeScreenLoaded) {
                            landedHome = true
                            pager.scrollToPage(LauncherHooks.homePageIndex(home.screens))
                        }
                    }
                    // Home screen: back with nothing open does nothing (must not finish the launcher).
                    BackHandler(true) { }
                    BackHandler(ui.drawerTargetOpen || ui.editMode || ui.resizingWidget != null) {
                        when {
                            ui.resizingWidget != null -> ui.resizingWidget = null
                            ui.drawerTargetOpen -> setDrawer(false)
                            else -> ui.editMode = false
                        }
                    }

                    val view = androidx.compose.ui.platform.LocalView.current
                    var pullDown by remember { mutableStateOf(0f) }
                    // Themed icons: per-app manual params from the DB; auto-tuning in the background.
                    val iconLoader = ctx.graph.icons
                    LaunchedEffect(apps.overrides) {
                        iconLoader.setManualParams(apps.overrides.entries.associate { (k, o) -> k.toString() to o.themeParams })
                    }
                    val tuneColors = app.tessera.launcher.ui.icons.rememberIconColors(dark)
                    LaunchedEffect(apps.apps, tuneColors) {
                        delay(1500) // never compete with the first frames
                        iconLoader.ensureTuned(apps.apps, tuneColors) // re-runs per theme (polarity differs)
                    }
                    val launch: (AppKey, Rect) -> Unit = { key, r ->
                        val bounds = android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                        // Window opens out of the tapped icon.
                        val opts = if (r.isEmpty) null else runCatching {
                            val loc = IntArray(2).also { view.getLocationOnScreen(it) }
                            android.app.ActivityOptions.makeClipRevealAnimation(view, bounds.left - loc[0], bounds.top - loc[1], bounds.width(), bounds.height()).toBundle()
                        }.getOrNull()
                        vm.launch(key, bounds, opts)
                    }
                    val currentContainer = { home.screens.getOrNull(pager.currentPage)?.id ?: home.screens.firstOrNull()?.id ?: 0L }
                    val homeActions = HomeActions(
                        launch = launch,
                        openWidgets = { ui.widgetPickerOpen = true },
                        openWallpaper = activity.openWallpaper,
                        openSettings = activity.openSettings,
                        addScreen = { vm.addScreen { id -> ui.newPageId = id } },
                        deleteScreen = { vm.deleteScreen(it) },
                        bindWidgetInto = activity.bindWidgetInto,
                        moveScreen = { screen, to -> vm.moveScreen(screen, to) },
                        launchShortcut = { item, r ->
                            val pkg = item.shortcutPackage; val id = item.shortcutId
                            val bounds = android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                            val opts = runCatching {
                                val loc = IntArray(2).also { view.getLocationOnScreen(it) }
                                android.app.ActivityOptions.makeClipRevealAnimation(view, bounds.left - loc[0], bounds.top - loc[1], bounds.width(), bounds.height()).toBundle()
                            }.getOrNull()
                            if (pkg == null || id == null || !vm.appRepo.launchShortcut(pkg, id, item.userSerial, bounds, opts)) {
                                Toast.makeText(ctx, res.getString(R.string.toast_shortcut_unavailable), Toast.LENGTH_SHORT).show()
                            }
                        },
                    )

                    // Drop handling + edge paging
                    val latestScreens by rememberUpdatedState(home.screens)
                    // At most ONE page is created per drag (past the last page); removed again if left empty.
                    val dragAddedScreen = remember { arrayOfNulls<Long>(1) }
                    drag.onDrop = { payload, target, zone, _ ->
                        scope.launch {
                            handleDrop(vm, payload, target, zone, ctx)
                            val added = dragAddedScreen[0] ?: return@launch
                            dragAddedScreen[0] = null
                            delay(400) // let the move land in the DB
                            val stillEmpty = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                ctx.graph.db.homeItems().getContainer(added).isEmpty()
                            }
                            val screen = vm.home.value.screens.firstOrNull { it.id == added }
                            if (stillEmpty && screen != null) {
                                val idx = vm.home.value.screens.indexOf(screen)
                                if (pager.currentPage >= idx && idx > 0) pager.animateScrollToPage(idx - 1)
                                vm.deleteScreen(screen)
                            }
                        }
                    }
                    LaunchedEffect(drag) {
                        snapshotFlow {
                            if (!drag.isDragging) 0 else when {
                                drag.position.x < 28 * ctx.resources.displayMetrics.density -> -1
                                drag.position.x > constraints.maxWidth - 28 * ctx.resources.displayMetrics.density -> 1
                                else -> 0
                            }
                        }.distinctUntilChanged().collectLatest { dir ->
                            while (dir != 0) {
                                delay(550)
                                val count = latestScreens.size
                                val next = pager.currentPage + dir
                                if (next in 0 until count) pager.animateScrollToPage(next)
                                else if (next == count && dir > 0 && dragAddedScreen[0] == null) {
                                    // Dragging past the last page creates one new page (once per drag).
                                    val created = kotlinx.coroutines.CompletableDeferred<Long>()
                                    vm.addScreen { id -> created.complete(id) }
                                    dragAddedScreen[0] = created.await()
                                    snapshotFlow { latestScreens.size }.first { it > count }
                                    pager.animateScrollToPage(next)
                                } else break
                                delay(250)
                            }
                        }
                    }
                    // Only the current page accepts drops.
                    LaunchedEffect(pager, home.screens) {
                        snapshotFlow { pager.currentPage }.collect { p ->
                            val id = home.screens.getOrNull(p)?.id
                            drag.grids.keys.filter { it != HomeItemEntity.CONTAINER_DOCK && it != id }.forEach { drag.grids.remove(it) }
                            ui.currentPage = p
                            ctx.applicationContext.let { (it as app.tessera.launcher.TesseraApp).graph.currentScreenId = id }
                        }
                    }

                    val homeBlur by LauncherHooks.homeBlur.collectAsState()
                    // ---------------------------------------------------------- home
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = ui.drawerProgress.value
                                alpha = 1f - p
                                scaleX = 1f - 0.06f * p; scaleY = 1f - 0.06f * p
                                val b = homeBlur * 24.dp.toPx()
                                renderEffect = if (b > 0.5f && LauncherHooks.blurSupported) BlurEffect(b, b, TileMode.Decal) else null
                            }
                            .draggable(
                                state = rememberDraggableState { d ->
                                    if (d > 0 && ui.drawerProgress.value == 0f) pullDown += d
                                    if (d < 0 || ui.drawerProgress.value > 0f) {
                                        scope.launch { ui.drawerProgress.snapTo((ui.drawerProgress.value - d / heightPx).coerceIn(0f, 1f)) }
                                    }
                                },
                                orientation = Orientation.Vertical,
                                enabled = !ui.editMode && !drag.isDragging,
                                onDragStarted = { pullDown = 0f },
                                onDragStopped = { v ->
                                    val p = ui.drawerProgress.value
                                    if (p == 0f && (v > 600f || pullDown > 96 * ctx.resources.displayMetrics.density)) activity.expandNotifications()
                                    else setDrawer(v < -300f || (v <= 300f && p > 0.15f), v)
                                },
                            )
                    ) {
                        HomeContent(home, settings, pager, homeActions)
                    }

                    // ---------------------------------------------------------- drawer
                    // Composed once after startup settles (or on first open), then kept composed so
                    // inserting it never cancels an in-flight swipe.
                    var drawerReady by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { withFrameNanos { }; delay(600); drawerReady = true }
                    if (drawerReady || ui.drawerProgress.value > 0f) {
                        AppDrawer(
                            apps = apps, drawer = drawer, settings = settings,
                            progress = { ui.drawerProgress.value },
                            onDragClose = { f -> scope.launch { ui.drawerProgress.snapTo((ui.drawerProgress.value - f).coerceIn(0f, 1f)) } },
                            onSettle = { v -> setDrawer(ui.drawerProgress.value > 0.7f && v <= 600f, v) },
                            onLaunch = { k, r -> launch(k, r); scope.launch { delay(350); ui.drawerProgress.snapTo(0f); ui.drawerTargetOpen = false } },
                            heightPx = heightPx,
                            modifier = Modifier.graphicsLayer {
                                val p = ui.drawerProgress.value
                                // Fully off-screen when closed so it receives no touches.
                                translationY = if (p <= 0f) heightPx else (1f - p) * heightPx * 0.35f
                                alpha = p
                            },
                        )
                    }

                    // ---------------------------------------------------------- drop zones
                    AnimatedVisibility(
                        visible = drag.isDragging,
                        enter = slideInVertically { -it } + fadeIn(),
                        exit = slideOutVertically { -it } + fadeOut(),
                        modifier = Modifier.align(Alignment.TopCenter),
                    ) {
                        DropZones(drag)
                    }

                    // ---------------------------------------------------------- drag ghost
                    drag.payload?.let { p -> DragGhost(p, drag, settings.iconSizeScale) }

                    // ---------------------------------------------------------- widget resize
                    ui.resizingWidget?.let { id ->
                        val item = home.items.values.flatten().firstOrNull { it.id == id }
                        if (item == null) ui.resizingWidget = null
                        else WidgetResizeOverlay(item, drag.grids[item.container], vm) { ui.resizingWidget = null }
                    }

                    // ---------------------------------------------------------- menus
                    ui.menu?.let { req -> ItemMenuFor(req, vm, ui, apps, home, ctx, activity.reconfigureWidget) }

                    // ---------------------------------------------------------- folder popup
                    ui.openFolder?.let { open ->
                        val folder = open.item.folderId?.let { home.folders[it] }
                        if (folder == null) ui.openFolder = null
                        else LauncherHooks.folderPopup(
                            FolderPopupParams(
                                folder = folder,
                                slots = home.slots[folder.id].orEmpty(),
                                homeItem = open.item,
                                anchor = open.anchor,
                                appIcon = { k, s -> AppIconImage(k, s.dp) },
                                appLabel = { apps.label(it) },
                                launch = { k -> launch(k, open.anchor) },
                                openAppMenu = { k, r -> ui.menu = MenuRequest.App(k, r, MenuSource.FOLDER, folderId = folder.id) },
                                dismiss = { ui.openFolder = null },
                                gridColumns = if (open.item.container == HomeItemEntity.CONTAINER_DOCK) settings.dockColumns
                                    else home.screens.firstOrNull { it.id == open.item.container }?.cols ?: settings.defaultHomeCols,
                            )
                        )
                    }

                    // ---------------------------------------------------------- sheets & dialogs
                    if (ui.widgetPickerOpen) {
                        val sheet = androidx.compose.material3.rememberModalBottomSheetState()
                        ModalBottomSheet(onDismissRequest = { ui.widgetPickerOpen = false }, sheetState = sheet,
                            properties = SystemBars.sheetProperties(sheet)) {
                            app.tessera.launcher.widgets.WidgetPicker { info ->
                                ui.widgetPickerOpen = false
                                ui.editMode = false
                                activity.bindWidget(info, currentContainer())
                            }
                        }
                    }
                    ui.gridEditorFor?.let { screen ->
                        val live = home.screens.firstOrNull { it.id == screen.id } ?: screen
                        GridEditorSheet(live, home.itemsIn(live.id), settings, onApply = { r, c -> vm.setScreenGrid(live, r, c) },
                            onDismiss = { ui.gridEditorFor = null })
                    }
                    ui.editAppFor?.let { key ->
                        EditAppDialog(key, apps, onSave = { label, uri -> vm.setOverride(key, label, uri) }, onSaveTheme = { vm.setThemeParams(key, it) }, onDismiss = { ui.editAppFor = null })
                    }
                    ui.dialog?.let { d -> d { ui.dialog = null } }
                    LauncherHooks.onboarding(settings)
                    LauncherHooks.rootOverlay(ui)

                    // ---------------------------------------------------------- bar icons
                    // Whatever is behind each bar right now, over the wallpaper, bottom first.
                    val drawerSurface = MaterialTheme.colorScheme.surfaceContainerLow.luminance()
                    val statusBarPx = WindowInsets.statusBars.getTop(LocalDensity.current)
                    val overlayDim by LauncherHooks.overlayDim.collectAsState()
                    fun barLayers(drawerCovers: Boolean): List<BarIcons.Layer> = buildList {
                        add(BarIcons.Layer(0f, 0.04f * homeBlur)) // the window's dim behind the blur (setupWindowBlur)
                        if (drawerCovers) add(BarIcons.Layer(drawerSurface, 0.97f * ui.drawerProgress.value))
                        add(BarIcons.Layer(0f, overlayDim))
                        if (ui.resizingWidget != null) add(BarIcons.Layer(0f, WIDGET_RESIZE_SCRIM))
                    }
                    SystemBars.LauncherWindowIcons(
                        status = {
                            // the drawer slides up from 35 % down: it reaches the status bar only near the end
                            val p = ui.drawerProgress.value
                            barLayers(p > 0f && (1f - p) * heightPx * 0.35f < statusBarPx / 2f)
                        },
                        // its bottom edge sits on the navigation bar as soon as it shows
                        nav = { barLayers(ui.drawerProgress.value > 0f) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DropZones(drag: DragController) {
    val existing = drag.payload as? DragPayload.Existing
    val isApp = when (val p = drag.payload) {
        is DragPayload.NewApp -> true
        is DragPayload.Existing -> p.key != null
        null -> false
    }
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        // the last pill gets what is left and ellipsizes if a language runs long
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (existing != null) Zone(drag, DropZone.REMOVE, stringResource(R.string.action_remove), Icons.Rounded.Close)
        if (isApp) Zone(drag, DropZone.APP_INFO, stringResource(R.string.drop_app_info), Icons.Rounded.Info)
        if (isApp) Zone(drag, DropZone.UNINSTALL, stringResource(R.string.menu_uninstall), Icons.Rounded.Delete)
    }
}

@Composable
private fun Zone(drag: DragController, zone: DropZone, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val active = drag.hoverZone == zone
    androidx.compose.runtime.DisposableEffect(zone) { onDispose { drag.zones.remove(zone) } }
    val cs = MaterialTheme.colorScheme
    val (container, content) = when {
        !active -> cs.surfaceContainerHigh.copy(alpha = 0.95f) to cs.onSurface
        zone == DropZone.APP_INFO -> cs.primaryContainer to cs.onPrimaryContainer
        else -> cs.errorContainer to cs.onErrorContainer
    }
    val animContainer by animateColorAsState(container, label = "zoneContainer")
    val animContent by animateColorAsState(content, label = "zoneContent")
    Surface(
        shape = RoundedCornerShape(24.dp),
        // contentColor explicit: contentColorFor() can't match a translucent container (black text in dark mode)
        color = animContainer,
        contentColor = animContent,
        shadowElevation = 4.dp,
        modifier = Modifier.onGloballyPositioned { c ->
            // Generous hit area: extend downward a bit.
            val b = c.boundsInRoot()
            drag.zones[zone] = Rect(b.left - 24f, 0f, b.right + 24f, b.bottom + 48f)
        },
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp), maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DragGhost(p: DragPayload, drag: DragController, iconScale: Float) {
    val density = LocalDensity.current
    val iconDp = (BASE_ICON_DP * iconScale).dp
    val center = drag.position - drag.touchOffset
    val ghost = drag.ghost
    if (ghost != null) {
        Image(
            ghost, null,
            modifier = Modifier
                .offset { IntOffset((center.x - ghost.width / 2f).toInt(), (center.y - ghost.height / 2f).toInt()) }
                .size(with(density) { ghost.width.toDp() }, with(density) { ghost.height.toDp() })
                .graphicsLayer { scaleX = 1.04f; scaleY = 1.04f; alpha = 0.9f }
                .shadow(10.dp, RoundedCornerShape(20.dp)),
        )
        return
    }
    val key = when (p) {
        is DragPayload.NewApp -> p.key
        is DragPayload.Existing -> p.key
    }
    val sizePx = with(density) { iconDp.toPx() }
    Box(
        Modifier
            .offset { IntOffset((center.x - sizePx / 2).toInt(), (center.y - sizePx / 2).toInt()) }
            .graphicsLayer { scaleX = 1.12f; scaleY = 1.12f }
            .size(iconDp)
    ) {
        if (key != null) AppIconImage(key, iconDp, Modifier.shadow(8.dp, RoundedCornerShape(50)))
        else Box(Modifier.size(iconDp).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f), RoundedCornerShape(20.dp)))
    }
}

private suspend fun handleDrop(
    vm: LauncherViewModel,
    payload: DragPayload,
    target: DropTarget?,
    zone: DropZone?,
    ctx: android.content.Context,
) {
    val key = when (payload) {
        is DragPayload.NewApp -> payload.key
        is DragPayload.Existing -> payload.key
    }
    when (zone) {
        DropZone.REMOVE -> { (payload as? DragPayload.Existing)?.let { vm.removeItem(it.item) }; return }
        DropZone.APP_INFO -> { key?.let { vm.appRepo.openAppInfo(it) }; return }
        DropZone.UNINSTALL -> {
            key?.let { if (!vm.appRepo.uninstall(it)) Toast.makeText(ctx, ctx.getString(R.string.toast_cannot_uninstall), Toast.LENGTH_SHORT).show() }
            return
        }
        null -> {}
    }
    target ?: return
    val existing = (payload as? DragPayload.Existing)?.item
    val cell = target.cell
    val occupant = vm.itemAt(target.container, cell.x, cell.y)?.takeIf { it.id != existing?.id }
    if (occupant != null && key != null && cell.spanX == 1 && cell.spanY == 1 && occupant.type != ItemType.WIDGET) {
        if (LauncherHooks.onDropOnItem(DropOnItem(key, existing, occupant))) return
    }
    val free = if (vm.isFree(target.container, cell, existing?.id)) cell
    else vm.findFree(target.container, cell.spanX, cell.spanY, cell, existing?.id)
    if (free == null) {
        Toast.makeText(ctx, ctx.getString(R.string.toast_no_room_here), Toast.LENGTH_SHORT).show(); return
    }
    when (payload) {
        is DragPayload.NewApp -> vm.addApp(payload.key, target.container, free)
        is DragPayload.Existing -> vm.moveItem(payload.item, target.container, free)
    }
}

@Composable
private fun ItemMenuFor(req: MenuRequest, vm: LauncherViewModel, ui: LauncherUi, apps: AppsState, home: HomeState, ctx: android.content.Context, reconfigure: (Int) -> Unit = {}) {
    val dismiss = { ui.menu = null }
    val host = remember {
        object : AppMenuHost {
            override fun showDialog(content: @Composable (dismiss: () -> Unit) -> Unit) { ui.dialog = content }
            override fun toast(text: String) { Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show() }
        }
    }
    when (req) {
        is MenuRequest.App -> {
            val app = apps.byKey[req.key]
            val shortcuts = remember(req.key) { loadShortcuts(ctx, vm, req.key) }
            val entries = buildList {
                if (req.homeItem != null) add(MenuEntry(stringResource(R.string.action_remove), Icons.Rounded.Close) { vm.removeItem(req.homeItem) })
                if (req.source == MenuSource.DRAWER || req.source == MenuSource.SEARCH) add(MenuEntry(stringResource(R.string.menu_add_to_home), Icons.Rounded.Home) {
                    val c = home.screens.getOrNull(ui.currentPage)?.id ?: home.screens.firstOrNull()?.id ?: return@MenuEntry
                    vm.findFree(c, 1, 1)?.let { vm.addApp(req.key, c, it) } ?: host.toast(ctx.getString(R.string.toast_no_room_on_page))
                })
                add(MenuEntry(stringResource(R.string.menu_edit), Icons.Rounded.Edit) { ui.editAppFor = req.key })
                if (app != null) {
                    LauncherHooks.appMenuContributors.forEach { c ->
                        c.actions(AppMenuContext(app, req.homeItem, req.folderId, req.source)).forEach { a ->
                            add(MenuEntry(a.label, a.icon) { a.onClick(host) })
                        }
                    }
                }
                if (req.source == MenuSource.DRAWER) add(MenuEntry(stringResource(R.string.menu_hide), Icons.Rounded.VisibilityOff) { vm.setHidden(req.key, true) })
                add(MenuEntry(stringResource(R.string.menu_app_info), Icons.Rounded.Info) { vm.appRepo.openAppInfo(req.key) })
                if (app != null && vm.appRepo.canUninstall(req.key)) add(MenuEntry(stringResource(R.string.menu_uninstall), Icons.Rounded.Delete) {
                    if (!vm.appRepo.uninstall(req.key)) host.toast(ctx.getString(R.string.toast_cannot_uninstall))
                })
            }
            ItemMenuPopup(req.anchor, null, shortcuts, entries, onShortcut = { s -> startShortcut(ctx, s, req.anchor) }, onDismiss = dismiss)
        }
        is MenuRequest.Widget -> {
            ItemMenuPopup(req.anchor, null, emptyList(), listOf(
                MenuEntry(stringResource(R.string.menu_widget_resize), Icons.Rounded.OpenWith) { ui.resizingWidget = req.item.id },
            ) + listOfNotNull(
                req.item.appWidgetId?.takeIf { ctx.graph.widgets.info(it)?.configure != null }?.let { id ->
                    MenuEntry(stringResource(R.string.menu_widget_settings), Icons.Rounded.Settings) { reconfigure(id) }
                },
                MenuEntry(stringResource(R.string.action_remove), Icons.Rounded.Close) { vm.removeItem(req.item) },
            ), onShortcut = {}, onDismiss = dismiss)
        }
        is MenuRequest.Folder -> {
            ItemMenuPopup(req.anchor, req.item.folderId?.let { home.folders[it]?.name }, emptyList(), listOf(
                MenuEntry(stringResource(R.string.menu_remove_folder), Icons.Rounded.Close) {
                    val count = req.item.folderId?.let { home.slots[it]?.size } ?: 0
                    if (count == 0) vm.removeItem(req.item)
                    else host.showDialog { close ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = close,
                            title = { Text(stringResource(R.string.remove_folder_title)) },
                            text = { Text(pluralStringResource(R.plurals.remove_folder_text, count, count)) },
                            confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.removeItem(req.item); close() }) { Text(stringResource(R.string.action_remove)) } },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } },
                        )
                    }
                },
            ) + req.item.folderId?.let { home.folders[it] }?.let { folder ->
                LauncherHooks.folderMenuContributors.flatMap { c -> c.actions(folder, req.item) }
                    .map { a -> MenuEntry(a.label, a.icon) { a.onClick(host) } }
            }.orEmpty(), onShortcut = {}, onDismiss = dismiss)
        }
    }
}

private fun loadShortcuts(ctx: android.content.Context, vm: LauncherViewModel, key: AppKey): List<ShortcutInfo> = runCatching {
    val la = ctx.getSystemService(LauncherApps::class.java)
    if (!la.hasShortcutHostPermission()) return emptyList()
    val q = LauncherApps.ShortcutQuery()
        .setPackage(key.packageName)
        .setActivity(key.component)
        .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST)
    la.getShortcuts(q, vm.appRepo.userOf(key.userSerial) ?: return emptyList()).orEmpty().sortedBy { it.rank }
}.getOrDefault(emptyList())

private fun startShortcut(ctx: android.content.Context, s: ShortcutInfo, anchor: Rect) {
    runCatching {
        ctx.getSystemService(LauncherApps::class.java).startShortcut(s, android.graphics.Rect(anchor.left.toInt(), anchor.top.toInt(), anchor.right.toInt(), anchor.bottom.toInt()), null)
    }
}

/**
 * Keeps the wallpaper's offset in step with the home pages (or centred when [enabled] is off).
 * Only the [pages] real pages count; the offset is sent only when it changes.
 */
@Composable
private fun WallpaperScrollEffect(pager: androidx.compose.foundation.pager.PagerState, pages: Int, enabled: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(view, pages, enabled) {
        val wm = android.app.WallpaperManager.getInstance(view.context)
        val step = if (enabled) app.tessera.logic.home.WallpaperScroll.step(pages) else 0f
        while (view.windowToken == null) kotlinx.coroutines.delay(100) // not attached yet
        snapshotFlow {
            if (enabled) app.tessera.logic.home.WallpaperScroll.offset(pager.currentPage, pager.currentPageOffsetFraction, pages)
            else app.tessera.logic.home.WallpaperScroll.CENTRE
        }.distinctUntilChanged().collect { x ->
            val token = view.windowToken ?: return@collect
            runCatching {
                wm.setWallpaperOffsetSteps(step, 1f)
                wm.setWallpaperOffsets(token, x, 0.5f)
            }
        }
    }
}
