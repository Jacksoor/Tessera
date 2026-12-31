package app.tessera.logic.backup

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

object SettingType {
    const val BOOLEAN = "boolean"
    const val INT = "int"
    const val LONG = "long"
    const val FLOAT = "float"
    const val DOUBLE = "double"
    const val STRING = "string"
    const val STRING_SET = "stringSet"
}

/**
 * Which settings go into a backup, and how a stored value becomes a [BackupSetting] and back.
 *
 * Every setting is a user choice and goes in, except:
 *  - the introduction's progress (`onboarding_version`): a new phone shows the introduction itself;
 *  - one-time data migrations (`x_folders_square_v1`, `x_new_dot_cleanup_v1`): a backup is always
 *    written in the current form, so an import marks them done ([MIGRATION_FLAGS]);
 *  - settings that name database ids (`x_home_screen_id`, `x_tabs_hidden_from_all`,
 *    `x_widget_scale_<widget id>`): the backup carries them as [BackupContent.homePage],
 *    [BackupTab.hiddenFromAll] and [BackupWidget.scale], since ids differ after an import.
 */
object BackupSettings {
    const val ONBOARDING = "onboarding_version"
    const val HOME_SCREEN_ID = "x_home_screen_id"
    const val TABS_HIDDEN_FROM_ALL = "x_tabs_hidden_from_all"
    const val WIDGET_SCALE_PREFIX = "x_widget_scale_"
    /** Set to "done" on import. */
    val MIGRATION_FLAGS = listOf("x_folders_square_v1", "x_new_dot_cleanup_v1")

    /** A setting this version knows: its stored type and, for numbers, the range the app offers. */
    data class Spec(val type: String, val min: Double? = null, val max: Double? = null)

    /**
     * The typed settings of SettingsRepository.Keys (a test in :app keeps the two in step). An
     * imported value of another type is dropped (the app reads these keys typed and would crash),
     * numbers are kept in range. `x_` keys of the features are always strings; other keys this
     * version doesn't know are kept as they are (nothing here reads them).
     */
    val KNOWN: Map<String, Spec> = mapOf(
        "hide_app_labels" to Spec(SettingType.BOOLEAN),
        "hide_folder_labels" to Spec(SettingType.BOOLEAN),
        "hide_drawer_labels" to Spec(SettingType.BOOLEAN),
        "icon_theme" to Spec(SettingType.STRING),
        "icon_size_scale" to Spec(SettingType.FLOAT, 0.7, 1.3),
        "dock_columns" to Spec(SettingType.INT, 3.0, 8.0),
        "dock_enabled" to Spec(SettingType.BOOLEAN),
        "drawer_rows" to Spec(SettingType.INT, 3.0, 10.0),
        "drawer_cols" to Spec(SettingType.INT, 3.0, 8.0),
        "home_rows" to Spec(SettingType.INT, 2.0, 12.0),
        "home_cols" to Spec(SettingType.INT, 2.0, 10.0),
        "dynamic_color" to Spec(SettingType.BOOLEAN),
        "drawer_continuous" to Spec(SettingType.BOOLEAN),
        "wallpaper_scroll" to Spec(SettingType.BOOLEAN),
        ONBOARDING to Spec(SettingType.INT),
    )

    /** A decoded value that fits this version's type and range for [key] (clamped), or null. */
    fun checked(key: String, value: Any): Any? {
        val spec = KNOWN[key] ?: return if (key.startsWith("x_") && value !is String) null else value
        val typeOk = when (spec.type) {
            SettingType.BOOLEAN -> value is Boolean
            SettingType.INT -> value is Int
            SettingType.FLOAT -> value is Float
            SettingType.STRING -> value is String
            else -> false
        }
        if (!typeOk) return null
        return when (value) {
            is Int -> value.coerceIn(spec.min?.toInt() ?: Int.MIN_VALUE, spec.max?.toInt() ?: Int.MAX_VALUE)
            is Float -> value.coerceIn(spec.min?.toFloat() ?: -Float.MAX_VALUE, spec.max?.toFloat() ?: Float.MAX_VALUE)
            else -> value
        }
    }

    /** False for the settings that stay on the phone (see the class comment). */
    fun isPortable(key: String): Boolean =
        key != ONBOARDING && key != HOME_SCREEN_ID && key != TABS_HIDDEN_FROM_ALL &&
            !key.startsWith(WIDGET_SCALE_PREFIX) && key !in MIGRATION_FLAGS

    /** A stored value (Boolean, Int, Long, Float, Double, String or Set<String>) as a setting; null for other types. */
    fun encode(key: String, value: Any): BackupSetting? = when (value) {
        is Boolean -> BackupSetting(key, SettingType.BOOLEAN, JsonPrimitive(value))
        is Int -> BackupSetting(key, SettingType.INT, JsonPrimitive(value))
        is Long -> BackupSetting(key, SettingType.LONG, JsonPrimitive(value))
        is Float -> BackupSetting(key, SettingType.FLOAT, JsonPrimitive(value))
        is Double -> BackupSetting(key, SettingType.DOUBLE, JsonPrimitive(value))
        is String -> BackupSetting(key, SettingType.STRING, JsonPrimitive(value))
        is Set<*> -> if (value.all { it is String }) {
            BackupSetting(key, SettingType.STRING_SET, JsonArray(value.map { JsonPrimitive(it as String) }.sortedBy { it.content }))
        } else null
        else -> null
    }

    /** The value to store, typed by [BackupSetting.type]; null for unknown types or values that don't fit. */
    fun decode(s: BackupSetting): Any? {
        if (s.type == SettingType.STRING_SET) {
            val arr = s.value as? JsonArray ?: return null
            return arr.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }.toSet()
        }
        val p = s.value as? JsonPrimitive ?: return null
        return when (s.type) {
            SettingType.BOOLEAN -> p.takeUnless { it.isString }?.booleanOrNull
            SettingType.INT -> p.takeUnless { it.isString }?.intOrNull
            SettingType.LONG -> p.takeUnless { it.isString }?.longOrNull
            SettingType.FLOAT -> p.takeUnless { it.isString }?.floatOrNull
            SettingType.DOUBLE -> p.takeUnless { it.isString }?.doubleOrNull
            SettingType.STRING -> p.takeIf { it.isString }?.content
            else -> null
        }
    }

    /** Portable settings of a stored map, sorted by key (stable files). */
    fun export(values: Map<String, Any>): List<BackupSetting> =
        values.filterKeys(::isPortable).mapNotNull { (k, v) -> encode(k, v) }.sortedBy { it.key }

    /** Portable settings of a backup with their typed values; broken ones and ones that don't fit ([checked]) are left out. */
    fun import(settings: List<BackupSetting>): Map<String, Any> =
        settings.filter { isPortable(it.key) }.mapNotNull { s -> decode(s)?.let { checked(s.key, it) }?.let { s.key to it } }.toMap()
}
