package app.tessera.logic.neo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * Runs the parser + mapper against a real NeoLauncher backup if one is present in
 * `docs/fixtures/private/` (git-ignored, never committed). Skipped otherwise.
 * Prints only counts — never app names.
 */
class NeoRealBackupTest {

    private fun backups(): List<File> {
        val dir = listOf(File("../docs/fixtures/private"), File("docs/fixtures/private")).firstOrNull { it.isDirectory }
        return dir?.listFiles { f -> f.name.endsWith(".zbk") }?.sortedBy { it.name }.orEmpty()
    }

    private fun readFavorites(bytes: ByteArray): List<NeoFavoriteRow> {
        val tmp = File.createTempFile("neo-test", ".db").apply { deleteOnExit(); writeBytes(bytes) }
        DriverManager.getConnection("jdbc:sqlite:${tmp.path}").use { c ->
            c.createStatement().executeQuery("SELECT * FROM favorites").use { rs ->
                val cols = (1..rs.metaData.columnCount).map { rs.metaData.getColumnName(it) }.toSet()
                fun int(n: String, d: Int = 0) = if (n in cols) rs.getInt(n).let { if (rs.wasNull()) d else it } else d
                fun long(n: String) = if (n in cols) rs.getLong(n) else 0L
                fun str(n: String) = if (n in cols) rs.getString(n) else null
                val out = ArrayList<NeoFavoriteRow>()
                while (rs.next()) out += NeoFavoriteRow(
                    long("_id"), str("title"), str("intent"), long("container"), long("screen"),
                    int("cellX"), int("cellY"), int("spanX", 1), int("spanY", 1), int("itemType"),
                    str("appWidgetProvider"), long("profileId"), int("rank"),
                )
                return out
            }
        }
    }

    private fun lastModified(zip: NeoZipContents): Map<String, Long> = zip.workspaceDbNames.associateWith { name ->
        val tmp = File.createTempFile("neo-test", ".db").apply { deleteOnExit(); writeBytes(zip.databases.getValue(name)) }
        DriverManager.getConnection("jdbc:sqlite:${tmp.path}").use { c ->
            c.createStatement().executeQuery("SELECT max(modified) FROM favorites").use { rs -> if (rs.next()) rs.getLong(1) else 0L }
        }
    }

    @Test
    fun realBackupsParseAndMap() {
        val files = backups()
        assumeTrue("no private Neo backup present – skipped", files.isNotEmpty())
        for (f in files) {
            val zip = f.inputStream().use { NeoZip.read(it) }
            assertNotNull("meta", zip.meta)
            assertTrue("prefs parsed", zip.prefs.isNotEmpty())

            val all = zip.workspaceDbNames.associateWith { readFavorites(zip.databases.getValue(it)) }
            val counts = all.mapValues { it.value.size }
            val chosen = NeoImportMapper.chooseDatabase(zip.workspaceDbNames, zip.prefs, counts, lastModified(zip))
            assertNotNull("a workspace DB is chosen", chosen)
            val rows = readFavorites(zip.databases.getValue(chosen!!))
            val layout = NeoImportMapper.map(NeoBackup(zip.meta, rows, zip.prefs, zip.legacyPrefs))

            // every desktop/dock/folder row is either mapped or explained in `skipped`
            val folders = layout.pages.flatMap { p -> p.items.map { it.item } }.plus(layout.dock).filterIsInstance<ImportedItem.Folder>()
            val folderChildren = folders.sumOf { it.children.size }
            val mappedTop = layout.pages.sumOf { it.items.size } + layout.dock.size
            val topRows = rows.count { it.container == NeoFavoriteRow.CONTAINER_DESKTOP || it.container == NeoFavoriteRow.CONTAINER_HOTSEAT }
            val childRows = rows.count { it.container > 0 }
            assertTrue("no unreadable groups JSON", layout.skipped.none { it is ImportNote.UnreadableDrawerGroups })
            assertEquals("folder children all mapped", childRows, folderChildren + layout.skipped.count { it is ImportNote.NestedFolder || it is ImportNote.AppWithoutComponent })
            assertTrue("top-level rows mapped or skipped", mappedTop <= topRows)
            layout.pages.forEach { p -> p.items.forEach { assertTrue("in grid", it.cellX + it.spanX <= p.columns && it.cellY + it.spanY <= p.rows) } }

            println(
                "[${f.name}] contents=${zip.meta?.contents} dbs=${zip.workspaceDbNames.size} chosen=$chosen rows=${rows.size} " +
                    "pages=${layout.pages.size} grid=${layout.pages.firstOrNull()?.let { "${it.columns}x${it.rows}" }} " +
                    "pageItems=${layout.pages.map { it.items.size }} dock=${layout.dock.size}/${layout.dockColumns} " +
                    "folders=${folders.size} folderChildren=$folderChildren widgets=${layout.pages.sumOf { p -> p.items.count { it.item is ImportedItem.Widget } }} " +
                    "tabs=${layout.tabs.size} tabApps=${layout.tabs.map { it.apps.size }} tabOrigins=${layout.tabs.map { it.origin }} " +
                    "hideFromAll=${layout.tabs.map { it.hideFromAllApps }} hidden=${layout.hiddenApps.size} labels=${layout.customLabels.size} " +
                    "drawerCols=${layout.drawerColumns} neoDefaultPage=${zip.prefs["desktop_default_page"]} homePageIndex=${layout.homePageIndex} tabConflicts=${layout.tabConflicts.size} skipped=${layout.skipped.size} prefKeys=${zip.prefs.size} legacyKeys=${zip.legacyPrefs.size}",
            )
            layout.skipped.groupingBy { it::class.simpleName }.eachCount()
                .forEach { (kind, n) -> println("  skipped: $kind… x$n") }
        }
    }
}
