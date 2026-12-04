package app.tessera.launcher

import android.app.Application
import android.content.Context
import app.tessera.launcher.data.apps.AppRepository
import app.tessera.launcher.data.db.TesseraDatabase
import app.tessera.launcher.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Manual dependency graph. Access via `TesseraApp.graph` or `context.graph`. */
class AppGraph(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: TesseraDatabase = TesseraDatabase.create(context)
    val settings = SettingsRepository(context)
    val apps = AppRepository(context, db, appScope)
    val customIcons = app.tessera.launcher.features.icons.CustomIconStore(context)
    val icons = app.tessera.launcher.ui.icons.IconLoader(context, customIcons)
    val widgets = app.tessera.launcher.widgets.WidgetHostManager(context)
    /** Screen the user is looking at (set by the home UI); pin requests land here first. */
    @Volatile var currentScreenId: Long? = null
}

class TesseraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        app.tessera.launcher.features.Features.install(this)
        // Icons for the first frame: tuned params, overrides and rendered bitmaps from disk.
        graph.appScope.launch {
            // Custom icons into app storage first: preload may trim the render cache that
            // rescueCustom reads. A no-op once every custom icon is a local file.
            runCatching { graph.customIcons.migrate(graph.db, graph.icons::rescueCustom) }
                .onFailure { android.util.Log.w("TesseraIcons", "custom icon migration failed", it) }
            graph.icons.preload(graph.db)
        }
    }

    val graph: AppGraph by lazy { AppGraph(this) }

    companion object {
        lateinit var instance: TesseraApp
            private set
        val graph: AppGraph get() = instance.graph
    }
}

val Context.graph: AppGraph get() = (applicationContext as TesseraApp).graph
