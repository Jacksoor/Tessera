package app.tessera.launcher.pin

import app.tessera.launcher.data.db.ScreenEntity
import app.tessera.launcher.data.db.TesseraDatabase
import app.tessera.launcher.ui.grid.CellRect

/** Finds room for a new item outside the home UI (pin requests, background adds). */
class HomePlacement(private val db: TesseraDatabase) {
    /**
     * First free cell (row-major) on [preferredScreen], then on the following screens, then the
     * earlier ones; if all are full a new screen is appended. Spans shrink to fit small grids.
     */
    suspend fun firstFree(preferredScreen: Long?, spanX: Int, spanY: Int): Pair<Long, CellRect> {
        val screens = db.screens().getAll()
        val start = screens.indexOfFirst { it.id == preferredScreen }.coerceAtLeast(0)
        val order = screens.drop(start) + screens.take(start)
        for (s in order) find(s, spanX, spanY)?.let { return s.id to it }
        val last = screens.maxOfOrNull { it.position } ?: -1
        val template = screens.firstOrNull()
        val id = db.screens().insert(ScreenEntity(position = last + 1, rows = template?.rows ?: 6, cols = template?.cols ?: 4))
        val s = db.screens().get(id)!!
        return id to (find(s, spanX, spanY) ?: CellRect(0, 0, spanX.coerceAtMost(s.cols), spanY.coerceAtMost(s.rows)))
    }

    private suspend fun find(s: ScreenEntity, spanX: Int, spanY: Int): CellRect? {
        val sx = spanX.coerceAtMost(s.cols); val sy = spanY.coerceAtMost(s.rows)
        val taken = db.homeItems().getContainer(s.id).map { CellRect(it.cellX, it.cellY, it.spanX, it.spanY) }
        for (y in 0..s.rows - sy) for (x in 0..s.cols - sx) {
            val c = CellRect(x, y, sx, sy)
            if (taken.none { it.overlaps(c) }) return c
        }
        return null
    }
}
