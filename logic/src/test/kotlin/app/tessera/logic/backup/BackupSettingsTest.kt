package app.tessera.logic.backup

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSettingsTest {
    @Test fun everyTypeSurvives() {
        val values: Map<String, Any> = mapOf(
            "hide_app_labels" to true, "dock_columns" to 6, "big" to (1L shl 40), "icon_size_scale" to 1.1f, "x_custom" to "on",
            "d" to 0.25, "x_sensitive_reveal_side" to "left", "set" to setOf("b", "a"),
        )
        val back = BackupSettings.import(BackupSettings.export(values))
        assertEquals(values, back)
        assertEquals(Float::class.javaObjectType, back["icon_size_scale"]!!::class.javaObjectType)
        assertEquals(Int::class.javaObjectType, back["dock_columns"]!!::class.javaObjectType)
    }

    @Test fun deviceStateAndIdsStayOnThePhone() {
        val values: Map<String, Any> = mapOf(
            "onboarding_version" to 1, "x_home_screen_id" to "3", "x_tabs_hidden_from_all" to "4,5",
            "x_widget_scale_17" to "0.90", "x_folders_square_v1" to "done", "x_new_dot_cleanup_v1" to "done",
            "x_shake_reports" to "false", "x_sensitive_reveal_auth" to "true",
        )
        assertEquals(listOf("x_sensitive_reveal_auth", "x_shake_reports"), BackupSettings.export(values).map { it.key })
        assertFalse(BackupSettings.isPortable("x_widget_scale_3"))
        assertTrue(BackupSettings.isPortable("x_something_new"))
    }

    @Test fun knownKeysKeepTheirTypeAndRange() {
        val back = BackupSettings.import(listOf(
            // a string where the app reads an int would crash the settings flow: dropped
            BackupSetting("dock_columns", SettingType.STRING, JsonPrimitive("5")),
            BackupSetting("drawer_cols", SettingType.LONG, JsonPrimitive(5)),
            BackupSetting("home_rows", SettingType.INT, JsonPrimitive(0)),
            BackupSetting("home_cols", SettingType.INT, JsonPrimitive(99)),
            BackupSetting("icon_size_scale", SettingType.FLOAT, JsonPrimitive(5f)),
            BackupSetting("x_shake_reports", SettingType.BOOLEAN, JsonPrimitive(false)),
            BackupSetting("hide_app_labels", SettingType.BOOLEAN, JsonPrimitive(true)),
        ))
        assertEquals(mapOf("home_rows" to 2, "home_cols" to 10, "icon_size_scale" to 1.3f, "hide_app_labels" to true), back)
    }

    @Test fun mismatchedOrUnknownTypesAreSkipped() {
        assertNull(BackupSettings.decode(BackupSetting("a", SettingType.INT, JsonPrimitive("6"))))
        assertNull(BackupSettings.decode(BackupSetting("a", SettingType.STRING, JsonPrimitive(6))))
        assertNull(BackupSettings.decode(BackupSetting("a", "colour", JsonPrimitive("red"))))
        assertNull(BackupSettings.decode(BackupSetting("a", SettingType.INT, JsonPrimitive(1.5))))
        // the import never writes the phone's own keys, even when a file names them
        assertTrue(BackupSettings.import(listOf(BackupSetting("onboarding_version", SettingType.INT, JsonPrimitive(1)))).isEmpty())
    }
}
