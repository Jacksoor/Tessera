package app.tessera.launcher.data.settings

import app.tessera.logic.backup.BackupSettings
import app.tessera.logic.backup.SettingType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * A backup import checks each setting against [BackupSettings.KNOWN] (a value of another type
 * would crash the typed reads in [SettingsRepository]). Every typed key declared there must be
 * listed with the same type, so a new setting can't slip past the check.
 */
class BackupSettingsKeysTest {
    @Test fun everyTypedKeyIsKnownWithItsType() {
        val source = File("src/main/java/app/tessera/launcher/data/settings/SettingsRepository.kt").readText()
        val declared = Regex("""\b(boolean|int|long|float|double|string|stringSet)PreferencesKey\("([^"]+)"\)""")
            .findAll(source)
            .associate { m ->
                val type = when (m.groupValues[1]) {
                    "boolean" -> SettingType.BOOLEAN
                    "int" -> SettingType.INT
                    "long" -> SettingType.LONG
                    "float" -> SettingType.FLOAT
                    "double" -> SettingType.DOUBLE
                    "string" -> SettingType.STRING
                    else -> SettingType.STRING_SET
                }
                m.groupValues[2] to type
            }
            // the generic writer in replaceAll uses the same functions with a variable
            .filterKeys { !it.startsWith("x_") }
        assertEquals(declared, BackupSettings.KNOWN.mapValues { it.value.type })
    }
}
