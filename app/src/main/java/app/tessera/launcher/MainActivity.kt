package app.tessera.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.settings.SettingsActivity
import app.tessera.launcher.ui.ActivityActions
import app.tessera.launcher.ui.LauncherRoot
import app.tessera.launcher.ui.LauncherViewModel
import app.tessera.launcher.ui.SystemBars
import app.tessera.launcher.widgets.defaultSpan
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val vm: LauncherViewModel by viewModels()
    private val homePresses = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Widget being bound/configured. [into] = existing placeholder item (imported widget). */
    private data class Pending(val id: Int, val info: AppWidgetProviderInfo, val container: Long, val into: HomeItemEntity? = null)
    private var pending: Pending? = null

    private val bindLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val p = pending ?: return@registerForActivityResult
        if (r.resultCode == Activity.RESULT_OK) configureOrPlace(p) else cancelPending()
    }
    private val configureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val p = pending ?: return@registerForActivityResult
        if (r.resultCode == Activity.RESULT_OK) place(p) else cancelPending()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LauncherRoot(
                vm = vm,
                activity = ActivityActions(
                    bindWidget = { info, c -> bindWidget(info, c, null) },
                    bindWidgetInto = { item, info -> bindWidget(info, item.container, item) },
                    reconfigureWidget = ::reconfigureWidget,
                    openSettings = { startActivity(Intent(this, SettingsActivity::class.java)) },
                    openWallpaper = {
                        runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), getString(R.string.home_toolbar_wallpaper))) }
                    },
                    expandNotifications = ::expandNotifications,
                ),
                homePresses = homePresses,
            )
        }
        setupWindowBlur()
        setupWallpaperColors()
        app.tessera.launcher.util.StartupTrace.mark("activityCreated")
        window.decorView.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
            var first = true
            override fun onDraw() { if (first) { first = false; app.tessera.launcher.util.StartupTrace.mark("firstFrame") } }
        })
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            // remember whether this touch began in the edge back-gesture strips (see TouchGuard)
            val strips = window.decorView.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemGestures())
            val width = window.decorView.width
            app.tessera.launcher.ui.drag.TouchGuard.downInEdgeStrip =
                strips != null && (ev.rawX < strips.left || ev.rawX > width - strips.right)
        }
        if (ev.actionMasked != android.view.MotionEvent.ACTION_CANCEL) return super.dispatchTouchEvent(ev)
        app.tessera.launcher.ui.drag.TouchGuard.lastCancelUptime = android.os.SystemClock.uptimeMillis()
        app.tessera.launcher.ui.drag.TouchGuard.cancelInProgress = true
        try { return super.dispatchTouchEvent(ev) } finally { app.tessera.launcher.ui.drag.TouchGuard.cancelInProgress = false }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) homePresses.tryEmit(Unit)
    }

    /**
     * Closing a dialog with a text field (rename an app, tab or folder) can leave the keyboard up over
     * the home screen: some Android versions hand the open keyboard back to the launcher window instead
     * of closing it (seen on Android 11). Whenever the launcher window gets focus back, close it. The
     * drawer search only loses its keyboard, not its text or focus; a tap brings it back.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
    }

    override fun onStart() {
        super.onStart()
        graph.widgets.startListening()
    }

    override fun onStop() {
        super.onStop()
        graph.widgets.stopListening()
        LauncherHooks.relockSensitiveTabs()
    }

    // ------------------------------------------------------------------ widgets

    private fun bindWidget(info: AppWidgetProviderInfo, container: Long, into: HomeItemEntity?) {
        val id = graph.widgets.allocateId()
        val p = Pending(id, info, container, into)
        pending = p
        if (graph.widgets.manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) {
            configureOrPlace(p)
        } else {
            bindLauncher.launch(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            })
        }
    }

    private fun configureOrPlace(p: Pending) {
        val id = p.id; val info = p.info
        // "configuration optional" exists from Android 12 on; before, a configure activity always runs
        val needsConfig = info.configure != null && (Build.VERSION.SDK_INT < 31 ||
            (info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) == 0)
        if (needsConfig) {
            runCatching {
                // Use the host API (handles cross-profile/exported checks).
                graph.widgets.host.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIGURE, null)
            }.onFailure { place(p) }
        } else place(p)
    }

    @Deprecated("Needed for AppWidgetHost.startAppWidgetConfigureActivityForResult")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CONFIGURE) {
            val p = pending ?: return
            if (resultCode == Activity.RESULT_OK) place(p) else cancelPending()
        }
        if (requestCode == REQ_RECONFIGURE) {
            // Ask the provider to redraw with its new settings (most configure activities also do this).
            val id = reconfiguring ?: return
            reconfiguring = null
            val info = graph.widgets.info(id) ?: return
            runCatching {
                sendBroadcast(Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setComponent(info.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(id)))
            }
        }
    }

    private var reconfiguring: Int? = null

    /** Opens the provider's configuration screen for an existing widget id (keeps the binding). */
    private fun reconfigureWidget(id: Int) {
        reconfiguring = id
        runCatching { graph.widgets.host.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_RECONFIGURE, null) }
            .onFailure {
                reconfiguring = null
                Toast.makeText(this, getString(R.string.toast_widget_not_reconfigurable), Toast.LENGTH_SHORT).show()
            }
    }

    private fun place(p: Pending) {
        pending = null
        val id = p.id; val info = p.info; val container = p.container
        if (p.into != null) {
            // Imported placeholder: keep its cells and padding, just attach the bound id.
            vm.updateItem(p.into.copy(appWidgetId = id, widgetProvider = info.provider.flattenToString()))
            val itemId = p.into.id
            graph.appScope.launch { app.tessera.launcher.features.widgets.WidgetScales.adopt(application, itemId, id) }
            return
        }
        val (cols, rows) = vm.gridOf(container)
        val dm = resources.displayMetrics
        val cellW = dm.widthPixels / dm.density / cols
        val cellH = (dm.heightPixels / dm.density - 200f) / rows
        val (sx, sy) = defaultSpan(info, cellW, cellH, cols, rows, dm.density)
        val free = vm.findFree(container, sx, sy)
        if (free == null) {
            // No room: put it on a new page.
            vm.addScreen { newId -> vm.addWidget(id, info.provider.flattenToString(), newId, app.tessera.launcher.ui.grid.CellRect(0, 0, sx, sy)) }
            Toast.makeText(this, getString(R.string.toast_added_new_page), Toast.LENGTH_SHORT).show()
        } else {
            vm.addWidget(id, info.provider.flattenToString(), container, free)
        }
    }

    private fun cancelPending() {
        pending?.let { graph.widgets.deleteId(it.id) }
        pending = null
    }

    // ------------------------------------------------------------------ window

    /** Blur the wallpaper behind our window while [LauncherHooks.homeBlur] > 0 (Android 12+). */
    private fun setupWindowBlur() {
        if (Build.VERSION.SDK_INT < 31) return
        val wm = getSystemService(WindowManager::class.java)
        // Android turns cross-window blur off and on by itself (battery saver, power and thermal
        // states). The blur is always requested, so it appears as soon as Android allows it again;
        // while it's off, the folder dims more instead ([LauncherHooks.wallpaperBlurOn]).
        // Before, a value sent while blur was off was skipped and the wallpaper stayed sharp.
        // Asked once directly: on a system without window blur (a OnePlus 5 on /e/OS) the listener
        // isn't guaranteed to report it, and the stronger dim must apply from the start.
        LauncherHooks.wallpaperBlurOn.value = wm.isCrossWindowBlurEnabled
        val listener = java.util.function.Consumer<Boolean> { on -> LauncherHooks.wallpaperBlurOn.value = on }
        wm.addCrossWindowBlurEnabledListener(mainExecutor, listener)
        lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) = wm.removeCrossWindowBlurEnabledListener(listener)
        })
        // The blur-behind layer also gets a faint dim. Android puts the blur on the window's dim layer;
        // with dim 0 that layer has alpha 0, and Android 17's SurfaceFlinger (seen on a Pixel 10 with
        // GrapheneOS) counts it as invisible ("alpha=0 backgroundBlurRadius=59") and skips the blur on
        // screen, while screenshots still draw it.
        lifecycleScope.launch {
            LauncherHooks.homeBlur.collect { v ->
                val radius = (v * 48 * resources.displayMetrics.density / 2).roundToInt()
                if (radius > 0) window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.attributes = window.attributes.apply { blurBehindRadius = radius; dimAmount = 0.04f * v }
            }
        }
    }

    /**
     * The bar icons on the home screen follow the wallpaper ([SystemBars]): read its colours now, so
     * the first frame is right, and again whenever they change (a new wallpaper, a live wallpaper
     * reporting new colours, a lock screen wallpaper standing in for a live one that reports none).
     */
    private fun setupWallpaperColors() {
        val wm = WallpaperManager.getInstance(this)
        SystemBars.wallpaperDarkText.value = SystemBars.supportsDarkText(SystemBars.wallpaperColors(wm))
        val listener = WallpaperManager.OnColorsChangedListener { colors, which ->
            val home = if ((which and WallpaperManager.FLAG_SYSTEM) != 0 && colors != null) colors else SystemBars.wallpaperColors(wm)
            SystemBars.wallpaperDarkText.value = SystemBars.supportsDarkText(home)
        }
        wm.addOnColorsChangedListener(listener, Handler(Looper.getMainLooper()))
        wallpaperListener = { wm.removeOnColorsChangedListener(listener) }
    }

    private var wallpaperListener: (() -> Unit)? = null

    override fun onDestroy() {
        wallpaperListener?.invoke()
        wallpaperListener = null
        super.onDestroy()
    }

    @SuppressLint("WrongConstant")
    private fun expandNotifications() {
        runCatching {
            val sb = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sb)
        }
    }

    companion object {
        private const val REQ_CONFIGURE = 0x51
        private const val REQ_RECONFIGURE = 0x52
    }
}
