package app.tessera.logic.folder

import kotlin.math.sqrt

/** Top-left of a cell inside the open folder panel, px. */
data class CellOffset(val x: Float, val y: Float)

/** How the closed folder icon previews its first apps. */
enum class FolderPreviewStyle {
    GRID, STACK,
    /** The open folder's lattice arrangement in miniature (gaps included). */
    SPATIAL,
}

/** One preview icon: centre and size in a unit square (0..1). */
data class PreviewItem(val cx: Float, val cy: Float, val size: Float)

/** A window of [w]×[h] lattice cells with its top-left cell at ([x0], [y0]). */
data class PreviewWindow(val x0: Int, val y0: Int, val w: Int, val h: Int) {
    operator fun contains(c: Cell): Boolean = c.x in x0 until x0 + w && c.y in y0 until y0 + h
}

/** One app of a spatial preview: [index] into the cells passed to [FolderPreview.spatial]. */
data class PlacedPreview(val index: Int, val item: PreviewItem)

object FolderPreview {
    /** Widest/tallest window of lattice cells a spatial preview shows (icons get too small beyond). */
    const val MAX_SIDE = 4
    private const val GAP = 0.08f

    /**
     * Exact layout: the folder's real arrangement in miniature, gaps included.
     *
     * 1. A folder of at most [count] apps that fits in [maxSide]×[maxSide] cells is shown whole, at true
     *    positions, centred.
     * 2. Otherwise the preview is a window onto the folder ([spatialWindow]): a window of [gridSize] of
     *    [count] cells (3×3 for 5–9 apps), the one at [window] (its top-left cell) when given and holding
     *    an app, else the automatic one. Its apps (at most [count], innermost first) are shown at their
     *    true positions inside the window, empty cells included.
     *
     * [cells] are the folder's occupied cells, one per app; the result refers to them by index.
     */
    fun spatial(cells: List<Cell>, count: Int, maxSide: Int = MAX_SIDE, window: Cell? = null): List<PlacedPreview> {
        if (cells.isEmpty() || count <= 0) return emptyList()
        val win = spatialWindow(cells, count, window, maxSide)
        if (win == null) {
            val minX = cells.minOf { it.x }; val minY = cells.minOf { it.y }
            val w = cells.maxOf { it.x } - minX + 1; val h = cells.maxOf { it.y } - minY + 1
            return place(cells.indices.toList(), cells, minX, minY, w, h)
        }
        val chosen = cells.indices
            .filter { cells[it] in win }
            .sortedWith(compareBy({ FolderLattice.rank(cells[it]) }, { it }))
            .take(count)
        return place(chosen, cells, win.x0, win.y0, win.w, win.h)
    }

    /** True if the Exact preview shows the whole folder (no window): at most [count] apps within [maxSide]×[maxSide]. */
    fun spatialShowsWhole(cells: List<Cell>, count: Int, maxSide: Int = MAX_SIDE): Boolean {
        if (cells.isEmpty()) return true
        val w = cells.maxOf { it.x } - cells.minOf { it.x } + 1
        val h = cells.maxOf { it.y } - cells.minOf { it.y } + 1
        return cells.size <= count && w <= maxSide && h <= maxSide
    }

    /**
     * The window the Exact preview shows, or null when it shows the whole folder ([spatialShowsWhole]).
     * Its size is [gridSize] of [count] (at most [maxSide] a side).
     *
     * - A [fixed] top-left cell (the user's choice) is used as long as its window holds an app; an empty
     *   one (apps moved or removed since) falls back to the automatic window.
     * - Automatic: the window holding the most apps wins, then the one holding more of the origin pair,
     *   then the one centred nearest the origin, then the innermost (ring order), then the
     *   topmost-leftmost.
     */
    fun spatialWindow(cells: List<Cell>, count: Int, fixed: Cell? = null, maxSide: Int = MAX_SIDE): PreviewWindow? {
        if (cells.isEmpty() || count <= 0 || spatialShowsWhole(cells, count, maxSide)) return null
        val (gw, gh) = gridSize(count)
        val winW = minOf(gw, maxSide); val winH = minOf(gh, maxSide)
        if (fixed != null) {
            val f = PreviewWindow(fixed.x, fixed.y, winW, winH)
            if (cells.any { it in f }) return f
        }
        val minX = cells.minOf { it.x }; val minY = cells.minOf { it.y }
        val maxX = cells.maxOf { it.x }; val maxY = cells.maxOf { it.y }
        val origin = listOf(Cell(0, 0), Cell(1, 0))
        class Window(val win: PreviewWindow, val apps: Int, val origins: Int, val dist: Double, val rank: Long)
        var best: Window? = null
        for (x0 in minX - winW + 1..maxX) for (y0 in minY - winH + 1..maxY) {
            val win = PreviewWindow(x0, y0, winW, winH)
            val held = cells.filter { it in win }
            if (held.isEmpty()) continue
            val dx = x0 + (winW - 1) / 2.0 - 0.5; val dy = y0 + (winH - 1) / 2.0
            val cand = Window(win, held.size, origin.count { it in win }, dx * dx + dy * dy, held.sumOf { FolderLattice.rank(it).toLong() })
            val b = best
            if (b == null || compareValuesBy(cand, b, { -it.apps }, { -it.origins }, { it.dist }, { it.rank }, { it.win.y0 }, { it.win.x0 }) < 0) best = cand
        }
        return best!!.win
    }

    /**
     * Compact preview: the first [count] apps in the open folder's reading order (lattice row, then
     * column) in a centred grid, so the preview shows exactly the folder's top-left apps in order.
     * The result refers to [cells] by index.
     */
    fun compact(cells: List<Cell>, count: Int): List<PlacedPreview> {
        if (cells.isEmpty() || count <= 0) return emptyList()
        val reading = cells.indices.sortedWith(compareBy({ cells[it].y }, { cells[it].x }, { it })).take(count)
        val items = grid(reading.size)
        return reading.mapIndexed { i, idx -> PlacedPreview(idx, items[i]) }
    }

    /** Columns × rows of the Grid preview for [previewCount] apps: 1 → 1×1, 2 → 2×1, 3–4 → 2×2, 5–9 → 3×3. */
    fun gridSize(previewCount: Int): Pair<Int, Int> = when {
        previewCount <= 1 -> 1 to 1
        previewCount == 2 -> 2 to 1
        previewCount <= 4 -> 2 to 2
        else -> 3 to 3
    }

    /**
     * Default Grid preview: a window onto the folder's real lattice, at true positions.
     *
     * 1. The preview grid is [gridSize] of [previewCount] (cols × rows).
     * 2. If the whole folder fits in that grid (and has at most [previewCount] apps) it is shown at its
     *    true positions, centred, every gap kept.
     * 3. Otherwise every window of the grid's size that contains the folder's origin cells (0,0) and
     *    (1,0) (one of them for a 1×1 grid) and has no empty cell is a candidate. The one centred on the
     *    origin wins, then the one whose cells rank lowest in ring order, then the topmost-leftmost.
     *    Exactly its apps are shown at their true positions.
     * 4. With no full window there is no clear grid: the [compact] preview of the first apps in reading order.
     *
     * The result refers to [cells] by index.
     */
    fun grid(cells: List<Cell>, previewCount: Int): List<PlacedPreview> {
        if (cells.isEmpty() || previewCount <= 0) return emptyList()
        val (winW, winH) = gridSize(previewCount)
        val minX = cells.minOf { it.x }; val minY = cells.minOf { it.y }
        val w = cells.maxOf { it.x } - minX + 1; val h = cells.maxOf { it.y } - minY + 1
        if (w <= winW && h <= winH && cells.size <= previewCount) {
            return place(cells.indices.toList(), cells, minX, minY, w, h)
        }
        val byCell = HashMap<Cell, Int>()
        cells.forEachIndexed { i, c -> byCell.putIfAbsent(c, i) }
        val origin = listOf(Cell(0, 0), Cell(1, 0))
        class Window(val x0: Int, val y0: Int, val origins: Int, val dist: Double, val rank: Long)
        var best: Window? = null
        for (x0 in -winW + 1..1) for (y0 in -winH + 1..0) {
            val inside = origin.count { it.x in x0 until x0 + winW && it.y in y0 until y0 + winH }
            if (inside < minOf(2, winW)) continue // the window holds the whole origin pair, or the one cell a 1-wide window can
            val wc = (0 until winW).flatMap { dx -> (0 until winH).map { dy -> Cell(x0 + dx, y0 + dy) } }
            if (wc.any { it !in byCell }) continue
            val dx = x0 + (winW - 1) / 2.0 - 0.5; val dy = y0 + (winH - 1) / 2.0
            val cand = Window(x0, y0, inside, dx * dx + dy * dy, wc.sumOf { FolderLattice.rank(it).toLong() })
            val b = best
            val better = b == null || compareValuesBy(cand, b, { -it.origins }, { it.dist }, { it.rank }, { it.y0 }, { it.x0 }) < 0
            if (better) best = cand
        }
        val win = best ?: return compact(cells, previewCount)
        val chosen = (0 until winH).flatMap { dy -> (0 until winW).map { dx -> byCell.getValue(Cell(win.x0 + dx, win.y0 + dy)) } }
        return place(chosen, cells, win.x0, win.y0, winW, winH)
    }

    /** [chosen] cells laid out at true positions inside their [w]×[h] box at ([minX],[minY]), on a g×g grid, centred. */
    private fun place(chosen: List<Int>, cells: List<Cell>, minX: Int, minY: Int, w: Int, h: Int): List<PlacedPreview> {
        val g = maxOf(w, h)
        val size = (1f - GAP * (g + 1)) / g
        val step = size + GAP
        return chosen.map { i ->
            val c = cells[i]
            PlacedPreview(i, PreviewItem(
                cx = GAP + (c.x - minX + (g - w) / 2f) * step + size / 2,
                cy = GAP + (c.y - minY + (g - h) / 2f) * step + size / 2,
                size = size,
            ))
        }
    }

    /** Preview positions for the first [count] apps (in the folder's ring order). */
    fun layout(style: FolderPreviewStyle, count: Int): List<PreviewItem> {
        if (count <= 0) return emptyList()
        return when (style) {
            FolderPreviewStyle.GRID, FolderPreviewStyle.SPATIAL -> grid(count)
            FolderPreviewStyle.STACK -> stack(count)
        }
    }

    private fun grid(count: Int): List<PreviewItem> {
        val n = when {
            count == 1 -> 1
            count <= 4 -> 2
            else -> kotlin.math.ceil(sqrt(count.toDouble())).toInt()
        }
        val gap = 0.08f
        val size = (1f - gap * (n + 1)) / n
        val rows = (count + n - 1) / n
        val yOff = (1f - (rows * size + (rows - 1) * gap)) / 2 - gap
        return (0 until count).map { i ->
            val r = i / n
            val c = i % n
            // the block is centred as a whole; a short last row stays left-aligned (reading order)
            val inRow = minOf(n, count)
            val xOff = (1f - (inRow * size + (inRow - 1) * gap)) / 2 - gap
            PreviewItem(
                cx = xOff + gap + c * (size + gap) + size / 2,
                cy = yOff + gap + r * (size + gap) + size / 2,
                size = size,
            )
        }
    }

    private fun stack(count: Int): List<PreviewItem> {
        val size = 0.62f
        val step = if (count == 1) 0f else 0.2f / (count - 1)
        // index 0 = first app, front-most: callers draw the list in reverse so it ends on top
        return (0 until count).map { i ->
            val k = count - 1 - i
            PreviewItem(0.4f + k * step, 0.4f + k * step, size)
        }
    }
}
