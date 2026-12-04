package app.tessera.logic.nova

import app.tessera.logic.neo.ImportedItem
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Runs the Nova parser + mapper against a real backup if one is present in `docs/fixtures/private/`
 * (git-ignored, never committed). Skipped otherwise. Prints only counts and structure (table and
 * column names, pref keys, group types) — never app names or labels.
 */
class NovaRealBackupTest {

    private fun backups(): List<File> {
        val dir = listOf(File("../docs/fixtures/private"), File("docs/fixtures/private")).firstOrNull { it.isDirectory }
        return dir?.listFiles { f -> f.name.endsWith(".novabackup") }?.sortedBy { it.name }.orEmpty()
    }

    @Test
    fun realBackupsParseAndMap() {
        val files = backups()
        assumeTrue("no private Nova backup present – skipped", files.isNotEmpty())
        for (f in files) {
            val zip = f.inputStream().use { NovaZip.read(it) }
            assertNotNull("a launcher DB in the zip", zip.db)
            val (backup, columns) = JdbcSql.withDb(zip.db!!) { db ->
                val b = NovaDbParser.read(db, zip.prefs)
                val cols = b.tables.sorted().associateWith { t ->
                    db.query("PRAGMA table_info($t)").mapNotNull { it["name"] as? String }
                }
                b to cols
            }
            val layout = NovaImportMapper.map(backup)

            val folders = layout.pages.flatMap { p -> p.items.map { it.item } }.plus(layout.dock).filterIsInstance<ImportedItem.Folder>()
            layout.pages.forEach { p -> p.items.forEach { assertTrue("in grid", it.cellX + it.spanX <= p.columns && it.cellY + it.spanY <= p.rows) } }

            println("[${f.name}] entries=${zip.entryNames} db=${zip.dbEntry} wal=${zip.dbWal != null} prefs=${zip.prefsEntry}")
            columns.forEach { (t, c) -> println("  table $t: $c") }
            println("  prefKeys=${zip.prefs.keys.sorted()}")
            println("  grid prefs: desktop_grid=${zip.prefs["desktop_grid"]} rows=${zip.prefs["desktop_grid_rows"]} cols=${zip.prefs["desktop_grid_cols"]} " +
                "dock=${zip.prefs["dock_grid_cols"]} dockPages=${zip.prefs["dock_pages_count"]} drawer=${zip.prefs["drawer_grid"]} default=${zip.prefs["desktop_default_page"]}")
            println("  favorites=${backup.favorites.size} itemTypes=${backup.favorites.groupingBy { it.itemType }.eachCount()} " +
                "containers=${backup.favorites.groupingBy { if (it.container >= 0) "folder" else it.container.toString() }.eachCount()} " +
                "novaFlags=${backup.favorites.groupingBy { it.novaFlags }.eachCount()} screenOrder=${backup.screenOrder?.size}")
            println("  groups: types=${backup.drawerGroups.map { it.groupType }} hideApps=${backup.drawerGroups.map { it.hideApps }} " +
                "appgroups=${backup.appGroups.size} allapps=${backup.allApps.size} allappsHidden=${backup.allApps.count { it.hidden == true }}")
            println("  layout: pages=${layout.pages.size} grid=${layout.pages.firstOrNull()?.let { "${it.columns}x${it.rows}" }} " +
                "pageItems=${layout.pages.map { it.items.size }} dock=${layout.dock.size}/${layout.dockColumns} folders=${folders.size} " +
                "folderChildren=${folders.sumOf { it.children.size }} tabs=${layout.tabs.size} tabApps=${layout.tabs.map { it.apps.size }} " +
                "origins=${layout.tabs.map { it.origin }} hidden=${layout.hiddenApps.size} labels=${layout.customLabels.size} " +
                "home=${layout.homePageIndex} conflicts=${layout.tabConflicts.size} skipped=${layout.skipped.size}")
            layout.skipped.groupingBy { it.split(' ').take(2).joinToString(" ") }.eachCount()
                .forEach { (kind, n) -> println("  skipped: $kind… x$n") }
        }
    }
}
