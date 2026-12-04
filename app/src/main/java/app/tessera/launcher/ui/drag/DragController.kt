package app.tessera.launcher.ui.drag

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.ui.grid.CellRect
import app.tessera.launcher.ui.grid.GridGeometry

sealed interface DragPayload {
    /** Span of the dragged thing. */
    val spanX: Int get() = 1
    val spanY: Int get() = 1

    /** An app from the drawer / search (not yet on home). */
    data class NewApp(val key: AppKey) : DragPayload

    /** An existing home/dock item (app, folder, widget, shortcut). */
    data class Existing(val item: HomeItemEntity, val key: AppKey?) : DragPayload {
        override val spanX get() = item.spanX
        override val spanY get() = item.spanY
    }
}

data class DropTarget(val container: Long, val cell: CellRect)

enum class DropZone { REMOVE, APP_INFO, UNINSTALL }

/**
 * Global drag & drop state. Draggers update [position] in root coordinates; drop surfaces
 * register their [GridGeometry]; the home screen resolves the drop.
 */
@Stable
class DragController {
    var payload by mutableStateOf<DragPayload?>(null)
        private set
    var position by mutableStateOf(Offset.Zero)
        private set
    /** Offset of the touch point from the dragged view's center, so the icon doesn't jump. */
    var touchOffset by mutableStateOf(Offset.Zero)
        private set
    val isDragging get() = payload != null

    /** Grids that accept drops, keyed by container id. */
    val grids = mutableStateMapOf<Long, GridGeometry>()
    val zones = mutableStateMapOf<DropZone, Rect>()

    var hover by mutableStateOf<DropTarget?>(null)
        private set
    var hoverZone by mutableStateOf<DropZone?>(null)
        private set

    /** Invoked with the final drop target (or zone) when the finger lifts. */
    var onDrop: ((DragPayload, DropTarget?, DropZone?, Offset) -> Unit)? = null
    /** Listeners e.g. for edge paging. */
    var onMove: ((Offset) -> Unit)? = null

    /** Optional snapshot drawn instead of an icon (e.g. a widget), at its natural size. */
    var ghost by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
        private set

    fun start(payload: DragPayload, at: Offset, touchOffset: Offset = Offset.Zero, ghost: androidx.compose.ui.graphics.ImageBitmap? = null) {
        this.ghost = ghost
        this.payload = payload
        this.touchOffset = touchOffset
        position = at
        recompute()
    }

    fun moveTo(at: Offset) {
        if (payload == null) return
        position = at
        recompute()
        onMove?.invoke(at)
    }

    fun end() {
        val p = payload ?: return
        val target = hover
        val zone = hoverZone
        payload = null
        hover = null
        hoverZone = null
        ghost = null
        onDrop?.invoke(p, target, zone, position)
    }

    fun cancel() {
        payload = null; hover = null; hoverZone = null; ghost = null
    }

    fun recompute() {
        val p = payload ?: return
        hoverZone = zones.entries.firstOrNull { it.value.contains(position) }?.key
        if (hoverZone != null) { hover = null; return }
        val center = position - touchOffset
        hover = grids.entries.firstNotNullOfOrNull { (container, g) ->
            g.cellAt(center, p.spanX.coerceAtMost(g.cols), p.spanY.coerceAtMost(g.rows))?.let { DropTarget(container, it) }
        }
    }
}

val LocalDragController = staticCompositionLocalOf { DragController() }
