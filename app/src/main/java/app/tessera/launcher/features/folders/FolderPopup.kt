package app.tessera.launcher.features.folders

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.FolderSlotEntity
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.FolderPopupParams
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.ui.drag.DragPayload
import app.tessera.launcher.ui.drag.DropZone
import app.tessera.launcher.ui.drag.LocalDragController
import app.tessera.logic.folder.Cell
import app.tessera.logic.folder.FolderLattice
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/** In-popup drag state (one app at a time). */
private class FolderDrag(val slot: FolderSlotEntity, val touchOffset: Offset) {
    var finger by mutableStateOf(Offset.Zero) // root coordinates
    var hover by mutableStateOf<Cell?>(null)
    var out by mutableStateOf(false)
    /**
     * The finger moved past touch slop after the long-press: only then is it a drag (placeholders,
     * panel growth, drop ring). A long-press + release stays a menu request and changes nothing.
     */
    var moved by mutableStateOf(false)
    /** Set on an in-folder drop until the DB write lands, so the icon glides straight to its new slot. */
    var dropTo by mutableStateOf<Cell?>(null)
    fun isApp(s: FolderSlotEntity) = s.componentKey == slot.componentKey && s.userSerial == slot.userSerial && s.shortcutId == slot.shortcutId
}

/**
 * Open folder: a panel anchored on the folder icon (the point between slot 0 and 1 sits on the icon
 * centre), apps at their persisted spiral slots, desktop blurred + dimmed behind it.
 *
 * Gestures per app: tap launches; long-press + release opens the app menu; long-press + move drags it.
 * Inside the panel the app snaps to slots (empty slot → move, occupied → swap, nothing else moves).
 * Leaving the panel fades the folder out and hands the drag to the home drop target.
 */
@Composable
fun TesseraFolderPopup(p: FolderPopupParams) {
    val context = LocalContext.current
    val manager = remember { FolderManager(context.applicationContext) }
    val settings by context.graph.settings.settings.collectAsState(LauncherSettings())
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val homeDrag = LocalDragController.current
    val progress = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf<FolderDrag?>(null) }
    /** Folder centre (layer px) frozen for the duration of an in-folder drag. */
    var frozenCenter by remember { mutableStateOf<Offset?>(null) }
    var frozenScale by remember { mutableStateOf(1f) }
    /** Folder centre (layer px) after an in-folder drop: the panel stays there instead of re-snapping to the icon. */
    var settledOrigin by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(drag) { if (drag == null) frozenCenter = null }

    fun close(after: () -> Unit = {}) {
        if (closing) return
        closing = true
        scope.launch {
            progress.animateTo(0f, tween(170))
            p.dismiss()
            after()
        }
    }

    LaunchedEffect(Unit) { progress.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 420f)) }
    LaunchedEffect(Unit) { snapshotFlow { progress.value }.collect { FolderBlur.set(it.coerceIn(0f, 1f)) } }
    DisposableEffect(Unit) { onDispose { FolderBlur.set(0f); LauncherHooks.overlayDim.value = 0f } }
    BackHandler { close() }

    val density = LocalDensity.current
    val iconDp = 54.dp * settings.iconSizeScale
    val showLabels = !settings.hideAppLabels
    val cellH = FolderMetrics.cellHeight(iconDp.value, showLabels).dp
    val padding = FolderMetrics.PAD.dp
    val headerH = FolderMetrics.HEADER.dp
    // square lattice cells (legacy spiral slots, before the one-time migration, converted for display)
    val cellOf: Map<FolderSlotEntity, Cell> = remember(p.slots) {
        if (p.slots.all { FolderLattice.isLattice(it.slotIndex) }) p.slots.associateWith { FolderLattice.decode(it.slotIndex) }
        else FolderLattice.convertLegacy(p.slots.associateWith { it.slotIndex }, wasSquare = p.folder.shape == app.tessera.launcher.data.db.FolderShape.SQUARE)
    }
    val slots = p.slots.sortedBy { FolderLattice.rank(cellOf.getValue(it)) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        val px = { d: Dp -> with(density) { d.toPx() } }
        var layerOrigin by remember { mutableStateOf(Offset.Zero) }
        // columns line up with the home grid the folder sits on (its measured bounds; else estimated);
        // a grid measured while the pages swiped is shifted off screen: use it as it rests on its page
        val homeGrid = homeDrag.grids[p.homeItem.container]?.takeIf { it.bounds.width > 0f && it.cols > 0 }
        val colGrid = if (homeGrid != null) {
            FolderMetrics.columnGrid(homeGrid.bounds.left - layerOrigin.x, homeGrid.bounds.width, homeGrid.cols, iconDp.value, density.density)
                .settledIn(containerW)
        } else FolderMetrics.columnGridOnScreen(containerW, p.gridColumns, iconDp.value, density.density)
        val cellWpx = colGrid.cellW
        val cellW = with(density) { cellWpx.toDp() }
        val cellHpx = px(cellH)
        val headerPx = px(headerH)
        val padPx = px(padding)
        val margin = px(FolderMetrics.MARGIN.dp)
        // keep the panel clear of the status and navigation bars
        val insetTop = androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(density).toFloat()
        val insetBottom = androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(density).toFloat()
        val usableH = containerH - insetTop - insetBottom
        val occupied = slots.map { cellOf.getValue(it) }
        val dragging = drag?.let { it.moved && !it.out && it.dropTo == null } == true
        // While dragging, empty cells on every edge are offered as long as the whole folder, with all of
        // them shown at once, still fits the screen (same rule as automatic placement); the panel may
        // slide once, as they appear, to make room for them.
        val fc = frozenCenter
        val candidates: List<Cell> = if (dragging && fc != null) {
            val room = FolderLattice.roomOnGrid(colGrid, fc.x, fc.y - insetTop, usableH, cellHpx, padPx, headerPx, margin)
            occupied + FolderLattice.dropCandidates(occupied.toSet(), room)
        } else occupied
        // no side padding: the panel's edges are home column boundaries
        val grid = remember(candidates, cellWpx, cellHpx) { FolderLattice.layout(candidates, cellWpx, cellHpx, padPx, headerPx, padX = 0f) }
        val minW = px(200.dp)
        // While dragging the origin stays where it was: the candidates are fixed for the whole drag, so the
        // panel moves (animated, by whole columns) only when they appear and an edge column or row would
        // not fit at the frozen spot. After a drop it stays put; on opening it snaps next to the icon.
        // Too big for the screen (only after automatic growth on a smaller grid): free placement, scaled.
        val anchorPt = if (dragging && fc != null) fc else settledOrigin ?: p.anchor.center
        val fixedScale = if (dragging && fc != null) frozenScale else null
        val (panel, placed) = FolderLattice.panel(grid, colGrid, anchorPt.x, anchorPt.y - insetTop, containerW, usableH, margin, minW, fixedScale)
        val panelW = panel.width
        val extraX = placed.padLeft
        val place = placed.copy(top = placed.top + insetTop)
        // the panel is drawn unscaled at (left0, top0) and scaled around its origin point
        val left0 = place.left + panel.originX * (place.scale - 1f)
        val top0 = place.top + panel.originY * (place.scale - 1f)
        // smooth resize when the folder grows/shrinks after a drop
        val springF = spring<Float>(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
        val aLeft by animateFloatAsState(left0, springF, label = "l")
        val aTop by animateFloatAsState(top0, springF, label = "t")
        val aW by animateFloatAsState(panelW, springF, label = "w")
        val aH by animateFloatAsState(panel.height, springF, label = "h")
        val aScale by animateFloatAsState(place.scale, springF, label = "s")
        // on-screen (scaled) panel rect in root coordinates
        val sx = { x: Float -> layerOrigin.x + aLeft + panel.originX + (x - panel.originX) * aScale }
        val sy = { y: Float -> layerOrigin.y + aTop + panel.originY + (y - panel.originY) * aScale }
        val panelRoot = Rect(sx(0f), sy(0f), sx(aW), sy(aH))
        /** Root point -> unscaled panel-local point. */
        val toLocal = { r: Offset -> Offset(panel.originX + (r.x - sx(panel.originX)) / aScale, panel.originY + (r.y - sy(panel.originY)) / aScale) }

        /** Top-left (panel-local px) of a cell in the current layout. */
        fun slotTopLeft(c: Cell): Offset {
            val o = grid.cells[c] ?: return Offset(panel.originX - cellWpx, panel.originY - cellHpx / 2)
            return Offset(o.x + extraX, o.y)
        }
        val v = progress.value
        val wallpaperBlur by LauncherHooks.wallpaperBlurOn.collectAsState()
        // without wallpaper blur (below Android 12, or while Android has it turned off) the
        // background stays sharp: dim it more so the folder stands out
        val dim = (if (LauncherHooks.blurSupported && wallpaperBlur) 0.28f else 0.5f) * v.coerceIn(0f, 1f)
        SideEffect { LauncherHooks.overlayDim.value = dim } // the bar icons follow it

        Box(
            Modifier.fillMaxSize()
                .onGloballyPositioned { layerOrigin = it.positionInRoot() }
                .background(Color.Black.copy(alpha = dim))
                .pointerInput(Unit) { detectTapGestures { close() } },
        )

        Surface(
            shape = RoundedCornerShape(30.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
            // explicit: contentColorFor() cannot match the translucent container (black text in dark mode)
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 10.dp,
            modifier = Modifier
                .offset { IntOffset(aLeft.roundToInt(), aTop.roundToInt()) }
                // at its full size even when wider than the screen (a scaled-down panel): size() alone
                // would cut it to the screen width before graphicsLayer scales it
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .size(with(density) { aW.toDp() }, with(density) { aH.toDp() })
                .graphicsLayer {
                    val s = (0.35f + 0.65f * v) * aScale
                    scaleX = s; scaleY = s
                    alpha = v.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(panel.originX / aW.coerceAtLeast(1f), panel.originY / aH.coerceAtLeast(1f))
                },
        ) {
            Box(Modifier.fillMaxSize()) {
                Row(
                    Modifier.padding(start = 20.dp, end = 4.dp).size(with(density) { aW.toDp() } - 24.dp, headerH),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        p.folder.name.ifBlank { stringResource(R.string.folder_default_name) },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable { editing = true },
                    )
                    IconButton(onClick = { editing = true }) { Icon(Icons.Outlined.Tune, stringResource(R.string.folder_menu_settings)) }
                }

                // empty drop spots while dragging
                if (dragging) candidates.filter { it !in occupied }.forEach { e ->
                    val tl = slotTopLeft(e)
                    val dot = iconDp * 0.55f
                    // animate in once the drag has started
                    val appear = remember { Animatable(0f) }
                    LaunchedEffect(Unit) { appear.animateTo(1f, tween(180)) }
                    Box(
                        Modifier
                            .offset { IntOffset((tl.x + (cellWpx - px(dot)) / 2).roundToInt(), (tl.y + px(6.dp) + (px(iconDp) - px(dot)) / 2).roundToInt()) }
                            .size(dot)
                            .graphicsLayer { alpha = appear.value; val k = 0.6f + 0.4f * appear.value; scaleX = k; scaleY = k }
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), CircleShape),
                    )
                }
                // drop indicator on the hovered slot
                drag?.takeIf { it.moved && !it.out }?.hover?.let { h ->
                    val tl = slotTopLeft(h)
                    val ring = (iconDp + 10.dp)
                    Box(
                        Modifier
                            .offset { IntOffset((tl.x + (cellWpx - px(ring)) / 2).roundToInt(), (tl.y + px(1.dp)).roundToInt()) }
                            .size(ring)
                            .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), CircleShape),
                    )
                }

                slots.forEach { slot ->
                    key(slot.componentKey, slot.userSerial, slot.shortcutId) {
                        val cell = cellOf.getValue(slot)
                        val ring = FolderLattice.ring(cell)
                        val ip = ((v * 1.25f) - ring * 0.08f).coerceIn(0f, 1f)
                        val d = drag
                        val isDragged = d != null && d.isApp(slot)
                        // swap preview: the occupant of the hovered slot moves to the dragged app's slot
                        val dragCell = d?.let { cellOf[it.slot] }
                        val targetSlot = when {
                            d == null || d.out -> cell
                            isDragged -> d.dropTo ?: cell
                            cell == d.hover && d.hover != dragCell && dragCell != null -> dragCell
                            else -> cell
                        }
                        FolderItem(
                            slot = slot,
                            target = slotTopLeft(targetSlot),
                            // only while inside the panel; once out the item is hidden and home owns the drag
                            dragTopLeft = if (isDragged && d != null && !d.out && d.dropTo == null) (toLocal(d.finger - d.touchOffset) - Offset(cellWpx / 2, cellHpx / 2)).takeIf { it.isValidPx() } else null,
                            hidden = isDragged && d?.out == true,
                            enterScale = ip,
                            cellW = cellW, cellH = cellH, iconDp = iconDp, showLabels = showLabels,
                            p = p,
                            onTap = { close { manager.launchSlot(slot) } },
                            onMenu = { bounds -> p.openAppMenu(AppKey(slot.componentKey, slot.userSerial), bounds) },
                            onDragStart = { touchOffset, at ->
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                frozenCenter = Offset(place.left + panel.originX * place.scale, place.top + panel.originY * place.scale)
                                frozenScale = place.scale
                                drag = FolderDrag(slot, touchOffset).also { it.finger = at; it.hover = cell }
                            },
                            onDragMove = { at ->
                                val cur = drag ?: return@FolderItem
                                if (!at.isValidPx()) return@FolderItem
                                cur.finger = at
                                cur.moved = true // FolderItem reports moves only past touch slop
                                if (cur.out) {
                                    homeDrag.moveTo(at)
                                } else if (!panelRoot.inflate(px(16.dp)).contains(at)) {
                                    // leave the folder: fade it out and hand the drag to the home screen
                                    cur.out = true
                                    scope.launch { progress.animateTo(0f, tween(180)) }
                                    homeDrag.start(DragPayload.NewApp(AppKey(slot.componentKey, slot.userSerial)), at, cur.touchOffset)
                                } else {
                                    val center = toLocal(at - cur.touchOffset)
                                    cur.hover = candidates.minByOrNull { s ->
                                        val tl = slotTopLeft(s)
                                        hypot(center.x - (tl.x + cellWpx / 2), center.y - (tl.y + cellHpx / 2))
                                    }?.takeIf { s ->
                                        val tl = slotTopLeft(s)
                                        hypot(center.x - (tl.x + cellWpx / 2), center.y - (tl.y + cellHpx / 2)) < cellWpx * 0.75f
                                    }
                                }
                            },
                            onDragEnd = {
                                val cur = drag ?: return@FolderItem
                                if (!cur.out) {
                                    if (cur.moved) settledOrigin = Offset(place.left + panel.originX * place.scale, place.top + panel.originY * place.scale)
                                    val to = cur.hover
                                    if (to != null && to != cellOf[cur.slot]) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        cur.dropTo = to
                                        scope.launch {
                                            app.tessera.launcher.features.feedback.Feedback.action("folder ${p.folder.id}: ${cellOf[cur.slot]} → $to")
                                            manager.moveSlot(p.folder.id, cur.slot.slotIndex, FolderLattice.encode(to))
                                            kotlinx.coroutines.delay(120) // let the new slots arrive before releasing
                                            drag = null
                                        }
                                    } else {
                                        drag = null
                                    }
                                } else {
                                    val zone = homeDrag.hoverZone
                                    val target = homeDrag.hover
                                    val home = p.homeItem
                                    scope.launch {
                                        when {
                                            zone == DropZone.REMOVE -> { homeDrag.cancel(); manager.removeSlot(p.folder.id, cur.slot.slotIndex) }
                                            zone != null -> homeDrag.end() // app info / uninstall: core handles, app stays in folder
                                            target == null -> homeDrag.cancel()
                                            target.container == home.container && target.cell.x == home.cellX && target.cell.y == home.cellY ->
                                                homeDrag.cancel() // dropped back onto its own folder
                                            manager.isCellFree(target.container, target.cell.x, target.cell.y) -> {
                                                homeDrag.cancel()
                                                app.tessera.launcher.features.feedback.Feedback.action("folder ${p.folder.id}: slot ${cur.slot.slotIndex} dragged out to container ${target.container} (${target.cell.x},${target.cell.y})")
                                                manager.moveOutToHome(p.folder.id, cur.slot, target.container, target.cell.x, target.cell.y)
                                            }
                                            else -> {
                                                // occupied: let the home screen resolve it (new folder / nearest free cell)
                                                manager.removeSlot(p.folder.id, cur.slot.slotIndex)
                                                homeDrag.end()
                                            }
                                        }
                                        drag = null
                                        p.dismiss()
                                    }
                                }
                            },
                            onDragCancel = {
                                if (drag?.out == true) { homeDrag.cancel(); p.dismiss() }
                                drag = null
                            },
                        )
                    }
                }
            }
        }
    }

    if (editing) {
        FolderSettingsDialog(p.folder, manager, onDismiss = { editing = false })
    }
}

/**
 * One app in the open folder. Positioned at [target] (panel-local top-left) with a spring, or glued
 * to the finger at [dragTopLeft] while dragged.
 */
@Composable
private fun FolderItem(
    slot: FolderSlotEntity,
    target: Offset,
    dragTopLeft: Offset?,
    hidden: Boolean,
    enterScale: Float,
    cellW: Dp,
    cellH: Dp,
    iconDp: Dp,
    showLabels: Boolean,
    p: FolderPopupParams,
    onTap: () -> Unit,
    onMenu: (Rect) -> Unit,
    onDragStart: (touchOffset: Offset, at: Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val pos = remember { Animatable(target, Offset.VectorConverter) }
    val lift = remember { Animatable(1f) }
    LaunchedEffect(target, dragTopLeft == null) {
        if (!pos.value.isValidPx()) pos.snapTo(target)
        if (dragTopLeft == null && target.isValidPx()) pos.animateTo(target, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow))
    }
    LaunchedEffect(dragTopLeft) { if (dragTopLeft != null && dragTopLeft.isValidPx()) pos.snapTo(dragTopLeft) }
    LaunchedEffect(dragTopLeft != null) { lift.animateTo(if (dragTopLeft != null) 1.12f else 1f, spring(dampingRatio = 0.6f)) }

    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val cb = rememberUpdatedState(listOf(onTap, onDragEnd, onDragCancel))
    val menu = rememberUpdatedState(onMenu)
    val start = rememberUpdatedState(onDragStart)
    val move = rememberUpdatedState(onDragMove)
    val key = AppKey(slot.componentKey, slot.userSerial)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .offset { pos.value.let { if (it.isValidPx()) IntOffset(it.x.roundToInt(), it.y.roundToInt()) else IntOffset(target.x.safeRound(), target.y.safeRound()) } }
            .size(cellW, cellH)
            .graphicsLayer {
                // a dragged-out item stays at scale 1 (alpha 0): its pointer stream still drives the home
                // drag, and a 0 scale (panel fading out) maps touches to Infinity/NaN — the 0.1.35 crash
                val s = if (hidden) 1f else (enterScale * lift.value).coerceAtLeast(0.01f)
                scaleX = s; scaleY = s
                alpha = if (hidden) 0f else enterScale
            }
            .onGloballyPositioned { coords = it }
            .pointerInput(slot.slotIndex, slot.componentKey) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val slop = viewConfiguration.touchSlop
                    // phase 1: tap, cancel (scroll/move) or long-press
                    var result = 0 // 0 = long press, 1 = up (tap), 2 = moved before long press
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val c = awaitPointerEvent().changes.first { it.id == down.id }
                            if (!c.pressed) { result = 1; break }
                            if ((c.position - down.position).getDistance() > slop) { result = 2; break }
                        }
                    }
                    when (result) {
                        1 -> { cb.value[0](); return@awaitEachGesture }
                        2 -> return@awaitEachGesture
                    }
                    val lc = coords ?: return@awaitEachGesture
                    val rootDown = lc.localToRoot(down.position)
                    val center = lc.localToRoot(Offset(size.width / 2f, size.height / 2f))
                    start.value(rootDown - center, rootDown)
                    var moved = false
                    var finger = rootDown // root coordinates
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) {
                            c.consume()
                            if (moved) cb.value[1]() else { cb.value[2](); menu.value(lc.boundsInRoot()) }
                            return@awaitEachGesture
                        }
                        // absolute root position from the item's live coordinates (the item itself moves, so
                        // summing local deltas drifts); skip non-finite points (crash: NaN offset in 0.1.35)
                        val root = if (lc.isAttached && c.position.isValidPx()) lc.localToRoot(c.position) else null
                        if (root != null && root.isValidPx()) finger = root
                        c.consume()
                        if ((finger - rootDown).getDistance() > slop) moved = true
                        if (moved) move.value(finger)
                    }
                    cb.value[2]()
                }
            }
            .padding(top = 6.dp),
    ) {
        p.appIcon(key, iconDp.value)
        if (showLabels) {
            Text(
                p.appLabel(key), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
            )
        }
    }
}

/** Finite, specified offset (Offset.Unspecified is NaN; rounding NaN throws). */
private fun Offset.isValidPx() = isSpecified && x.isFinite() && y.isFinite()
private fun Float.safeRound() = if (isFinite()) roundToInt() else 0

/** Drives core's home blur (RenderEffect on pager + dock, window blur for the wallpaper). */
object FolderBlur {
    fun set(v: Float) {
        app.tessera.launcher.hooks.LauncherHooks.homeBlur.value = v
    }
}
