package app.tessera.launcher.features.folders

import app.tessera.launcher.R
import android.content.Context
import android.content.pm.LauncherApps
import androidx.room.withTransaction
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.FolderEntity
import app.tessera.launcher.data.db.FolderShape
import app.tessera.launcher.data.db.FolderSlotEntity
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.data.db.ItemType
import app.tessera.launcher.graph
import app.tessera.logic.folder.FolderPreviewStyle
import app.tessera.logic.folder.Cell
import app.tessera.logic.folder.FolderLattice
import app.tessera.logic.folder.FolderSlots
import app.tessera.logic.folder.FolderTidy
import app.tessera.logic.folder.Room
import kotlinx.coroutines.flow.first


fun previewStyleOf(id: String): FolderPreviewStyle =
    runCatching { FolderPreviewStyle.valueOf(id.uppercase()) }.getOrDefault(FolderPreviewStyle.GRID)

/**
 * Folder operations on square lattice cells ([FolderLattice], encoded in `slotIndex`): adding takes the
 * next free cell toward the sides with room and never moves
 * existing apps; removing leaves a gap that the next added app fills.
 */
class FolderManager(private val context: Context) {
    private val db get() = context.graph.db

    /** App [dropped] was dropped on the home app [target]: replace [target] by a new folder with both. */
    suspend fun createFolder(target: HomeItemEntity, dropped: AppKey, draggedItem: HomeItemEntity?, name: String = context.getString(R.string.folder_default_name)): Long =
        db.withTransaction {
            val targetKey = target.componentKey ?: error("target has no component")
            val id = db.folders().insert(FolderEntity(name = name, shape = defaultShape()))
            db.folders().upsertSlots(
                listOf(
                    FolderSlotEntity(id, FolderLattice.encode(Cell(0, 0)), target.type.slotType(), targetKey, target.userSerial, target.shortcutId),
                    FolderSlotEntity(id, FolderLattice.encode(Cell(1, 0)), draggedItem?.type?.slotType() ?: ItemType.APP, dropped.componentKey, dropped.userSerial, draggedItem?.shortcutId),
                ),
            )
            db.homeItems().update(
                target.copy(type = ItemType.FOLDER, folderId = id, componentKey = null, shortcutId = null, shortcutPackage = null, label = name),
            )
            draggedItem?.takeIf { it.id != target.id }?.let { db.homeItems().delete(it) }
            id
        }

    /** Adds [key] at the next free slot. Returns the slot, or the existing slot if already inside. */
    suspend fun addToFolder(folderId: Long, key: AppKey, draggedItem: HomeItemEntity? = null): Int {
        val room = roomFor(folderId)
        return addToFolderIn(folderId, key, draggedItem, room)
    }

    private suspend fun addToFolderIn(folderId: Long, key: AppKey, draggedItem: HomeItemEntity?, room: Room): Int = db.withTransaction {
        val slots = db.folders().getSlots(folderId)
        val existing = slots.firstOrNull { it.componentKey == key.componentKey && it.userSerial == key.userSerial && it.shortcutId == draggedItem?.shortcutId }
        val occupied = slots.filter { FolderLattice.isLattice(it.slotIndex) }.map { FolderLattice.decode(it.slotIndex) }.toSet()
        val slot = existing?.slotIndex ?: FolderLattice.encode(FolderLattice.nextCell(occupied, room)).also {
            db.folders().upsertSlot(
                FolderSlotEntity(folderId, it, draggedItem?.type?.slotType() ?: ItemType.APP, key.componentKey, key.userSerial, draggedItem?.shortcutId),
            )
        }
        draggedItem?.let { db.homeItems().delete(it) }
        slot
    }

    /**
     * Removes the app in [slotIndex]. When one app is left, the folder turns back into that single
     * app in the folder's cell; an empty folder is deleted.
     */
    suspend fun removeSlot(folderId: Long, slotIndex: Int) = db.withTransaction {
        db.folders().deleteSlot(folderId, slotIndex)
        val left = db.folders().getSlots(folderId)
        when (left.size) {
            0 -> deleteFolder(folderId)
            1 -> collapse(folderId, left.single())
        }
    }

    /**
     * Every folder left with a single app turns back into that app in the folder's cell, whatever
     * removed the others (an uninstall's cleanup, an app disabled, an import). Returns how many.
     */
    suspend fun collapseSingles(): Int {
        val singles = db.folders().observeAllSlots().first().groupBy { it.folderId }.filterValues { it.size == 1 }.keys
        var n = 0
        for (id in singles) db.withTransaction {
            val left = db.folders().getSlots(id) // re-check inside the transaction
            if (left.size == 1) { collapse(id, left.single()); n++ }
        }
        return n
    }

    /** Replaces the folder's home item by its last app (same container and cell) and deletes the folder. */
    private suspend fun collapse(folderId: Long, last: FolderSlotEntity) {
        db.homeItems().getAllFolderItems(folderId).forEach { item ->
            db.homeItems().update(
                item.copy(
                    type = if (last.type == ItemType.SHORTCUT) ItemType.SHORTCUT else ItemType.APP,
                    folderId = null, componentKey = last.componentKey, userSerial = last.userSerial,
                    shortcutId = last.shortcutId, shortcutPackage = last.shortcutId?.let { last.componentKey.substringBefore('/') },
                    label = null,
                ),
            )
        }
        db.folders().delete(folderId)
    }

    /** True if no home item covers [container]/[cellX],[cellY]. */
    suspend fun isCellFree(container: Long, cellX: Int, cellY: Int): Boolean =
        db.homeItems().getContainer(container).none { cellX in it.cellX until it.cellX + it.spanX && cellY in it.cellY until it.cellY + it.spanY }

    /** Removes the slot and puts the app on the home screen at [container]/[cellX],[cellY]. */
    suspend fun moveOutToHome(folderId: Long, slot: FolderSlotEntity, container: Long, cellX: Int, cellY: Int) = db.withTransaction {
        db.homeItems().insert(
            HomeItemEntity(container = container, type = if (slot.type == ItemType.SHORTCUT) ItemType.SHORTCUT else ItemType.APP,
                cellX = cellX, cellY = cellY, componentKey = slot.componentKey, userSerial = slot.userSerial,
                shortcutId = slot.shortcutId, shortcutPackage = slot.shortcutId?.let { slot.componentKey.substringBefore('/') }),
        )
        removeSlot(folderId, slot.slotIndex)
    }

    /** Explicit user move inside the folder (swaps if occupied). */
    suspend fun moveSlot(folderId: Long, from: Int, to: Int) = db.withTransaction {
        val slots = db.folders().getSlots(folderId)
        val map = slots.associateBy { it.slotIndex }
        val moved = FolderSlots.move(map.mapKeys { it.value }.mapValues { it.value.slotIndex }, map[from] ?: return@withTransaction, to)
        slots.forEach { db.folders().deleteSlot(folderId, it.slotIndex) }
        db.folders().upsertSlots(moved.map { (e, s) -> e.copy(slotIndex = s) })
    }

    /**
     * "Tidy up" (explicit request only): close gaps with the fewest moves, keeping the arrangement the
     * user made ([FolderTidy]). Only the apps that move are rewritten.
     */
    suspend fun compact(folderId: Long) {
        val room = roomFor(folderId)
        db.withTransaction {
            val slots = db.folders().getSlots(folderId)
            val cells = slots.filter { FolderLattice.isLattice(it.slotIndex) }.associateWith { FolderLattice.decode(it.slotIndex) }
            val placed = LinkedHashMap(cells + FolderTidy.tidy(cells, room))
            // legacy spiral slots (normally converted at start-up already) take the next free cells
            slots.filterNot { FolderLattice.isLattice(it.slotIndex) }.sortedBy { it.slotIndex }
                .forEach { placed[it] = FolderLattice.nextCell(placed.values.toSet(), room) }
            val changed = slots.filter { FolderLattice.encode(placed.getValue(it)) != it.slotIndex }
            if (changed.isEmpty()) return@withTransaction
            changed.forEach { db.folders().deleteSlot(folderId, it.slotIndex) }
            db.folders().upsertSlots(changed.map { it.copy(slotIndex = FolderLattice.encode(placed.getValue(it))) })
        }
    }

    /**
     * Room for growth around the folder's icon, estimated from its home/dock position when no popup is
     * open (the open popup computes it from the real anchor). Same cell metrics as the popup.
     */
    suspend fun roomFor(folderId: Long): Room {
        val item = db.homeItems().getAllFolderItems(folderId).firstOrNull() ?: return Room.UNLIMITED
        val screen = if (item.container == HomeItemEntity.CONTAINER_DOCK) null else db.screens().get(item.container)
        return roomAt(item.container == HomeItemEntity.CONTAINER_DOCK, item.cellX, item.cellY, screen?.cols, screen?.rows)
    }

    /** Room estimate for a folder icon at a home cell (or dock position) on a grid of [cols]×[rows]. */
    suspend fun roomAt(inDock: Boolean, cellX: Int, cellY: Int, cols: Int?, rows: Int?): Room {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val w = dm.widthPixels.toFloat()
        // usable height without status bar (~32dp) and navigation bar (~48dp); anchors measured from below the status bar
        val h = dm.heightPixels.toFloat() - 80f * d
        val s = context.graph.settings.settings.first()
        val icon = 54f * s.iconSizeScale
        val c = if (inDock) s.dockColumns.coerceAtLeast(1) else cols ?: s.defaultHomeCols
        // lined up with the home grid, like the open folder (FolderMetrics)
        val grid = FolderMetrics.columnGridOnScreen(w, c, icon, d)
        val cellW = grid.cellW
        val cellH = FolderMetrics.cellHeight(icon, !s.hideAppLabels) * d
        val (ax, ay) = if (inDock) {
            grid.left + (cellX + 0.5f) * grid.colW to h - 40f * d
        } else {
            val r = rows ?: s.defaultHomeRows
            val top = 16f * d
            val bottom = h - 120f * d
            grid.left + (cellX + 0.5f) * grid.colW to top + (cellY + 0.5f) / r * (bottom - top)
        }
        return FolderLattice.room(ax, ay, w, h, cellW, cellH, FolderMetrics.PAD * d, FolderMetrics.HEADER * d, FolderMetrics.MARGIN * d,
            padX = 0f, marginX = grid.left).copy(cols = grid.cells)
    }

    /**
     * One-time conversion of circle/hexagon/old-square spiral slots to square lattice cells (keeps
     * each app's order; old square positions exactly). Idempotent: only legacy slots are touched;
     * stamped with [MIGRATION_KEY] once done.
     */
    suspend fun migrateToSquare() {
        val settings = context.graph.settings
        if (settings.raw.first()[MIGRATION_KEY] == "done") return
        val folders = db.folders().observeAll().first()
        for (f in folders) {
            db.withTransaction {
                val slots = db.folders().getSlots(f.id)
                if (slots.any { !FolderLattice.isLattice(it.slotIndex) }) {
                    val cells = FolderLattice.convertLegacy(slots.associateWith { it.slotIndex }, wasSquare = f.shape == FolderShape.SQUARE)
                    slots.forEach { db.folders().deleteSlot(f.id, it.slotIndex) }
                    db.folders().upsertSlots(slots.map { it.copy(slotIndex = FolderLattice.encode(cells.getValue(it))) })
                }
                if (f.shape != FolderShape.SQUARE) db.folders().update(f.copy(shape = FolderShape.SQUARE))
            }
        }
        settings.set(MIGRATION_KEY, "done")
    }

    suspend fun deleteFolder(folderId: Long) {
        val items = db.homeItems().getAllFolderItems(folderId)
        items.forEach { db.homeItems().delete(it) }
        db.folders().delete(folderId)
    }

    suspend fun update(folder: FolderEntity) {
        db.folders().update(folder)
        // keep home item label in sync for label rendering
        db.homeItems().getAllFolderItems(folder.id).forEach { db.homeItems().update(it.copy(label = folder.name)) }
    }

    fun launchSlot(slot: FolderSlotEntity) {
        val graph = context.graph
        val key = AppKey(slot.componentKey, slot.userSerial)
        if (slot.type == ItemType.SHORTCUT && slot.shortcutId != null) {
            val user = graph.apps.userOf(slot.userSerial) ?: return
            runCatching {
                context.getSystemService(LauncherApps::class.java)
                    .startShortcut(key.packageName, slot.shortcutId, null, null, user)
                graph.apps.markPackageSeen(key.packageName, slot.userSerial)
            }.onFailure { graph.apps.launch(key) }
        } else {
            graph.apps.launch(key)
        }
    }

    private fun defaultShape(): FolderShape = FolderShape.SQUARE

    companion object {
        val MIGRATION_KEY = app.tessera.launcher.data.settings.SettingsRepository.Keys.custom("folders_square_v1")
    }

    private fun ItemType.slotType() = if (this == ItemType.SHORTCUT) ItemType.SHORTCUT else ItemType.APP
}

/** Home items pointing at a folder (normally exactly one). */
private suspend fun app.tessera.launcher.data.db.HomeItemDao.getAllFolderItems(folderId: Long): List<HomeItemEntity> =
    observeAll().first().filter { it.folderId == folderId }
