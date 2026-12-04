package app.tessera.launcher.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * JVM guard against wiping users' layouts:
 * - every released schema (app/schemas/released-schemas.txt) still has its exported json with the
 *   same identityHash (i.e. nobody changed entities without bumping the version);
 * - the current version is >= every released version and its schema json exists;
 * - every step from each released version up to the current one has a migration
 *   (manual [TesseraDatabase.MIGRATIONS] or an @AutoMigration on the database).
 */
class SchemaGuardTest {
    private val schemaDir = File("schemas/${TesseraDatabase::class.java.name}")
    private val released = File("schemas/released-schemas.txt").readLines()
        .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        .associate { line -> line.substringBefore('=').toInt() to line.substringAfter('=') }

    private fun identityHash(version: Int): String {
        val f = File(schemaDir, "$version.json")
        assertTrue("missing exported schema $f", f.exists())
        return Regex("\"identityHash\"\\s*:\\s*\"([a-f0-9]+)\"").find(f.readText())!!.groupValues[1]
    }

    // @Database has CLASS retention, so read the version from the source.
    private val dbSource = File("src/main/java/app/tessera/launcher/data/db/TesseraDatabase.kt").readText()
    private val current = Regex("version\\s*=\\s*(\\d+)").find(dbSource)!!.groupValues[1].toInt()

    @Test
    fun releasedSchemasAreUnchanged() {
        assertTrue("released-schemas.txt is empty", released.isNotEmpty())
        released.forEach { (v, hash) ->
            assertEquals("Schema v$v shipped already and must not change; bump the version and add a migration", hash, identityHash(v))
        }
    }

    @Test
    fun everyReleasedVersionHasAMigrationPathToCurrent() {
        assertTrue("current version $current is lower than a released one", released.keys.all { it <= current })
        identityHash(current)
        val auto = Regex("AutoMigration\\(\\s*from\\s*=\\s*(\\d+)\\s*,\\s*to\\s*=\\s*(\\d+)").findAll(dbSource)
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
        val manual = TesseraDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        val steps = (auto + manual).toSet()
        for (from in released.keys.minOrNull()!! until current) {
            if (steps.none { it.first == from && it.second == from + 1 } && steps.none { it.first == from && it.second > from + 1 })
                fail("No migration from v$from (to v${from + 1}); add an AutoMigration or a Migration")
        }
    }
}
