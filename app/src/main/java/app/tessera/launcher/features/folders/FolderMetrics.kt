package app.tessera.launcher.features.folders

import app.tessera.logic.folder.ColumnGrid

/**
 * Open-folder geometry in dp, shared by the popup and the room estimate in [FolderManager], so
 * automatic placement and manual drops see the same cells.
 *
 * Horizontally the folder lines up with the home grid it sits on (its page, or the dock): cells are
 * the grid's columns (split on wide screens), the panel has no side padding, so its edges are column
 * boundaries and a full-width folder covers the home grid exactly.
 */
internal object FolderMetrics {
    /** Panel padding above and below the cells. */
    const val PAD = 14f
    const val HEADER = 48f
    /** Screen margin above and below the panel. */
    const val MARGIN = 12f
    /** Side padding of home pages and the dock (Home.kt): where the home grid's columns start. */
    const val HOME_EDGE = 8f

    /**
     * Home grid columns from the grid's real bounds ([left], [width] in any unit), or across a screen
     * of [width] with the home pages' side padding when the grid isn't measured. A column holds one
     * cell, or a few on wide screens (cells stay between icon + 10 and icon + 36).
     */
    fun columnGrid(left: Float, width: Float, columns: Int, icon: Float, density: Float = 1f): ColumnGrid =
        ColumnGrid.of(left, width, columns, minCellW = (icon + 10f) * density, maxCellW = (icon + 36f) * density)

    /** Home grid estimate across a screen [screenW] px wide. */
    fun columnGridOnScreen(screenW: Float, columns: Int, icon: Float, density: Float): ColumnGrid =
        columnGrid(HOME_EDGE * density, screenW - 2 * HOME_EDGE * density, columns, icon, density)

    /** Cell height: unchanged (icon plus label), not synced with home rows, which are much taller. */
    fun cellHeight(icon: Float, showLabels: Boolean): Float = icon + if (showLabels) 30f else 14f
}
