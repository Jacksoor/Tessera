package app.tessera.logic.folder

import kotlin.math.sqrt

/** Top-left of a cell inside the open folder panel, px. */
data class CellOffset(val x: Float, val y: Float)

/** How the closed folder icon previews its first apps. */
enum class FolderPreviewStyle(val label: String, val shortLabel: String = label) {
    GRID("Grid"), STACK("Stack"),
    /** The open folder's lattice arrangement in miniature (gaps included). */
    SPATIAL("Exact layout", "Exact"),
}

/** One preview icon: centre and size in a unit square (0..1). */
data class PreviewItem(val cx: Float, val cy: Float, val size: Float)

/** One app of a spatial preview: [index] into the cells passed to [FolderPreview.spatial]. */
data class PlacedPreview(val index: Int, val item: PreviewItem)

object FolderPreview {
    /** Widest/tallest window of lattice cells a spatial preview shows (icons get too small beyond). */
    const val MAX_SIDE = 4
    private const val GAP = 0.08f

    /**
     * The folder's real arrangement in miniature: the first [count] apps (innermost, in ring order)
     * keep their lattice positions relative to each other, gaps included, scaled into the unit square.
     * When they span more than [maxSide] cells, the preview crops to the [maxSide]-wide window around
     * the origin holding the most of them, then fills up with the next apps inside that window.
     *
     * [cells] are the folder's occupied cells, one per app; the result refers to them by index.
     */
    fun spatial(cells: List<Cell>, count: Int, maxSide: Int = MAX_SIDE): List<PlacedPreview> {
        if (cells.isEmpty() || count <= 0) return emptyList()
        val ranked = cells.indices.sortedWith(compareBy({ FolderLattice.rank(cells[it]) }, { it }))
        var chosen = ranked.take(count)
        val first = chosen.map { cells[it] }
        val bx0 = first.minOf { it.x }; val bx1 = first.maxOf { it.x }
        val by0 = first.minOf { it.y }; val by1 = first.maxOf { it.y }
        if (bx1 - bx0 + 1 > maxSide || by1 - by0 + 1 > maxSide) {
            // Square window of maxSide cells: most of the first apps, then the innermost of them,
            // then the most apps overall (so later apps can fill the room the outliers leave).
            fun inWindow(c: Cell, x0: Int, y0: Int) = c.x in x0 until x0 + maxSide && c.y in y0 until y0 + maxSide
            var best: Triple<Int, Int, Triple<Int, Long, Int>>? = null
            for (x0 in bx0 - maxSide + 1..bx1) for (y0 in by0 - maxSide + 1..by1) {
                val inside = first.filter { inWindow(it, x0, y0) }
                val score = Triple(inside.size, -inside.sumOf { FolderLattice.rank(it).toLong() }, cells.count { inWindow(it, x0, y0) })
                if (best == null || compareValuesBy(score, best.third, { it.first }, { it.second }, { it.third }) > 0) best = Triple(x0, y0, score)
            }
            val (x0, y0) = best!!
            chosen = ranked.filter { inWindow(cells[it], x0, y0) }.take(count)
        }
        val used = chosen.map { cells[it] }
        val minX = used.minOf { it.x }; val minY = used.minOf { it.y }
        val w = used.maxOf { it.x } - minX + 1; val h = used.maxOf { it.y } - minY + 1
        val n = maxOf(w, h)
        val size = (1f - GAP * (n + 1)) / n
        val xOff = (1f - (w * size + (w - 1) * GAP)) / 2
        val yOff = (1f - (h * size + (h - 1) * GAP)) / 2
        return chosen.map { i ->
            val c = cells[i]
            PlacedPreview(i, PreviewItem(
                cx = xOff + (c.x - minX) * (size + GAP) + size / 2,
                cy = yOff + (c.y - minY) * (size + GAP) + size / 2,
                size = size,
            ))
        }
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

    /**
     * Default Grid preview. When the whole folder fits (its bounding box is at most 3 cells wide and
     * tall, and it has no more apps than [previewCount]) it shows the real layout: every app at its
     * true relative position, gaps included, on a g×g grid (g = longer side of the bounding box) with
     * the icon size and spacing of the compact grid for g, the bounding box centred in it.
     * Otherwise it is the [compact] preview of the first apps in reading order.
     */
    fun grid(cells: List<Cell>, previewCount: Int): List<PlacedPreview> {
        if (cells.isEmpty() || previewCount <= 0) return emptyList()
        val minX = cells.minOf { it.x }; val minY = cells.minOf { it.y }
        val w = cells.maxOf { it.x } - minX + 1; val h = cells.maxOf { it.y } - minY + 1
        val g = maxOf(w, h)
        if (g > GRID_MAX_SIDE || cells.size > previewCount) return compact(cells, previewCount)
        val size = (1f - GAP * (g + 1)) / g
        val step = size + GAP
        return cells.mapIndexed { i, c ->
            PlacedPreview(i, PreviewItem(
                cx = GAP + (c.x - minX + (g - w) / 2f) * step + size / 2,
                cy = GAP + (c.y - minY + (g - h) / 2f) * step + size / 2,
                size = size,
            ))
        }
    }

    private const val GRID_MAX_SIDE = 3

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
