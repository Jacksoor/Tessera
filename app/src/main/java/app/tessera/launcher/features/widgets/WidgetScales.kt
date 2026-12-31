package app.tessera.launcher.features.widgets

import android.app.Application
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.WidgetTuning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Persists per-widget content scale in settings (`widget_scale_<appWidgetId>`, no schema change).
 * A restored widget that waits as a "Tap to add" placeholder keeps its scale under
 * `widget_scale_item_<home item id>` until it is bound ([adopt]).
 */
object WidgetScales {
    private const val PREFIX = "widget_scale_"
    private const val ITEM_PREFIX = "widget_scale_item_"

    /** Settings key name of a bound widget's scale. */
    fun keyName(appWidgetId: Int) = "x_$PREFIX$appWidgetId"

    /** Settings key name of a placeholder's scale. */
    fun itemKeyName(homeItemId: Long) = "x_$ITEM_PREFIX$homeItemId"

    fun format(scale: Float): String = "%.2f".format(java.util.Locale.ROOT, scale)

    /** A placeholder was bound to [appWidgetId]: its kept scale moves over. */
    suspend fun adopt(app: Application, homeItemId: Long, appWidgetId: Int) {
        val settings = app.graph.settings
        val itemKey = SettingsRepository.Keys.custom("$ITEM_PREFIX$homeItemId")
        val s = settings.raw.first()[itemKey]?.toFloatOrNull() ?: return
        WidgetTuning.persistScale(appWidgetId, s.coerceIn(WidgetTuning.SCALE_MIN, WidgetTuning.SCALE_MAX))
        settings.replaceAll({ it == itemKeyName(homeItemId) }, emptyMap())
    }

    fun install(app: Application) {
        val graph = app.graph
        graph.appScope.launch {
            graph.settings.raw.collect { prefs ->
                val loaded = prefs.asMap().mapNotNull { (k, v) ->
                    val id = k.name.removePrefix("x_").takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toIntOrNull()
                    val s = (v as? String)?.toFloatOrNull()
                    if (id != null && s != null) id to s.coerceIn(WidgetTuning.SCALE_MIN, WidgetTuning.SCALE_MAX) else null
                }.toMap()
                withContext(Dispatchers.Main) {
                    // don't fight an in-progress drag: only fill in persisted values
                    loaded.forEach { (id, s) -> if (WidgetTuning.scales[id] != s) WidgetTuning.scales[id] = s }
                }
            }
        }
        WidgetTuning.persistScale = { id, s ->
            WidgetTuning.scales[id] = s
            graph.appScope.launch { graph.settings.set(SettingsRepository.Keys.custom("$PREFIX$id"), format(s)) }
        }
    }
}
