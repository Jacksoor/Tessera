package app.tessera.launcher.ui.drawer

import app.tessera.logic.util.LabelOrder
import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import app.tessera.launcher.graph
import app.tessera.launcher.ui.icons.LocalIconColors
import app.tessera.launcher.ui.icons.LocalIconMode
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.hooks.DrawerHeaderParams
import app.tessera.launcher.hooks.DrawerOverlayParams
import app.tessera.launcher.hooks.DrawerTabMenuParams
import app.tessera.launcher.ui.overscroll.rememberRevealOverscroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import kotlinx.coroutines.withTimeoutOrNull
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.hooks.sharePointerInputWithSiblings
import app.tessera.launcher.hooks.MenuSource
import app.tessera.launcher.ui.AppsState
import app.tessera.launcher.ui.DrawerState
import app.tessera.launcher.ui.LocalLauncherUi
import app.tessera.launcher.ui.MenuRequest
import app.tessera.launcher.ui.drag.DragPayload
import app.tessera.launcher.ui.drag.LocalDragController
import app.tessera.launcher.ui.drag.dragSource
import app.tessera.launcher.ui.grid.CellGrid
import app.tessera.launcher.ui.grid.CellRect
import app.tessera.launcher.ui.home.BASE_ICON_DP
import app.tessera.launcher.ui.icons.AppIconImage
import app.tessera.launcher.ui.icons.LauncherIcon
import app.tessera.logic.tabs.TabOrder
import kotlinx.coroutines.launch

/** A tab as shown in the drawer: "All" (id null) or a user tab. */
data class DrawerPage(val tab: DrawerTabEntity?, val apps: List<AppInfo>)

/**
 * Builds the tab pages: sensitive (locked) tabs and their apps are hidden everywhere. Revealed
 * sensitive tabs go after the last tab ([TabOrder.Side.RIGHT]) or before All ([TabOrder.Side.LEFT]).
 */
fun buildDrawerPages(
    apps: AppsState,
    drawer: DrawerState,
    unlocked: Set<Long>,
    hiddenFromAll: Set<Long> = LauncherHooks.tabsHiddenFromAll,
    side: TabOrder.Side = TabOrder.Side.RIGHT,
): List<DrawerPage> {
    val visibleTabs = LauncherHooks.visibleTabs(drawer.tabs, unlocked)
    val visibleIds = visibleTabs.map { it.id }.toSet()
    val hiddenKeys = drawer.tabs.filter { it.sensitive && it.id !in visibleIds }
        .flatMap { t -> drawer.membership[t.id].orEmpty().map { AppKey(it.componentKey, it.userSerial) } }.toSet()
    val all = apps.visibleApps().filter { it.key !in hiddenKeys }
    val sensitiveUnlockedKeys = drawer.tabs.filter { it.sensitive && it.id in visibleIds }
        .flatMap { t -> drawer.membership[t.id].orEmpty().map { AppKey(it.componentKey, it.userSerial) } }.toSet()
    val hiddenFromAllKeys = drawer.tabs.filter { it.id in hiddenFromAll }
        .flatMap { t -> drawer.membership[t.id].orEmpty().map { AppKey(it.componentKey, it.userSerial) } }.toSet()
    val byName = LabelOrder.comparator()
    val allPage = DrawerPage(null, all.filter { it.key !in sensitiveUnlockedKeys && it.key !in hiddenFromAllKeys }.sortedWith(compareBy(byName) { apps.label(it) }))
    val tabPages = visibleTabs.map { tab ->
        val members = drawer.membership[tab.id].orEmpty()
        val inTab = members.mapNotNull { m -> apps.byKey[AppKey(m.componentKey, m.userSerial)]?.let { it to m.position } }
            .filter { apps.overrides[it.first.key]?.hidden != true }
            .sortedWith(compareBy<Pair<AppInfo, Int?>> { it.second ?: Int.MAX_VALUE }.thenBy(byName) { apps.label(it.first) })
            .map { it.first }
        DrawerPage(tab, inTab)
    }
    val (revealedPages, visiblePages) = tabPages.partition { it.tab?.sensitive == true }
    return if (side == TabOrder.Side.LEFT) revealedPages + allPage + visiblePages
    else listOf(allPage) + visiblePages + revealedPages
}

/** The "All" page (always present; first unless revealed tabs sit on the left). */
private fun List<DrawerPage>.allPage() = first { it.tab == null }
private fun List<DrawerPage>.allIndex() = indexOfFirst { it.tab == null }.coerceAtLeast(0)

@Composable
fun AppDrawer(
    apps: AppsState,
    drawer: DrawerState,
    settings: LauncherSettings,
    progress: () -> Float,
    onDragClose: (deltaFraction: Float) -> Unit,
    onSettle: (velocity: Float) -> Unit,
    onLaunch: (AppKey, Rect) -> Unit,
    heightPx: Float,
    modifier: Modifier = Modifier,
) {
    val ui = LocalLauncherUi.current
    val drag = LocalDragController.current
    val unlocked by LauncherHooks.unlockedTabs.collectAsState()
    val hiddenFromAll = LauncherHooks.tabsHiddenFromAll
    val side = settings.sensitiveRevealSide
    val pages = remember(apps, drawer, unlocked, hiddenFromAll, side) { buildDrawerPages(apps, drawer, unlocked, hiddenFromAll, side) }
    val tabPager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val iconSize = (BASE_ICON_DP * settings.iconSizeScale).dp
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val menuHost = remember {
        object : app.tessera.launcher.hooks.AppMenuHost {
            override fun showDialog(content: @Composable (dismiss: () -> Unit) -> Unit) { ui.dialog = content }
            override fun toast(text: String) { android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    LaunchedEffect(ui.drawerTargetOpen) {
        if (!ui.drawerTargetOpen) {
            ui.drawerSearch = ""
            focus.clearFocus(); keyboard?.hide()
            LauncherHooks.relockSensitiveTabs()
            tabPager.scrollToPage(pages.allIndex()) // All; it stays put (by key) when the hidden tabs go
        }
    }

    // Pull down at the top of the grid closes the drawer.
    val closeConnection = remember(heightPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < 0 && progress() < 1f) {
                    onDragClose(available.y / heightPx)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 0 && source == NestedScrollSource.UserInput) {
                    onDragClose(available.y / heightPx)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (progress() < 1f) { onSettle(available.y); return available }
                return Velocity.Zero
            }
        }
    }

    // Pre-warm every icon of this drawer off the main thread (and upload to the GPU), so scrolling
    // never waits on decoding/rendering and cells draw their first frame with the bitmap.
    val iconLoader = ctx.graph.icons
    val iconMode = LocalIconMode.current
    val iconColors = LocalIconColors.current
    val iconPx = with(androidx.compose.ui.platform.LocalDensity.current) { iconSize.roundToPx() }
    LaunchedEffect(apps.apps, iconMode, iconColors, iconPx, iconLoader.policy, iconLoader.scoreVersion) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            apps.visibleApps().forEach { a ->
                iconLoader.load(a, iconMode, iconColors, iconPx, apps.overrides[a.key]?.customIconUri, apps.overrides[a.key]?.iconStyle)
                    .asAndroidBitmap().prepareToDraw()
            }
        }
    }

    // ---- Sensitive tabs: over-drag past the last tab (side RIGHT) or the first one (LEFT, pulling
    // right) to reveal them. The pager shows the platform stretch at both edges; the effect reads the
    // pull from the overscroll delta at the reveal edge (haptic at the threshold).
    val hasLocked = drawer.tabs.any { it.sensitive && it.id !in unlocked }
    var widthPx by remember { mutableStateOf(1f) }
    // Tab to settle on once it's in [pages]: the first revealed one, or one the tab menu moved.
    var followTab by remember { mutableStateOf<Long?>(null) }
    val revealOverscroll = rememberRevealOverscroll(
        side = side,
        enabled = hasLocked,
        thresholdPx = widthPx * settings.sensitiveRevealThreshold,
        onReveal = {
            // optional fingerprint / screen-lock check first; a cancelled check keeps them hidden
            LauncherHooks.guardReveal(ctx, scope) {
                if (ui.drawerTargetOpen) { // the drawer may have closed while the prompt was up
                    val sensitive = drawer.tabs.filter { it.sensitive }
                    // land on the hidden tab nearest the visible ones (next to All on the left)
                    followTab = TabOrder.revealLanding(sensitive.map { TabOrder.Tab(it.id, it.position, true) }, side)
                    LauncherHooks.unlockedTabs.value = LauncherHooks.unlockedTabs.value + sensitive.map { it.id }
                }
            }
        },
    )
    LaunchedEffect(pages, followTab) {
        val target = followTab ?: return@LaunchedEffect
        val i = pages.indexOfFirst { it.tab?.id == target }
        if (i >= 0) { tabPager.animateScrollToPage(i, animationSpec = spring(dampingRatio = 0.85f, stiffness = 300f)); followTab = null }
    }
    var tabMenu by remember { mutableStateOf<Pair<DrawerTabEntity, Rect>?>(null) }

    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.97f))
            .nestedScroll(closeConnection)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (pages.size > 1 && ui.drawerSearch.isBlank()) Box {
                PrimaryScrollableTabRow(
                    selectedTabIndex = tabPager.currentPage.coerceAtMost(pages.lastIndex),
                    containerColor = Color.Transparent,
                    edgePadding = 16.dp,
                    divider = {},
                ) {
                    pages.forEachIndexed { i, p -> key(p.tab?.id) {
                        // Revealed (sensitive) tabs grow in.
                        val appear = remember(p.tab?.id) { androidx.compose.animation.core.Animatable(if (p.tab?.sensitive == true) 0f else 1f) }
                        LaunchedEffect(p.tab?.id) { appear.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 300f)) }
                        Tab(
                            selected = tabPager.currentPage == i,
                            onClick = { scope.launch { tabPager.animateScrollToPage(i) } },
                            text = { Text(p.tab?.name ?: stringResource(R.string.tab_all)) },
                            modifier = Modifier
                                .graphicsLayer {
                                    alpha = appear.value.coerceIn(0f, 1f); scaleX = 0.6f + 0.4f * appear.value; scaleY = scaleX
                                }
                                .then(p.tab?.let { t -> Modifier.tabLongPress { r -> tabMenu = t to r } } ?: Modifier),
                        )
                    } }
                }
            } else Box {
                Spacer(Modifier.height(16.dp))
            }

            if (ui.drawerSearch.isBlank()) {
                LauncherHooks.drawerHeader(
                    DrawerHeaderParams(
                        currentTab = pages.getOrNull(tabPager.currentPage)?.tab,
                        newApps = pages.allPage().apps.filter { it.key in apps.newApps },
                        selectTab = { id ->
                            val i = pages.indexOfFirst { it.tab?.id == id }.coerceAtLeast(0)
                            scope.launch { tabPager.animateScrollToPage(i) }
                        },
                        host = menuHost,
                    )
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = ui.drawerSearch.isNotBlank(),
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "search",
                ) { searching ->
                    if (searching) {
                        // case and accents don't matter ("ecran" finds "Écran"); names starting with the query first
                        val q = LabelOrder.searchKey(ui.drawerSearch.trim())
                        val results = pages.allPage().apps.plus(pages.filter { it.tab != null }.flatMap { it.apps }).distinctBy { it.key }
                            .filter { LabelOrder.searchKey(apps.label(it)).contains(q) || it.packageName.contains(q) }
                            .sortedBy { if (LabelOrder.searchKey(apps.label(it)).startsWith(q)) 0 else 1 }
                        AppPages(results, apps, settings, iconSize, MenuSource.SEARCH, onLaunch, forceContinuous = true)
                    } else {
                        HorizontalPager(
                            state = tabPager,
                            modifier = Modifier.fillMaxSize(),
                            key = { pages.getOrNull(it)?.tab?.id ?: -1L },
                            overscrollEffect = revealOverscroll,
                        ) { i ->
                            val page = pages.getOrNull(i) ?: return@HorizontalPager
                            AppPages(page.apps, apps, settings, iconSize, MenuSource.DRAWER, onLaunch)
                        }
                    }
                }
            }

            SearchBar(
                query = ui.drawerSearch,
                onQuery = { ui.drawerSearch = it },
                onGo = {
                    val q = LabelOrder.searchKey(ui.drawerSearch.trim())
                    pages.allPage().apps.firstOrNull { LabelOrder.searchKey(apps.label(it)).contains(q) }?.let { onLaunch(it.key, Rect.Zero) }
                },
                modifier = Modifier.imePadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        // Above tab row + pages; must only consume pointers once a stroke is a recognized shape.
        Box(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 88.dp).sharePointerInputWithSiblings()) {
            LauncherHooks.drawerOverlay(
                DrawerOverlayParams(
                    allTabs = drawer.tabs,
                    currentTab = pages.getOrNull(tabPager.currentPage)?.tab,
                    unlock = { id -> LauncherHooks.unlockedTabs.value = LauncherHooks.unlockedTabs.value + id },
                )
            )
        }
        tabMenu?.let { (tab, anchor) ->
            // the tab may have been renamed/changed meanwhile: hand over the current row
            val current = drawer.tabs.firstOrNull { it.id == tab.id }
            if (current != null) LauncherHooks.drawerTabMenu(
                DrawerTabMenuParams(
                    tab = current,
                    anchor = anchor,
                    allTabs = drawer.tabs,
                    follow = { id -> followTab = id },
                    host = menuHost,
                    dismiss = { tabMenu = null },
                )
            )
        }
    }
    LaunchedEffect(ui.drawerTargetOpen, ui.drawerSearch.isBlank()) {
        if (!ui.drawerTargetOpen || ui.drawerSearch.isNotBlank()) tabMenu = null
    }
}

/**
 * Long-press on a tab label without disturbing the Tab's own click or the tab row's scrolling:
 * watches the Initial pass and only consumes once the press became a long press (so no click follows).
 */
private fun Modifier.tabLongPress(onLongPress: (Rect) -> Unit): Modifier = composed {
    val coords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val vc = androidx.compose.ui.platform.LocalViewConfiguration.current
    val callback by androidx.compose.runtime.rememberUpdatedState(onLongPress)
    this
        .onPlaced { coords[0] = it }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var moved = Offset.Zero
                val long = withTimeoutOrNull(vc.longPressTimeoutMillis) {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                        if (!c.pressed || c.isConsumed) return@withTimeoutOrNull false
                        moved += c.positionChange()
                        if (moved.getDistance() > vc.touchSlop) return@withTimeoutOrNull false
                    }
                    @Suppress("UNREACHABLE_CODE") false
                } ?: true
                if (!long) return@awaitEachGesture
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                callback(coords[0]?.boundsInRoot() ?: Rect.Zero)
                // swallow the rest of this press so the Tab doesn't also get a click
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    ev.changes.forEach { it.consume() }
                    if (ev.changes.none { it.pressed }) break
                }
            }
        }
}

@Composable
private fun AppPages(
    list: List<AppInfo>,
    apps: AppsState,
    settings: LauncherSettings,
    iconSize: Dp,
    source: MenuSource,
    onLaunch: (AppKey, Rect) -> Unit,
    /** Search results: always a scrollable grid (fewer rows above the keyboard, same cell size). */
    forceContinuous: Boolean = false,
) {
    // Cell height comes from the drawer height WITHOUT the keyboard: with the IME open the grid
    // shows fewer rows instead of squashing the cells (features: drawer feedback, search).
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val ime = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(density)
        val nav = androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(density)
        val keyboardDp = with(density) { (ime - nav).coerceAtLeast(0).toDp() }
        val rowHeight = (maxHeight + keyboardDp) / settings.drawerRows
        if (settings.drawerContinuous || forceContinuous) {
            val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(settings.drawerCols),
                state = grid,
                modifier = Modifier.fillMaxSize()
                    .edgeFade(top = { grid.canScrollBackward }, bottom = { grid.canScrollForward })
                    .padding(horizontal = 8.dp),
            ) {
                items(list.size, key = { list[it].key.toString() }, contentType = { 0 }) { idx ->
                    Box(Modifier.height(rowHeight)) { DrawerAppCell(list[idx], apps, settings, iconSize, source, onLaunch) }
                }
            }
            return@BoxWithConstraints
        }
        val perPage = settings.drawerRows * settings.drawerCols
        val chunks = remember(list, perPage) { list.chunked(perPage).ifEmpty { listOf(emptyList()) } }
        val pager = rememberPagerState { chunks.size }
        Row(Modifier.fillMaxSize()) {
            VerticalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxSize()
                    .edgeFade(top = { pager.canScrollBackward }, bottom = { pager.canScrollForward }),
                key = { it },
            ) { p ->
                val chunk = chunks.getOrNull(p).orEmpty()
                val cells = remember(chunk, settings.drawerCols) {
                    chunk.mapIndexed { idx, a -> a.key to CellRect(idx % settings.drawerCols, idx / settings.drawerCols) }.toMap()
                }
                // the page keeps its keyboard-less height (cells never squash); it may extend under the IME
                Box(Modifier.fillMaxWidth().height(rowHeight * settings.drawerRows)) {
                    CellGrid(
                        rows = settings.drawerRows,
                        cols = settings.drawerCols,
                        items = chunk,
                        key = { it.key.toString() },
                        cell = { cells.getValue(it.key) },
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                        animateMoves = false,
                    ) { app -> DrawerAppCell(app, apps, settings, iconSize, source, onLaunch) }
                }
            }
            if (chunks.size > 1) VerticalIndicator(pager, Modifier.align(Alignment.CenterVertically).padding(end = 6.dp))
        }
    }
}

/**
 * Plain alpha fade of the content at the top/bottom edge, only while more content lies that way;
 * animates in and out with the scroll position (features: drawer feedback).
 */
@Composable
private fun Modifier.edgeFade(top: () -> Boolean, bottom: () -> Boolean, length: Dp = 64.dp): Modifier {
    val t by androidx.compose.animation.core.animateFloatAsState(if (top()) 1f else 0f, label = "fadeTop")
    val b by androidx.compose.animation.core.animateFloatAsState(if (bottom()) 1f else 0f, label = "fadeBottom")
    return this
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = length.toPx().coerceAtMost(size.height / 3)
            if (t > 0f) drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 1f - t), 1f to Color.Black, startY = 0f, endY = h,
                ),
                size = androidx.compose.ui.geometry.Size(size.width, h),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
            )
            if (b > 0f) drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to Color.Black, 1f to Color.Black.copy(alpha = 1f - b), startY = size.height - h, endY = size.height,
                ),
                topLeft = Offset(0f, size.height - h),
                size = androidx.compose.ui.geometry.Size(size.width, h),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
            )
        }
}

@Composable
private fun VerticalIndicator(pager: PagerState, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        repeat(pager.pageCount) { i ->
            val h by animateDpAsState(if (pager.currentPage == i) 18.dp else 6.dp, label = "vdot")
            Box(Modifier.size(6.dp, h).background(MaterialTheme.colorScheme.primary.copy(alpha = if (pager.currentPage == i) 0.9f else 0.35f), CircleShape))
        }
    }
}

@Composable
private fun DrawerAppCell(
    app: AppInfo,
    apps: AppsState,
    settings: LauncherSettings,
    iconSize: Dp,
    source: MenuSource,
    onLaunch: (AppKey, Rect) -> Unit,
) {
    val ui = LocalLauncherUi.current
    val drag = LocalDragController.current
    var pressed by remember { mutableStateOf(false) }
    LauncherIcon(
        icon = { AppIconImage(app, apps.overrides[app.key]?.customIconUri, it, styleOverride = apps.overrides[app.key]?.iconStyle) },
        label = if (settings.hideDrawerLabels) null else apps.label(app),
        iconSize = iconSize,
        onWallpaper = false,
        badge = LauncherHooks.newAppBadge && app.key in apps.newApps,
        pressed = pressed,
        modifier = Modifier.dragSource(
            drag = drag,
            payload = { DragPayload.NewApp(app.key) },
            onTap = { r -> onLaunch(app.key, r) },
            onLongPress = { r -> ui.menu = MenuRequest.App(app.key, r, source) },
            onDragStarted = {
                ui.menu = null
                ui.drawerTargetOpen = false // drawer slides away; drag continues onto home
            },
            onPressed = { pressed = it },
        ),
    )
}

@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, onGo: () -> Unit, modifier: Modifier) {
    TextField(
        value = query,
        onValueChange = onQuery,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.drawer_search_hint), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.action_clear)) }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ),
    )
}
