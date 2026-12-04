package app.tessera.launcher.features.tabs

import android.app.Application
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.LauncherHooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Hide this tab's apps from All" (NeoLauncher's hideFromAllApps). Stored as a settings string
 * (no schema change) and mirrored into [LauncherHooks.tabsHiddenFromAll], which the drawer reads.
 */
object TabVisibility {
    private val key = SettingsRepository.Keys.custom("tabs_hidden_from_all")

    private fun decode(s: String?): Set<Long> = s.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

    fun install(app: Application) {
        val graph = app.graph
        graph.appScope.launch {
            graph.settings.raw.map { decode(it[key]) }.distinctUntilChanged().collect { ids ->
                withContext(Dispatchers.Main) { LauncherHooks.tabsHiddenFromAll = ids }
            }
        }
    }

    suspend fun set(app: Application, tabId: Long, hidden: Boolean) = update(app) { if (hidden) it + tabId else it - tabId }

    suspend fun addAll(app: Application, tabIds: Collection<Long>) = update(app) { it + tabIds }

    private suspend fun update(app: Application, f: (Set<Long>) -> Set<Long>) {
        val settings = app.graph.settings
        val current = decode(settings.raw.first()[key])
        settings.set(key, f(current).sorted().joinToString(","))
    }
}
