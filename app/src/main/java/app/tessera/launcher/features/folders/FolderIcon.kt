package app.tessera.launcher.features.folders

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.FolderEntity
import app.tessera.logic.folder.Cell
import app.tessera.logic.folder.FolderLattice
import app.tessera.launcher.hooks.FolderIconParams
import app.tessera.logic.folder.FolderPreview
import app.tessera.logic.folder.FolderPreviewStyle
import app.tessera.logic.folder.PlacedPreview

/** The Exact preview's chosen window (its top-left lattice cell), or null for automatic. */
val FolderEntity.previewWindow: Cell?
    get() = if (previewWindowX != null && previewWindowY != null) Cell(previewWindowX, previewWindowY) else null

/** Side of the square preview size for a stored [FolderEntity.previewCount]: 1, 2 or 3 (a count that isn't a square rounds up). */
fun previewSideOf(previewCount: Int): Int = when {
    previewCount <= 1 -> 1
    previewCount <= 4 -> 2
    else -> 3
}

/** Folder icon background (arrangements are square-only now; the icon stays round like app icons). */
fun folderBackgroundShape(): Shape = CircleShape

/** Closed folder icon: tinted container with a preview of the first apps (innermost first). */
@Composable
fun TesseraFolderIcon(p: FolderIconParams) {
    val style = previewStyleOf(p.folder.previewLayout)
    val count = p.folder.previewCount.coerceIn(1, 9).coerceAtMost(p.slots.size.coerceAtLeast(1))
    // first apps = innermost cells in ring order (legacy slot indices sort before lattice cells)
    val slots = remember(p.slots) {
        p.slots.sortedWith(compareBy({ FolderLattice.isLattice(it.slotIndex) }, { if (FolderLattice.isLattice(it.slotIndex)) FolderLattice.rank(FolderLattice.decode(it.slotIndex)) else it.slotIndex }))
    }
    // Grid: compact centred grid, filled in the open folder's reading order (row, then column).
    // Exact layout: the lattice arrangement in miniature (a window of it for larger folders: the one
    // the user picked in the folder settings, else the automatic one). Stack,
    // and folders still on legacy slots, keep the fixed layouts in slot order.
    val lattice = p.slots.isNotEmpty() && p.slots.all { FolderLattice.isLattice(it.slotIndex) }
    val n = p.folder.previewCount.coerceIn(1, 9)
    val window = p.folder.previewWindow
    val placed = remember(style, count, n, window, slots, lattice) {
        val cells = if (lattice) slots.map { FolderLattice.decode(it.slotIndex) } else emptyList()
        if (lattice && style == FolderPreviewStyle.SPATIAL) FolderPreview.spatial(cells, n, window = window)
        else if (lattice && style == FolderPreviewStyle.GRID) FolderPreview.grid(cells, n)
        else FolderPreview.layout(style, count).mapIndexed { i, it -> PlacedPreview(i, it) }
    }
    val size = p.iconSizeDp
    Box(
        Modifier
            .size(size.dp)
            .clip(folderBackgroundShape())
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)),
    ) {
        // inner area: 80% of icon, centred
        val inner = size * 0.8f
        val pad = size * 0.1f
        val drawOrder = if (style == FolderPreviewStyle.STACK) placed.indices.reversed() else placed.indices
        for (i in drawOrder) {
            val slot = slots.getOrNull(placed[i].index) ?: continue
            val it = placed[i].item
            val s = it.size * inner
            Box(Modifier.offset((pad + it.cx * inner - s / 2).dp, (pad + it.cy * inner - s / 2).dp)) {
                p.appIcon(AppKey(slot.componentKey, slot.userSerial), s)
            }
        }
    }
}
