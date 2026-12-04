package app.tessera.launcher.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.AppOverrideEntity
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.data.db.FolderEntity
import app.tessera.launcher.data.db.FolderSlotEntity
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.data.db.HomeItemEntity.Companion.CONTAINER_DOCK
import app.tessera.launcher.data.db.ItemType
import app.tessera.launcher.data.db.NewAppEntity
import app.tessera.launcher.data.db.ScreenEntity
import app.tessera.launcher.data.db.TabMembershipEntity
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.graph
import app.tessera.launcher.ui.grid.CellRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeState(
    val loaded: Boolean = false,
    val screens: List<ScreenEntity> = emptyList(),
    val items: Map<Long, List<HomeItemEntity>> = emptyMap(),
    val folders: Map<Long, FolderEntity> = emptyMap(),
    val slots: Map<Long, List<FolderSlotEntity>> = emptyMap(),
) {
    fun itemsIn(container: Long) = items[container].orEmpty()
}

data class AppsState(
    val apps: List<AppInfo> = emptyList(),
    val byKey: Map<AppKey, AppInfo> = emptyMap(),
    val overrides: Map<AppKey, AppOverrideEntity> = emptyMap(),
    val newApps: Map<AppKey, NewAppEntity> = emptyMap(),
) {
    fun label(key: AppKey): String = overrides[key]?.customLabel ?: byKey[key]?.label ?: key.packageName
    fun label(app: AppInfo): String = label(app.key)
    fun visibleApps(): List<AppInfo> = apps.filter { overrides[it.key]?.hidden != true }
}

data class DrawerState(
    val tabs: List<DrawerTabEntity> = emptyList(),
    val membership: Map<Long, List<TabMembershipEntity>> = emptyMap(),
)

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    private val g = app.graph
    private val db = g.db
    val appRepo = g.apps

    val settings: StateFlow<LauncherSettings> =
        g.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, LauncherSettings())

    val home: StateFlow<HomeState> = combine(
        db.screens().observeAll(),
        db.homeItems().observeAll(),
        db.folders().observeAll(),
        db.folders().observeAllSlots(),
    ) { screens, items, folders, slots ->
        HomeState(
            loaded = true,
            screens = screens,
            items = items.groupBy { it.container },
            folders = folders.associateBy { it.id },
            slots = slots.groupBy { it.folderId },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeState())

    val apps: StateFlow<AppsState> = combine(
        appRepo.apps,
        db.overrides().observeAll(),
        db.newApps().observeAll(),
    ) { apps, overrides, newApps ->
        AppsState(
            apps = apps,
            byKey = apps.associateBy { it.key },
            overrides = overrides.associateBy { AppKey(it.componentKey, it.userSerial) },
            newApps = newApps.associateBy { AppKey(it.componentKey, it.userSerial) },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AppsState())

    val drawer: StateFlow<DrawerState> = combine(
        db.tabs().observeTabs(),
        db.tabs().observeMembership(),
    ) { tabs, members ->
        DrawerState(tabs, members.groupBy { it.tabId })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, DrawerState())

    init {
        viewModelScope.launch(Dispatchers.IO) { seedIfEmpty() }
    }

    // ------------------------------------------------------------------ seeding

    private suspend fun seedIfEmpty() {
        if (db.screens().getAll().isNotEmpty()) return
        val s = g.settings.settings.first()
        val screenId = db.screens().insert(ScreenEntity(position = 0, rows = s.defaultHomeRows, cols = s.defaultHomeCols))
        // Dock: default dialer, messaging, browser, camera, store.
        val pm = getApplication<Application>().packageManager
        val intents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
            Intent("android.media.action.STILL_IMAGE_CAMERA"),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MARKET),
        )
        val all = appRepo.apps.first { it.isNotEmpty() }
        val chosen = intents.mapNotNull { intent ->
            val pkg = pm.resolveActivity(intent, 0)?.activityInfo?.packageName ?: return@mapNotNull null
            all.firstOrNull { it.packageName == pkg && !it.isWorkProfile }
        }.distinctBy { it.key }
        chosen.take(s.dockColumns).forEachIndexed { i, app ->
            db.homeItems().insert(HomeItemEntity(container = CONTAINER_DOCK, type = ItemType.APP, cellX = i, cellY = 0,
                componentKey = app.key.componentKey, userSerial = app.key.userSerial))
        }
        // First home row: a few more apps.
        val rest = all.filter { a -> chosen.none { it.key == a.key } && !a.isWorkProfile }
        val prefer = listOf("com.google.android.gm", "com.google.android.apps.maps", "com.google.android.apps.photos",
            "com.android.settings", "com.google.android.youtube", "com.google.android.calendar")
        val firstRow = prefer.mapNotNull { p -> rest.firstOrNull { it.packageName == p } }.take(s.defaultHomeCols)
        firstRow.forEachIndexed { i, app ->
            db.homeItems().insert(HomeItemEntity(container = screenId, type = ItemType.APP, cellX = i, cellY = s.defaultHomeRows - 1,
                componentKey = app.key.componentKey, userSerial = app.key.userSerial))
        }
    }

    // ------------------------------------------------------------------ grid helpers

    fun gridOf(container: Long): Pair<Int, Int> =
        if (container == CONTAINER_DOCK) settings.value.dockColumns to 1
        else home.value.screens.firstOrNull { it.id == container }?.let { it.cols to it.rows }
            ?: (settings.value.defaultHomeCols to settings.value.defaultHomeRows)

    private fun HomeItemEntity.rect() = CellRect(cellX, cellY, spanX, spanY)

    fun isFree(container: Long, rect: CellRect, ignoreId: Long? = null): Boolean {
        val (cols, rows) = gridOf(container)
        if (!rect.fitsIn(cols, rows)) return false
        return home.value.itemsIn(container).none { it.id != ignoreId && it.rect().overlaps(rect) }
    }

    /** Nearest free cell to [near] (or first free), or null if the container is full. */
    fun findFree(container: Long, spanX: Int, spanY: Int, near: CellRect? = null, ignoreId: Long? = null): CellRect? {
        val (cols, rows) = gridOf(container)
        val candidates = buildList {
            for (y in 0..rows - spanY) for (x in 0..cols - spanX) add(CellRect(x, y, spanX, spanY))
        }.filter { isFree(container, it, ignoreId) }
        if (near == null) return candidates.firstOrNull()
        return candidates.minByOrNull { (it.x - near.x) * (it.x - near.x) + (it.y - near.y) * (it.y - near.y) }
    }

    fun itemAt(container: Long, x: Int, y: Int): HomeItemEntity? =
        home.value.itemsIn(container).firstOrNull { it.rect().overlaps(CellRect(x, y)) }

    // ------------------------------------------------------------------ mutations

    fun moveItem(item: HomeItemEntity, container: Long, rect: CellRect) = io {
        db.homeItems().update(item.copy(container = container, cellX = rect.x, cellY = rect.y, spanX = rect.spanX, spanY = rect.spanY))
    }

    fun addApp(key: AppKey, container: Long, rect: CellRect) = io {
        db.homeItems().insert(HomeItemEntity(container = container, type = ItemType.APP, cellX = rect.x, cellY = rect.y,
            componentKey = key.componentKey, userSerial = key.userSerial))
    }

    fun removeItem(item: HomeItemEntity) = io {
        db.homeItems().delete(item)
        if (item.type == ItemType.WIDGET) item.appWidgetId?.let { g.widgets.deleteId(it) }
        if (item.type == ItemType.FOLDER) item.folderId?.let { db.folders().delete(it) }
    }

    fun addWidget(appWidgetId: Int, provider: String, container: Long, rect: CellRect) = io {
        db.homeItems().insert(HomeItemEntity(container = container, type = ItemType.WIDGET, cellX = rect.x, cellY = rect.y,
            spanX = rect.spanX, spanY = rect.spanY, appWidgetId = appWidgetId, widgetProvider = provider))
    }

    fun updateItem(item: HomeItemEntity) = io { db.homeItems().update(item) }

    fun addScreen(afterPosition: Int? = null, onCreated: (Long) -> Unit = {}) = io {
        val s = settings.value
        val screens = db.screens().getAll()
        val pos = (afterPosition ?: screens.lastIndex) + 1
        db.screens().updateAll(screens.map { if (it.position >= pos) it.copy(position = it.position + 1) else it })
        val id = db.screens().insert(ScreenEntity(position = pos, rows = s.defaultHomeRows, cols = s.defaultHomeCols))
        withContext(Dispatchers.Main) { onCreated(id) }
    }

    fun deleteScreen(screen: ScreenEntity) = io {
        val screens = db.screens().getAll()
        if (screens.size <= 1) return@io
        db.homeItems().getContainer(screen.id).forEach { removeItemBlocking(it) }
        db.screens().delete(screen)
        db.screens().updateAll(db.screens().getAll().mapIndexed { i, s -> s.copy(position = i) })
    }

    fun moveScreen(screen: ScreenEntity, newPosition: Int) = io {
        val list = db.screens().getAll().toMutableList()
        list.removeAll { it.id == screen.id }
        list.add(newPosition.coerceIn(0, list.size), screen)
        db.screens().updateAll(list.mapIndexed { i, s -> s.copy(position = i) })
    }

    private suspend fun removeItemBlocking(item: HomeItemEntity) {
        db.homeItems().delete(item)
        if (item.type == ItemType.WIDGET) item.appWidgetId?.let { g.widgets.deleteId(it) }
        if (item.type == ItemType.FOLDER) item.folderId?.let { db.folders().delete(it) }
    }

    /**
     * Changes a screen's grid. Items that no longer fit are clamped (spans shrunk) or moved to the
     * nearest free cell; if no room is left, they move to a new screen.
     */
    fun setScreenGrid(screen: ScreenEntity, rows: Int, cols: Int) = io {
        db.screens().update(screen.copy(rows = rows, cols = cols))
        val items = db.homeItems().getContainer(screen.id)
        val placed = mutableListOf<CellRect>()
        val overflow = mutableListOf<HomeItemEntity>()
        // Keep items that still fit first (stable), then relocate the others.
        val (fit, misfit) = items.partition { CellRect(it.cellX, it.cellY, it.spanX, it.spanY).fitsIn(cols, rows) }
        fit.forEach { placed += CellRect(it.cellX, it.cellY, it.spanX, it.spanY) }
        misfit.forEach { item ->
            val sx = item.spanX.coerceAtMost(cols); val sy = item.spanY.coerceAtMost(rows)
            val near = CellRect(item.cellX.coerceAtMost(cols - sx), item.cellY.coerceAtMost(rows - sy), sx, sy)
            val free = buildList { for (y in 0..rows - sy) for (x in 0..cols - sx) add(CellRect(x, y, sx, sy)) }
                .filter { c -> placed.none { it.overlaps(c) } }
                .minByOrNull { (it.x - near.x) * (it.x - near.x) + (it.y - near.y) * (it.y - near.y) }
            if (free != null) {
                placed += free
                db.homeItems().update(item.copy(cellX = free.x, cellY = free.y, spanX = sx, spanY = sy))
            } else overflow += item
        }
        if (overflow.isNotEmpty()) {
            val pos = screen.position + 1
            val screens = db.screens().getAll()
            db.screens().updateAll(screens.map { if (it.position >= pos) it.copy(position = it.position + 1) else it })
            val newId = db.screens().insert(ScreenEntity(position = pos, rows = rows, cols = cols))
            var x = 0; var y = 0
            overflow.forEach { item ->
                db.homeItems().update(item.copy(container = newId, cellX = x, cellY = y, spanX = 1, spanY = 1))
                x++; if (x >= cols) { x = 0; y++ }
            }
        }
    }

    fun setOverride(key: AppKey, label: String?, iconUri: String?) = io {
        val cur = db.overrides().get(key.componentKey, key.userSerial) ?: AppOverrideEntity(key.componentKey, key.userSerial)
        db.overrides().upsert(cur.copy(customLabel = label?.takeIf { it.isNotBlank() }, customIconUri = iconUri))
        if (iconUri != cur.customIconUri) g.customIcons.clearUnreadable(key)
        g.icons.invalidate()
    }

    /** Per-app themed-icon params (encoded), or null to return to the auto-tuned look. */
    fun setThemeParams(key: AppKey, encoded: String?) = io {
        val cur = db.overrides().get(key.componentKey, key.userSerial) ?: AppOverrideEntity(key.componentKey, key.userSerial)
        db.overrides().upsert(cur.copy(themeParams = encoded))
    }

    fun setHidden(key: AppKey, hidden: Boolean) = io {
        val cur = db.overrides().get(key.componentKey, key.userSerial) ?: AppOverrideEntity(key.componentKey, key.userSerial)
        db.overrides().upsert(cur.copy(hidden = hidden))
    }

    fun launch(key: AppKey, bounds: android.graphics.Rect? = null, opts: android.os.Bundle? = null) {
        appRepo.launch(key, bounds, opts)
        // AppRepository.launch clears the app's "new" dot.
    }

    fun <T> setSetting(key: androidx.datastore.preferences.core.Preferences.Key<T>, value: T) = io {
        g.settings.set(key, value)
    }

    private fun io(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.IO) { block() }
}
