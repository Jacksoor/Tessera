package app.tessera.launcher.features.tabs

import android.app.Application
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.logic.tabs.TabOrder
import kotlinx.coroutines.flow.first

/**
 * Tab management shared by the drawer's tab menu and Settings › Tab visibility.
 * Order lives in DrawerTabEntity.position; see [TabOrder] for the rules (hidden tabs as one group after the last
 * tab or before All, by the `sensitive_reveal_side` setting).
 */
object TabActions {
    fun model(tabs: List<DrawerTabEntity>) = tabs.map { TabOrder.Tab(it.id, it.position, it.sensitive) }

    /** Tabs in drawer order (left to right, without All): the sensitive group on [side] of the visible one. */
    fun displayOrder(tabs: List<DrawerTabEntity>, side: TabOrder.Side): List<DrawerTabEntity> {
        val byId = tabs.associateBy { it.id }
        return TabOrder.display(model(tabs), side).mapNotNull { byId[it.id] }
    }

    fun canStep(tabs: List<DrawerTabEntity>, id: Long, direction: Int, side: TabOrder.Side) =
        TabOrder.canStep(model(tabs), id, direction, side)

    suspend fun side(app: Application): TabOrder.Side = app.graph.settings.settings.first().sensitiveRevealSide

    /** Puts the hidden tabs on [side] (the stored setting; no tab positions change). */
    suspend fun setSide(app: Application, side: TabOrder.Side) {
        app.graph.settings.set(SettingsRepository.Keys.sensitiveRevealSide, side.key)
    }

    /** Stores [ids] (display order) as the new positions, in one transaction. */
    suspend fun applyOrder(app: Application, ids: List<Long>) {
        val dao = app.graph.db.tabs()
        val positions = TabOrder.positions(model(dao.getTabs()), ids)
        if (positions.isNotEmpty()) dao.setPositions(positions)
    }

    /** Moves a tab one step left (-1) or right (+1) within its group. */
    suspend fun step(app: Application, id: Long, direction: Int) {
        val ids = TabOrder.step(model(app.graph.db.tabs().getTabs()), id, direction, side(app)) ?: return
        applyOrder(app, ids)
    }

    suspend fun rename(app: Application, id: Long, name: String) {
        val n = name.trim()
        if (n.isNotEmpty()) app.graph.db.tabs().rename(id, n)
    }

    /**
     * Turning a visible tab sensitive keeps it unlocked until the drawer closes, so it doesn't vanish
     * under the finger; it moves to the hidden group.
     */
    suspend fun setSensitive(app: Application, id: Long, sensitive: Boolean) {
        if (sensitive) LauncherHooks.unlockedTabs.value = LauncherHooks.unlockedTabs.value + id
        app.graph.db.tabs().setSensitive(id, sensitive)
    }

    /** Deletes the tab; its memberships cascade, so its apps show in All again. */
    suspend fun delete(app: Application, id: Long) {
        app.graph.db.tabs().delete(id)
        TabVisibility.set(app, id, false)
        LauncherHooks.unlockedTabs.value = LauncherHooks.unlockedTabs.value - id
    }
}
