package app.tessera.launcher.features.widgets

import android.app.Application
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.WidgetTuning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Persists per-widget content scale in settings (`widget_scale_<appWidgetId>`, no schema change). */
object WidgetScales {
    private const val PREFIX = "widget_scale_"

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
            graph.appScope.launch { graph.settings.set(SettingsRepository.Keys.custom("$PREFIX$id"), "%.2f".format(java.util.Locale.ROOT, s)) }
        }
    }
}
