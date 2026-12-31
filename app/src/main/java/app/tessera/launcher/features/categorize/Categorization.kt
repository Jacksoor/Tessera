package app.tessera.launcher.features.categorize

import app.tessera.logic.category.AppCategory
import android.content.Context
import app.tessera.launcher.R
import android.app.Application
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.data.db.TabMembershipEntity
import app.tessera.launcher.graph
import app.tessera.logic.category.AppDescriptor
import app.tessera.logic.category.Categorizer
import app.tessera.logic.category.TabDescriptor
import app.tessera.logic.category.TabSuggestion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Bridges Android/Room data to the pure [Categorizer]. */
object Categorization {

    /** Tabs with the packages of their installed apps (tabs also remember uninstalled ones, which don't count here). */
    fun tabDescriptors(tabs: List<DrawerTabEntity>, members: List<TabMembershipEntity>, installed: Set<AppKey>): List<TabDescriptor> {
        val byTab = members.filter { AppKey(it.componentKey, it.userSerial) in installed }.groupBy { it.tabId }
        return tabs.map { t ->
            TabDescriptor(t.id, t.name, byTab[t.id].orEmpty().map { it.componentKey.substringBefore('/') }.toSet(), t.sensitive)
        }
    }

    fun suggest(context: Context, app: AppInfo, tabs: List<TabDescriptor>): TabSuggestion? =
        Categorizer.suggest(AppDescriptor(app.packageName, app.label, app.category), tabs) { tabName(context, it) }

    /** A category's tab name in the user's language (names new tabs; existing tabs match it too). */
    fun tabName(context: Context, category: AppCategory): String = context.getString(
        when (category) {
            AppCategory.GAMES -> R.string.category_games
            AppCategory.MUSIC -> R.string.category_music
            AppCategory.VIDEO -> R.string.category_video
            AppCategory.PHOTOS -> R.string.category_photos
            AppCategory.SOCIAL -> R.string.category_social
            AppCategory.NEWS -> R.string.category_news
            AppCategory.TRAVEL -> R.string.category_travel
            AppCategory.PRODUCTIVITY -> R.string.category_productivity
            AppCategory.FINANCE -> R.string.category_finance
            AppCategory.SHOPPING -> R.string.category_shopping
            AppCategory.HEALTH -> R.string.category_health
            AppCategory.UTILITIES -> R.string.category_utilities
            AppCategory.ACCESSIBILITY -> R.string.category_accessibility
        },
    )

    private val STALE_CLEANUP_KEY = app.tessera.launcher.data.settings.SettingsRepository.Keys.custom("new_dot_cleanup_v1")

    /**
     * One-time (flagged): earlier versions never cleared the dot on launch or when an app was placed.
     * Clears the markers of apps that already belong to a tab or sit on home / in a folder.
     */
    suspend fun clearStaleMarkers(app: Application) {
        val graph = app.graph
        if (graph.settings.raw.first()[STALE_CLEANUP_KEY] == "done") return
        val db = graph.db
        val placed = HashSet<Pair<String, Long>>()
        db.tabs().getAllMembership().forEach { placed += it.componentKey to it.userSerial }
        db.homeItems().getAll().forEach { h -> h.componentKey?.let { placed += it to h.userSerial } }
        db.folders().getAllSlots().forEach { placed += it.componentKey to it.userSerial }
        db.newApps().getAll().filter { (it.componentKey to it.userSerial) in placed }
            .forEach { db.newApps().clear(it.componentKey, it.userSerial) }
        graph.settings.set(STALE_CLEANUP_KEY, "done")
    }

    /** Keeps [NewAppEntity.suggestedTabId] filled for new apps. */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    fun install(app: Application) {
        val graph = app.graph
        graph.appScope.launch(Dispatchers.IO) { runCatching { clearStaleMarkers(app) } }
        graph.appScope.launch(Dispatchers.IO) {
            combine(
                graph.db.newApps().observeAll(),
                graph.db.tabs().observeTabs(),
                graph.db.tabs().observeMembership(),
                graph.apps.apps,
            ) { news, tabs, members, apps -> Quad(news, tabs, members, apps) }
                .debounce(400)
                .collect { (news, tabs, members, apps) ->
                    val descriptors = tabDescriptors(tabs, members, apps.map { it.key }.toSet())
                    val byKey = apps.associateBy { it.key }
                    for (n in news) {
                        val info = byKey[AppKey(n.componentKey, n.userSerial)] ?: continue
                        val s = suggest(app, info, descriptors)?.tabId
                        if (s != n.suggestedTabId) graph.db.newApps().update(n.copy(suggestedTabId = s))
                    }
                }
        }
    }

    /** Moves [key] exclusively into [tabId] and clears its "new" marker. */
    suspend fun moveToTab(app: Application, key: AppKey, tabId: Long) {
        val db = app.graph.db
        db.tabs().moveApp(tabId, key.componentKey, key.userSerial)
        db.newApps().clear(key.componentKey, key.userSerial)
    }

    suspend fun createTabAndMove(app: Application, key: AppKey, name: String): Long {
        val db = app.graph.db
        val pos = (db.tabs().getTabs().maxOfOrNull { it.position } ?: -1) + 1
        val id = db.tabs().insert(DrawerTabEntity(name = name, position = pos))
        moveToTab(app, key, id)
        return id
    }

    suspend fun removeFromTabs(app: Application, key: AppKey) {
        val db = app.graph.db
        db.tabs().removeAppEverywhere(key.componentKey, key.userSerial)
        db.newApps().clear(key.componentKey, key.userSerial)
    }

    suspend fun dismissNew(app: Application, key: AppKey) = app.graph.db.newApps().clear(key.componentKey, key.userSerial)

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
