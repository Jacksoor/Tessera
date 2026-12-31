package app.tessera.launcher.data.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

enum class IconTheme { THEMED, ORIGINAL }

data class LauncherSettings(
    val hideAppLabels: Boolean = false,
    val hideFolderLabels: Boolean = false,
    val hideDrawerLabels: Boolean = false,
    val iconTheme: IconTheme = IconTheme.THEMED,
    val iconSizeScale: Float = 1f,
    val dockColumns: Int = 5,
    val dockEnabled: Boolean = true,
    val drawerRows: Int = 6,
    val drawerCols: Int = 4,
    val defaultHomeRows: Int = 6,
    val defaultHomeCols: Int = 4,
    val dynamicColor: Boolean = true,
    /** Drawer: continuous (lazy, fling) scrolling; false = vertical pages. */
    val drawerContinuous: Boolean = true,
    /** The wallpaper follows the home pages while swiping. */
    val wallpaperScroll: Boolean = true,
    /** Fraction of the drawer width to over-drag past the last tab to reveal sensitive tabs. */
    val sensitiveRevealThreshold: Float = 0.35f,
    /** Which side of the visible tabs the hidden (sensitive) tabs sit on, and where the reveal pull happens. */
    val sensitiveRevealSide: app.tessera.logic.tabs.TabOrder.Side = app.tessera.logic.tabs.TabOrder.Side.RIGHT,
)

class SettingsRepository(private val context: Context) {
    object Keys {
        val hideAppLabels = booleanPreferencesKey("hide_app_labels")
        val hideFolderLabels = booleanPreferencesKey("hide_folder_labels")
        val hideDrawerLabels = booleanPreferencesKey("hide_drawer_labels")
        val iconTheme = stringPreferencesKey("icon_theme")
        val iconSizeScale = floatPreferencesKey("icon_size_scale")
        val dockColumns = intPreferencesKey("dock_columns")
        val dockEnabled = booleanPreferencesKey("dock_enabled")
        val drawerRows = intPreferencesKey("drawer_rows")
        val drawerCols = intPreferencesKey("drawer_cols")
        val defaultHomeRows = intPreferencesKey("home_rows")
        val defaultHomeCols = intPreferencesKey("home_cols")
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val drawerContinuous = booleanPreferencesKey("drawer_continuous")
        val wallpaperScroll = booleanPreferencesKey("wallpaper_scroll")
        /** Introduction version the user has seen or skipped (absent / 0 = never; see features Onboarding). */
        val onboardingVersion = intPreferencesKey("onboarding_version")
        /** Float 0.2..0.6 stored as text (custom key so the features module's Tab visibility page can show it). */
        val sensitiveRevealThreshold = custom("sensitive_reveal_threshold")
        /** "left" | "right" (default): side of the hidden tabs (custom key, shown on the Tab visibility page). */
        val sensitiveRevealSide = custom("sensitive_reveal_side")
        /** Free-form keys for the features module (sensitive gestures, folder defaults…). */
        fun custom(name: String) = stringPreferencesKey("x_$name")
    }

    val settings: Flow<LauncherSettings> = context.dataStore.data.map { p ->
        val d = LauncherSettings()
        LauncherSettings(
            hideAppLabels = p[Keys.hideAppLabels] ?: d.hideAppLabels,
            hideFolderLabels = p[Keys.hideFolderLabels] ?: d.hideFolderLabels,
            hideDrawerLabels = p[Keys.hideDrawerLabels] ?: d.hideDrawerLabels,
            iconTheme = p[Keys.iconTheme]?.let { runCatching { IconTheme.valueOf(it) }.getOrNull() } ?: d.iconTheme,
            iconSizeScale = p[Keys.iconSizeScale] ?: d.iconSizeScale,
            dockColumns = p[Keys.dockColumns] ?: d.dockColumns,
            dockEnabled = p[Keys.dockEnabled] ?: d.dockEnabled,
            drawerRows = p[Keys.drawerRows] ?: d.drawerRows,
            drawerCols = p[Keys.drawerCols] ?: d.drawerCols,
            defaultHomeRows = p[Keys.defaultHomeRows] ?: d.defaultHomeRows,
            defaultHomeCols = p[Keys.defaultHomeCols] ?: d.defaultHomeCols,
            dynamicColor = p[Keys.dynamicColor] ?: d.dynamicColor,
            drawerContinuous = p[Keys.drawerContinuous] ?: d.drawerContinuous,
            wallpaperScroll = p[Keys.wallpaperScroll] ?: d.wallpaperScroll,
            sensitiveRevealThreshold = p[Keys.sensitiveRevealThreshold]?.toFloatOrNull()?.coerceIn(0.2f, 0.6f)
                ?: d.sensitiveRevealThreshold,
            sensitiveRevealSide = app.tessera.logic.tabs.TabOrder.Side.fromKey(p[Keys.sensitiveRevealSide]),
        )
    }

    val raw: Flow<Preferences> = context.dataStore.data

    suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        context.dataStore.edit { it[key] = value }
    }

    /**
     * Replaces the settings in one write (a backup import): removes every key [replaced] accepts,
     * then stores [values] (Boolean, Int, Long, Float, Double, String or Set<String>, by key name).
     * Keys [replaced] rejects stay as they are.
     */
    suspend fun replaceAll(replaced: (String) -> Boolean, values: Map<String, Any>) {
        context.dataStore.edit { p ->
            p.asMap().keys.filter { replaced(it.name) }.forEach { p.remove(it) }
            for ((k, v) in values) {
                @Suppress("UNCHECKED_CAST")
                when (v) {
                    is Boolean -> p[booleanPreferencesKey(k)] = v
                    is Int -> p[intPreferencesKey(k)] = v
                    is Long -> p[androidx.datastore.preferences.core.longPreferencesKey(k)] = v
                    is Float -> p[floatPreferencesKey(k)] = v
                    is Double -> p[androidx.datastore.preferences.core.doublePreferencesKey(k)] = v
                    is String -> p[stringPreferencesKey(k)] = v
                    is Set<*> -> p[androidx.datastore.preferences.core.stringSetPreferencesKey(k)] = v as Set<String>
                }
            }
        }
    }
}
