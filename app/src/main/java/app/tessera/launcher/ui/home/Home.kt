package app.tessera.launcher.ui.home

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.TesseraApp
import app.tessera.launcher.ui.icons.LocalIconMode
import app.tessera.launcher.ui.icons.LocalIconColors
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.data.db.HomeItemEntity.Companion.CONTAINER_DOCK
import app.tessera.launcher.data.db.ItemType
import app.tessera.launcher.data.db.ScreenEntity
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.hooks.FolderIconParams
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.hooks.MenuSource
import app.tessera.launcher.ui.HomeState
import app.tessera.launcher.ui.LocalLauncherUi
import app.tessera.launcher.ui.MenuRequest
import app.tessera.launcher.ui.OpenFolder
import app.tessera.launcher.ui.drag.DragPayload
import app.tessera.launcher.ui.drag.LocalDragController
import app.tessera.launcher.ui.drag.dragSource
import app.tessera.launcher.ui.grid.CellGrid
import app.tessera.launcher.ui.grid.CellRect
import app.tessera.launcher.ui.icons.AppIconImage
import app.tessera.launcher.ui.icons.LauncherIcon
import app.tessera.launcher.ui.icons.LocalAppsState
import app.tessera.launcher.widgets.WidgetHostComposable
import app.tessera.launcher.widgets.WidgetPlaceholder
import app.tessera.launcher.widgets.WidgetGestureListener

const val BASE_ICON_DP = 56f

fun HomeItemEntity.rect() = CellRect(cellX, cellY, spanX, spanY)

/** Callbacks from the home UI into the launcher. */
class HomeActions(
    val launch: (AppKey, Rect) -> Unit,
    val openWidgets: () -> Unit,
    val openWallpaper: () -> Unit,
    val openSettings: () -> Unit,
    val addScreen: () -> Unit,
    val deleteScreen: (ScreenEntity) -> Unit,
    val bindWidgetInto: (HomeItemEntity, android.appwidget.AppWidgetProviderInfo) -> Unit,
    val launchShortcut: (HomeItemEntity, Rect) -> Unit,
    val moveScreen: (ScreenEntity, Int) -> Unit,
)

@Composable
fun HomeContent(
    home: HomeState,
    settings: LauncherSettings,
    pager: PagerState,
    actions: HomeActions,
    modifier: Modifier = Modifier,
) {
    val ui = LocalLauncherUi.current
    val drag = LocalDragController.current
    val editScale by animateFloatAsState(if (ui.editMode) 0.84f else 1f, spring(dampingRatio = 0.75f, stiffness = 380f), label = "edit")
    val iconSize = (BASE_ICON_DP * settings.iconSizeScale).dp

    // A page added from the Add page card: the pager keeps the card (by key) in view, so scroll back
    // to the new page; the label and entrance end after a moment.
    val newPageId = ui.newPageId
    val screensNow by rememberUpdatedState(home.screens)
    androidx.compose.runtime.LaunchedEffect(newPageId) {
        val id = newPageId ?: return@LaunchedEffect
        val idx = withTimeoutOrNull(3000) {
            androidx.compose.runtime.snapshotFlow { screensNow.indexOfFirst { it.id == id } }.first { it >= 0 }
        }
        if (idx != null) {
            pager.animateScrollToPage(idx, animationSpec = androidx.compose.animation.core.tween(420, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            kotlinx.coroutines.delay(1600)
        }
        if (ui.newPageId == id) ui.newPageId = null
    }

    Column(modifier.fillMaxSize().statusBarsPadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                overscrollEffect = LauncherHooks.homePagerOverscroll(pager),
                beyondViewportPageCount = 2,
                key = { if (it < home.screens.size) home.screens[it].id else -1L },
            ) { page ->
                val screen = home.screens.getOrNull(page)
                // Entrance of a just-added page: grows and fades in so it reads as new.
                val appear = remember(screen?.id) { androidx.compose.animation.core.Animatable(if (screen != null && screen.id == ui.newPageId) 0f else 1f) }
                androidx.compose.runtime.LaunchedEffect(screen?.id) {
                    if (appear.value < 1f) appear.animateTo(1f, androidx.compose.animation.core.tween(520, delayMillis = 120, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val a = appear.value
                            scaleX = editScale * (0.86f + 0.14f * a); scaleY = editScale * (0.86f + 0.14f * a)
                            alpha = 0.2f + 0.8f * a
                        }
                ) {
                    if (screen == null) {
                        AddPageCard(actions.addScreen)
                    } else {
                        HomePage(screen, home, settings, iconSize, actions, isCurrent = page == pager.currentPage, pager = pager, index = page)
                    }
                }
            }
        }
        PageIndicator(count = home.screens.size, pager = pager, homeIndex = LauncherHooks.homePageIndex(home.screens))
        if (settings.dockEnabled) {
            val dockAlpha by animateFloatAsState(if (ui.editMode) 0f else 1f, label = "dockAlpha")
            Dock(home, settings, iconSize, actions, Modifier.alpha(dockAlpha))
        }
        Spacer(Modifier.navigationBarsPadding())
    }

    // Edit-mode bottom toolbar
    AnimatedVisibility(
        visible = ui.editMode && !drag.isDragging,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            EditToolbar(actions, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp))
        }
    }
}

@Composable
private fun HomePage(
    screen: ScreenEntity,
    home: HomeState,
    settings: LauncherSettings,
    iconSize: Dp,
    actions: HomeActions,
    isCurrent: Boolean,
    pager: PagerState,
    index: Int,
) {
    val ui = LocalLauncherUi.current
    val drag = LocalDragController.current
    val items = home.itemsIn(screen.id)
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val vc = LocalViewConfiguration.current
    // Page reorder (edit mode): offset follows the finger; reaching an edge swaps with the neighbour.
    var pageDrag by remember { mutableStateOf<Float?>(null) }
    val pageOffset by animateFloatAsState(pageDrag ?: 0f, if (pageDrag != null) snap() else spring(dampingRatio = 0.7f), label = "pageDrag")
    val latestIndex by rememberUpdatedState(index)
    val latestScreens by rememberUpdatedState(home.screens)
    var pageCoords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    // While this page is being dragged and its position changes, keep it on screen.
    androidx.compose.runtime.LaunchedEffect(index) {
        if (pageDrag != null && pager.currentPage != index) pager.animateScrollToPage(index)
    }
    val hover = drag.hover?.takeIf { it.container == screen.id }?.cell
    val border by animateColorAsState(
        if (ui.editMode) MaterialTheme.colorScheme.outline.copy(alpha = 0.7f) else Color.Transparent, label = "pageBorder")
    var gridBounds by remember { mutableStateOf(Rect.Zero) }
    Column(Modifier.fillMaxSize()) {
        AnimatedVisibility(ui.editMode) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    androidx.compose.animation.AnimatedVisibility(ui.newPageId == screen.id, enter = fadeIn(), exit = fadeOut()) {
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                            Text(stringResource(R.string.home_new_page), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                }
                LauncherHooks.editPageAction(screen)
                FilledTonalIconButton(onClick = { ui.gridEditorFor = screen }) { Icon(Icons.Rounded.GridView, stringResource(R.string.home_page_grid)) }
                Spacer(Modifier.width(8.dp))
                if (home.screens.size > 1) {
                    FilledTonalIconButton(onClick = { actions.deleteScreen(screen) }) { Icon(Icons.Rounded.Delete, stringResource(R.string.home_delete_page)) }
                }
            }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .graphicsLayer {
                    translationX = pageOffset
                    val lifted = if (pageDrag != null) 1.04f else 1f
                    scaleX = lifted; scaleY = lifted
                    shadowElevation = if (pageDrag != null) 24f else 0f
                    shape = RoundedCornerShape(28.dp); clip = false
                }
                .padding(horizontal = 8.dp)
                .border(2.dp, if (pageDrag != null) MaterialTheme.colorScheme.primary else border, RoundedCornerShape(28.dp))
                .onGloballyPositioned { pageCoords = it }
                .pointerInput(ui.editMode, screen.id, items) {
                    if (!ui.editMode) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val cw = size.width.toFloat() / screen.cols
                        val ch = size.height.toFloat() / screen.rows
                        val c = CellRect((down.position.x / cw).toInt(), (down.position.y / ch).toInt())
                        if (items.any { it.rect().overlaps(c) }) return@awaitEachGesture
                        var moved = Offset.Zero
                        val long = withTimeoutOrNull(vc.longPressTimeoutMillis) {
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch2 = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                                if (!ch2.pressed || ch2.isConsumed) return@withTimeoutOrNull false
                                moved += ch2.positionChange()
                                if (moved.getDistance() > vc.touchSlop) return@withTimeoutOrNull false
                            }
                            @Suppress("UNREACHABLE_CODE") false
                        } ?: true
                        if (!long) return@awaitEachGesture
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        pageDrag = 0f
                        val width = ui.screenWidthPx
                        fun rootX(p: Offset) = pageCoords?.localToRoot(p)?.x ?: p.x
                        // Root coords include our own translation + pager scroll; the page slot returns
                        // to the same place after a swap, so the start stays valid.
                        val startX = rootX(down.position)
                        var lastSwap = 0L
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val ch2 = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch2.pressed) { ch2.consume(); break }
                            ch2.consume()
                            val x = rootX(ch2.position)
                            pageDrag = x - startX
                            val now = System.currentTimeMillis()
                            val i = latestIndex
                            val dir = when {
                                x < width * 0.12f && i > 0 -> -1
                                x > width * 0.88f && i < latestScreens.lastIndex -> 1
                                else -> 0
                            }
                            if (dir != 0 && now - lastSwap > 650) {
                                lastSwap = now
                                actions.moveScreen(screen, i + dir) // pager follows once the new order arrives
                            }
                        }
                        pageDrag = null
                    }
                }
                .onGloballyPositioned { gridBounds = it.boundsInRoot() }
                .pointerInput(screen.id, items) {
                    detectTapGestures(
                        onTap = { if (ui.editMode) ui.editMode = false },
                        onLongPress = { pos ->
                            // Only on empty space.
                            val cw = size.width.toFloat() / screen.cols
                            val ch = size.height.toFloat() / screen.rows
                            val c = CellRect((pos.x / cw).toInt(), (pos.y / ch).toInt())
                            if (items.none { it.rect().overlaps(c) }) ui.editMode = true
                        },
                    )
                }
        ) {
            CellGrid(
                rows = screen.rows,
                cols = screen.cols,
                items = items,
                key = { it.id },
                cell = { it.rect() },
                highlight = hover,
                onGeometry = if (isCurrent) { g -> drag.grids[screen.id] = g } else null,
                modifier = Modifier.fillMaxSize(),
            ) { item ->
                HomeItemView(item, home, settings, iconSize, if (item.container == CONTAINER_DOCK) MenuSource.DOCK else MenuSource.HOME, actions, pager = pager, pageIndex = index)
            }
        }
    }
}

@Composable
fun HomeItemView(
    item: HomeItemEntity,
    home: HomeState,
    settings: LauncherSettings,
    iconSize: Dp,
    source: MenuSource,
    actions: HomeActions,
    /** The home pager and this item's page; null in the dock. A folder opens only once the pager rests on its page. */
    pager: PagerState? = null,
    pageIndex: Int = 0,
) {
    val ui = LocalLauncherUi.current
    val drag = LocalDragController.current
    val apps = LocalAppsState.current
    val beingDragged = (drag.payload as? DragPayload.Existing)?.item?.id == item.id
    var pressed by remember { mutableStateOf(false) }
    val showLabel = source != MenuSource.DOCK
    Box(Modifier.fillMaxSize().alpha(if (beingDragged) 0f else 1f), contentAlignment = Alignment.Center) {
        when (item.type) {
            ItemType.SHORTCUT -> {
                // Owning app (for the badge, menu and fallback icon).
                val pkg = item.shortcutPackage ?: item.componentKey?.substringBefore('/')
                val app = apps.apps.firstOrNull { it.key.componentKey == item.componentKey && it.key.userSerial == item.userSerial }
                    ?: apps.apps.firstOrNull { it.packageName == pkg && it.key.userSerial == item.userSerial }
                LauncherIcon(
                    icon = { ShortcutIconImage(item, app, it) },
                    label = if (showLabel && !settings.hideAppLabels) (item.label ?: app?.let { apps.label(it) } ?: "") else null,
                    iconSize = iconSize,
                    pressed = pressed,
                    modifier = Modifier.dragSource(
                        drag = drag,
                        payload = { DragPayload.Existing(item, null) },
                        onTap = { r -> if (ui.editMode) ui.editMode = false else actions.launchShortcut(item, r) },
                        onLongPress = { r ->
                            ui.menu = app?.let { MenuRequest.App(it.key, r, source, homeItem = item) } ?: MenuRequest.Widget(item, r)
                        },
                        onDragStarted = { ui.menu = null },
                        onPressed = { pressed = it },
                    ),
                )
            }
            ItemType.APP -> {
                val key = item.componentKey?.let { AppKey(it, item.userSerial) } ?: return@Box
                LauncherIcon(
                    icon = { AppIconImage(key, it) },
                    label = if (showLabel && !settings.hideAppLabels) (item.label ?: apps.label(key)) else null,
                    iconSize = iconSize,
                    badge = LauncherHooks.newAppBadge && key in apps.newApps,
                    pressed = pressed,
                    modifier = Modifier.dragSource(
                        drag = drag,
                        payload = { DragPayload.Existing(item, key) },
                        onTap = { r -> if (ui.editMode) ui.editMode = false else actions.launch(key, r) },
                        onLongPress = { r -> ui.menu = MenuRequest.App(key, r, source, homeItem = item) },
                        onDragStarted = { ui.menu = null },
                        onPressed = { pressed = it },
                    ),
                )
            }
            ItemType.FOLDER -> {
                val folder = item.folderId?.let { home.folders[it] } ?: return@Box
                val slots = home.slots[folder.id].orEmpty()
                val scope = rememberCoroutineScope()
                val iconCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
                LauncherIcon(
                    icon = { size ->
                        LauncherHooks.folderIcon(FolderIconParams(folder, slots, size.value) { k, s -> AppIconImage(k, s.dp) })
                    },
                    label = if (showLabel && !settings.hideFolderLabels) folder.name else null,
                    iconSize = iconSize,
                    pressed = pressed,
                    modifier = Modifier.onPlaced { iconCoords[0] = it }.dragSource(
                        drag = drag,
                        payload = { DragPayload.Existing(item, null) },
                        onTap = { r ->
                            // Tapped while the pages swipe (or a touch stopped them half-way): the icon and its
                            // page's grid are shifted by part of a page, and the panel would be placed from
                            // there. Settle onto the folder's page first, then measure the icon again.
                            if (pager == null || pager.restsOn(pageIndex)) ui.openFolder = OpenFolder(item, r)
                            else scope.launch {
                                pager.animateScrollToPage(pageIndex, animationSpec = tween(180, easing = FastOutSlowInEasing))
                                // one frame for the settled layout, one for the page's grid geometry it reports
                                repeat(2) { withFrameNanos { } }
                                val settled = iconCoords[0]?.takeIf { it.isAttached }?.boundsInRoot() ?: r
                                ui.openFolder = OpenFolder(item, settled)
                            }
                        },
                        onLongPress = { r -> ui.menu = MenuRequest.Folder(item, r) },
                        onDragStarted = { ui.menu = null },
                        onPressed = { pressed = it },
                    ),
                )
            }
            ItemType.WIDGET -> {
                var bounds by remember { mutableStateOf(Rect.Zero) }
                Box(Modifier.fillMaxSize().onGloballyPositioned { bounds = it.boundsInRoot() }) {
                    val id = item.appWidgetId
                    if (id != null) {
                        val view = androidx.compose.ui.platform.LocalView.current
                        val slop = androidx.compose.ui.platform.LocalViewConfiguration.current.touchSlop * 1.5f
                        val cur by androidx.compose.runtime.rememberUpdatedState(item)
                        val gestures = remember(view) {
                            object : WidgetGestureListener {
                                var start = Offset.Zero
                                var dragging = false
                                fun toRoot(x: Float, y: Float): Offset {
                                    val loc = IntArray(2).also { view.getLocationOnScreen(it) }
                                    return Offset(x - loc[0], y - loc[1])
                                }
                                override fun onLongPress(rawX: Float, rawY: Float) {
                                    start = toRoot(rawX, rawY); dragging = false
                                    ui.menu = MenuRequest.Widget(cur, bounds)
                                }
                                override fun onLongPressMove(rawX: Float, rawY: Float) {
                                    val p = toRoot(rawX, rawY)
                                    if (!dragging && (p - start).getDistance() > slop) {
                                        dragging = true
                                        ui.menu = null
                                        val snap = runCatching { snapshotOf(view, bounds) }.getOrNull()
                                        drag.start(DragPayload.Existing(cur, null), p, touchOffset = start - bounds.center, ghost = snap)
                                    }
                                    if (dragging) drag.moveTo(p)
                                }
                                override fun onLongPressUp() {
                                    if (dragging) drag.end()
                                    dragging = false
                                }
                            }
                        }
                        WidgetHostComposable(id, app.tessera.launcher.hooks.WidgetTuning.livePadding[item.id] ?: item.widgetPaddingDp, gestures)
                    } else {
                        WidgetPlaceholder(
                            item = item,
                            onAdd = { info -> actions.bindWidgetInto(item, info) },
                            modifier = Modifier.dragSource(
                                drag = drag,
                                payload = { DragPayload.Existing(item, null) },
                                onTap = { },
                                onLongPress = { r -> ui.menu = MenuRequest.Widget(item, r) },
                                onDragStarted = { ui.menu = null },
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Dock(home: HomeState, settings: LauncherSettings, iconSize: Dp, actions: HomeActions, modifier: Modifier) {
    val drag = LocalDragController.current
    val hover = drag.hover?.takeIf { it.container == CONTAINER_DOCK }?.cell
    CellGrid(
        rows = 1,
        cols = settings.dockColumns,
        items = home.itemsIn(CONTAINER_DOCK),
        key = { it.id },
        cell = { it.rect() },
        highlight = hover,
        onGeometry = { g -> drag.grids[CONTAINER_DOCK] = g },
        modifier = modifier.fillMaxWidth().height(iconSize + 40.dp).padding(horizontal = 8.dp),
    ) { item ->
        HomeItemView(item, home, settings, iconSize, MenuSource.DOCK, actions)
    }
}

/** Dark outline under the white page dots, for legibility over light wallpapers. */
private val IndicatorHalo = Color.Black.copy(alpha = 0.22f)

@Composable
private fun PageIndicator(count: Int, pager: PagerState, homeIndex: Int = 0) {
    Row(Modifier.fillMaxWidth().height(20.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (count <= 1) return@Row
        repeat(count) { i ->
            val selected = pager.currentPage == i
            if (i == homeIndex) {
                // the home page: a small house instead of a dot (Pixel/Nova style)
                // white over the wallpaper, with a faint dark halo so it stays visible on light wallpapers
                Box(Modifier.padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Home, null, Modifier.size(if (selected) 15.dp else 13.dp), tint = IndicatorHalo)
                    Icon(
                        Icons.Rounded.Home, stringResource(R.string.home_page_is_home),
                        Modifier.size(if (selected) 13.dp else 11.dp),
                        tint = Color.White.copy(alpha = if (selected) 0.95f else 0.6f),
                    )
                }
                return@repeat
            }
            val w by animateDpAsState(if (selected) 18.dp else 6.dp, spring(dampingRatio = 0.6f), label = "dot")
            Box(
                Modifier.padding(horizontal = 3.dp).size(w, 6.dp)
                    .border(0.75.dp, IndicatorHalo, CircleShape)
                    .background(Color.White.copy(alpha = if (selected) 0.95f else 0.6f), CircleShape)
            )
        }
    }
}

@Composable
private fun AddPageCard(onAdd: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(top = 56.dp, start = 8.dp, end = 8.dp), contentAlignment = Alignment.Center) {
        Surface(
            onClick = onAdd,
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.8f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Rounded.Add, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.home_add_page), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun EditToolbar(actions: HomeActions, modifier: Modifier) {
    val ui = LocalLauncherUi.current
    Surface(shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp, modifier = modifier) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToolbarButton(Icons.Rounded.Widgets, stringResource(R.string.home_toolbar_widgets), actions.openWidgets)
            ToolbarButton(Icons.Rounded.Wallpaper, stringResource(R.string.home_toolbar_wallpaper), actions.openWallpaper)
            ToolbarButton(Icons.Rounded.Settings, stringResource(R.string.home_toolbar_settings), actions.openSettings)
            ToolbarButton(Icons.Rounded.Check, stringResource(R.string.action_done)) { ui.editMode = false }
        }
    }
}

@Composable
private fun ToolbarButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip28().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

private fun Modifier.clip28() = clip(RoundedCornerShape(28.dp))

/** Bitmap of the given root-coordinate area of the launcher window (for a drag ghost). */
internal fun snapshotOf(view: android.view.View, r: Rect): androidx.compose.ui.graphics.ImageBitmap? {
    val w = r.width.toInt(); val h = r.height.toInt()
    if (w <= 0 || h <= 0) return null
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    c.translate(-r.left, -r.top)
    view.rootView.draw(c)
    return bmp.asImageBitmap()
}

/** Pinned shortcut icon (shortcut's own icon, themed like apps, with an app badge). */
@Composable
private fun ShortcutIconImage(item: HomeItemEntity, owner: AppInfo?, size: Dp) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val g = ctx.applicationContext.let { (it as TesseraApp).graph }
    val mode = LocalIconMode.current
    val colors = LocalIconColors.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
    val bmp by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, item.shortcutId, owner, mode, colors, px) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val info = item.shortcutId?.let { id -> item.shortcutPackage?.let { g.apps.shortcut(it, id, item.userSerial) } }
            when {
                info != null -> g.icons.loadShortcut(info, owner, mode, colors, px)
                owner != null -> g.icons.load(owner, mode, colors, px, null)
                else -> null
            }
        }
    }
    Box(Modifier.size(size)) {
        bmp?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize()) }
    }
}

/** True when the pager stands still exactly on page [index]. */
private fun PagerState.restsOn(index: Int): Boolean =
    !isScrollInProgress && currentPage == index && kotlin.math.abs(currentPageOffsetFraction) < 0.001f
