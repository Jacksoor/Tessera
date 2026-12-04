package app.tessera.logic.nova

import app.tessera.logic.neo.ImportNote
import app.tessera.logic.neo.ImportedItem
import app.tessera.logic.neo.ImportedTabOrigin
import app.tessera.logic.neo.NeoComponent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NovaImportTest {

    private fun fixture(): File =
        listOf(File("../docs/fixtures/nova-sample.novabackup"), File("docs/fixtures/nova-sample.novabackup")).first { it.isFile }

    private fun readFixture(): NovaBackup {
        val zip = fixture().inputStream().use { NovaZip.read(it) }
        return JdbcSql.withDb(zip.db!!) { NovaDbParser.read(it, zip.prefs) }
    }

    private fun app(flat: String) = ImportedItem.App(NeoComponent(flat.substringBefore('/'), flat.substringAfter('/').let {
        if (it.startsWith('.')) flat.substringBefore('/') + it else it
    }))

    private fun intent(cmp: String) = "#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;component=$cmp;end"

    private fun row(id: Long, container: Long, screen: Long, x: Int, y: Int, type: Int = 0, cmp: String? = null, rank: Int = -1, title: String? = null) =
        NovaFavoriteRow(id, title, cmp?.let(::intent), container, screen, x, y, 1, 1, type, rank = rank)

    // ------------------------------------------------------------------ fixture end to end

    @Test
    fun zipPicksDbAndPrefs() {
        val zip = fixture().inputStream().use { NovaZip.read(it) }
        assertEquals("nova.db", zip.dbEntry)
        assertEquals("nova.xml", zip.prefsEntry)
        assertEquals("6x5 subgrid", zip.prefs["desktop_grid"])
        assertTrue("supportDetails.txt" in zip.entryNames)
    }

    @Test
    fun fixtureTablesAndRows() {
        val b = readFixture()
        assertTrue(b.tables.containsAll(listOf("favorites", "drawer_groups", "appgroups", "allapps")))
        assertNull("no workspaceScreens in Nova 8", b.screenOrder)
        assertFalse("sentinel row without container is dropped", b.favorites.any { it.id == 0L })
        assertEquals(4, b.drawerGroups.size)
        assertEquals(9, b.appGroups.size)
        assertEquals(2, b.favorites.first { it.id == 10L }.novaFlags)
        assertTrue("profileId -1 means the main user", b.favorites.all { it.profileId == 0L })
        assertTrue(b.favorites.first { it.id == 9L }.halfCell)
        assertTrue("REAL 1.5 span", b.favorites.first { it.id == 3L }.halfCell)
        assertFalse(b.favorites.first { it.id == 1L }.halfCell)
    }

    @Test
    fun fixtureMapsToLayout() {
        val l = NovaImportMapper.map(readFixture())
        // pages: sparse screen ids 3, 7 → two pages; Nova grid "6x5" = 6 rows, 5 columns
        assertEquals(2, l.pages.size)
        assertEquals(5, l.pages[0].columns)
        assertEquals(6, l.pages[0].rows)
        val p0 = l.pages[0].items
        assertEquals(5, p0.size)
        val widget = p0.first { it.item is ImportedItem.Widget }
        assertEquals(4, widget.spanX); assertEquals(2, widget.spanY) // 1.5 rows rounded up
        val half = p0.first { (it.item as? ImportedItem.App)?.component?.packageName == "com.android.settings" }
        assertEquals(4 to 2, half.cellX to half.cellY) // y 2.5 → row 2 (free)
        assertTrue(l.skipped.contains(ImportNote.MovedToWholeCell(2)))
        val folder = p0.map { it.item }.filterIsInstance<ImportedItem.Folder>().single()
        assertEquals("Google", folder.title)
        // by rank: Maps(0), Gmail(1), Photos(2), missing(3)
        assertEquals(
            listOf("com.google.android.apps.maps", "com.google.android.gm", "com.google.android.apps.photos", "com.example.not.installed"),
            folder.children.map { (it as ImportedItem.App).component.packageName },
        )
        // page 2: YouTube (custom title), Tools folder; the Nova action is skipped
        assertEquals(2, l.pages[1].items.size)
        assertTrue(l.skipped.any { it is ImportNote.LauncherAction })
        assertEquals("Tube", l.customLabels[NeoComponent("com.google.android.youtube", "com.google.android.youtube.app.honeycomb.Shell\$HomeActivity")])
        // default page 1 is an index → second page
        assertEquals(1, l.homePageIndex)

        // dock: page 0 in slot order, page 1 reported
        assertEquals(listOf("com.google.android.dialer", "com.google.android.apps.messaging", "com.android.chrome"),
            l.dock.map { (it as ImportedItem.App).component.packageName })
        assertEquals(5, l.dockColumns)
        assertTrue(l.skipped.any { it is ImportNote.FurtherDockPages })
        assertEquals(5, l.drawerColumns)

        // drawer groups in tabOrder (Nova's own Apps tab and the -100 index are left out);
        // members from favorites (group 1) or appgroups (2, 3)
        assertEquals(listOf("Organise", "Media", "Utilities"), l.tabs.map { it.name })
        assertEquals(listOf(true, false, true), l.tabs.map { it.hideFromAllApps })
        assertEquals(ImportedTabOrigin.DRAWER_FOLDER, l.tabs[2].origin)
        assertEquals(2, l.tabs[0].apps.size)
        assertEquals(3, l.tabs[1].apps.size)
        assertTrue("#-1 user suffix maps to the main user", l.tabs[1].apps.all { it.userSerial == 0L })
        // Calendar is in Organise and Media → kept in Organise
        assertEquals(1, l.tabConflicts.size)
        assertEquals("Organise", l.tabConflicts.single().keptIn)

        // allapps: hidden flag, titles as label candidates
        assertEquals(setOf("com.google.android.apps.maps"), l.hiddenApps.map { it.packageName }.toSet())
        assertEquals("My files", l.customLabels[NeoComponent("com.google.android.documentsui", "com.android.documentsui.LauncherActivity")])
    }

    // ------------------------------------------------------------------ mapper details

    @Test
    fun gridFromSeparateKeysWins() {
        assertEquals(4 to 7, NovaImportMapper.desktopGrid(mapOf("desktop_grid" to "6x5", "desktop_grid_cols" to 4, "desktop_grid_rows" to 7)))
        assertEquals(5 to 6, NovaImportMapper.desktopGrid(mapOf("desktop_grid" to "6x5 subgrid")))
        assertEquals(null to null, NovaImportMapper.desktopGrid(emptyMap()))
    }

    @Test
    fun gridGrowsToFitItems() {
        val b = NovaBackup(listOf(row(1, -100, 1, 5, 6, cmp = "a.b/.C")), prefs = mapOf("desktop_grid" to "5x5"))
        val l = NovaImportMapper.map(b)
        assertEquals(6, l.pages[0].columns)
        assertEquals(7, l.pages[0].rows)
        assertTrue(l.skipped.any { it is ImportNote.GridEnlarged })
    }

    @Test
    fun workspaceScreensOrderIsUsed() {
        val b = NovaBackup(
            listOf(row(1, -100, 10, 0, 0, cmp = "a.b/.First"), row(2, -100, 20, 0, 0, cmp = "a.b/.Second")),
            screenOrder = listOf(20, 10),
            prefs = mapOf("desktop_default_page" to 20),
        )
        val l = NovaImportMapper.map(b)
        assertEquals("a.b.Second", (l.pages[0].items[0].item as ImportedItem.App).component.className)
        // 20 is not a valid index → treated as a screen id
        assertEquals(0, l.homePageIndex)
    }

    @Test
    fun folderWithoutRankUsesCellOrder() {
        val b = NovaBackup(listOf(
            row(1, -100, 0, 0, 0, type = NovaFavoriteRow.TYPE_FOLDER, title = "F"),
            row(2, 1, 0, 1, 0, cmp = "a.b/.Two"),
            row(3, 1, 0, 0, 1, cmp = "a.b/.Three"),
            row(4, 1, 0, 0, 0, cmp = "a.b/.One"),
        ))
        val f = NovaImportMapper.map(b).pages[0].items[0].item as ImportedItem.Folder
        assertEquals(listOf("a.b.One", "a.b.Two", "a.b.Three"), f.children.map { (it as ImportedItem.App).component.className })
    }

    @Test
    fun deepShortcutsWidgetsAndUnknownTypes() {
        val b = NovaBackup(listOf(
            NovaFavoriteRow(1, "Pin", "#Intent;action=android.intent.action.MAIN;package=a.b;S.shortcut_id=s1;end", -100, 0, 0, 0, itemType = 6),
            NovaFavoriteRow(2, null, null, -100, 0, 1, 0, 2, 2, itemType = 4, appWidgetProvider = "a.b/.W"),
            NovaFavoriteRow(3, "Odd", null, -100, 0, 0, 3, itemType = 99),
            NovaFavoriteRow(4, null, intent("a.b/.InDock"), -101, 0, 0, 0, itemType = 4, appWidgetProvider = "a.b/.W"),
        ))
        val l = NovaImportMapper.map(b)
        val items = l.pages[0].items.map { it.item }
        assertEquals(ImportedItem.DeepShortcut("a.b", "s1", "Pin", 0), items[0])
        assertTrue(items[1] is ImportedItem.Widget)
        assertTrue(l.skipped.any { it is ImportNote.UnsupportedItem && it.type == 99 })
        assertTrue(l.skipped.contains(ImportNote.WidgetInDock))
        assertTrue(l.dock.isEmpty())
    }

    @Test
    fun hiddenGroupBecomesHiddenApps() {
        val b = NovaBackup(
            favorites = emptyList(),
            drawerGroups = listOf(NovaDrawerGroup(5, "Hidden", "HIDDEN_APPS", 0, true)),
            appGroups = listOf(NovaAppGroupRow(5, "x.y/.Z#-1")),
        )
        val l = NovaImportMapper.map(b)
        assertTrue(l.tabs.isEmpty())
        assertEquals(setOf(NeoComponent("x.y", "x.y.Z")), l.hiddenApps)
    }

    @Test
    fun zipFindsPrefsUnderSharedPrefsAndRejectsNonZip() {
        val bytes = ByteArrayOutputStream().also { bo ->
            ZipOutputStream(bo).use { z ->
                z.putNextEntry(ZipEntry("databases/nova.db")); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
                z.putNextEntry(ZipEntry("shared_prefs/com.teslacoilsw.launcher_preferences.xml"))
                z.write("<map><int name=\"dock_grid_cols\" value=\"6\" /></map>".toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        val zip = NovaZip.read(ByteArrayInputStream(bytes))
        assertEquals("databases/nova.db", zip.dbEntry)
        assertEquals(6, zip.prefs["dock_grid_cols"])
        val err = runCatching { NovaZip.read(ByteArrayInputStream("not a zip".toByteArray())) }.exceptionOrNull()
        assertTrue(err is IllegalArgumentException)
    }

    @Test
    fun halfCellItemsTakeTheNearestFreeCell() {
        fun r(id: Long, x: Int, y: Int, half: Boolean) =
            NovaFavoriteRow(id, null, intent("a.b/.A$id"), -100, 0, x, y, 1, 1, 0, halfCell = half)
        // whole-cell item at (1,1); a half-cell item floored onto the same cell moves next to it
        val l = NovaImportMapper.map(NovaBackup(listOf(r(2, 1, 1, true), r(1, 1, 1, false)), prefs = mapOf("desktop_grid" to "4x4")))
        val byClass = l.pages[0].items.associate { (it.item as ImportedItem.App).component.className to (it.cellX to it.cellY) }
        assertEquals(1 to 1, byClass["a.b.A1"])
        val moved = byClass.getValue("a.b.A2")
        assertEquals(1, Math.abs(moved.first - 1) + Math.abs(moved.second - 1))
        assertEquals(4, l.pages[0].columns) // half-cell items never grow the grid
    }

    @Test
    fun fullPageReportsItemsWithoutRoom() {
        val rows = (0 until 5).map { NovaFavoriteRow(it.toLong(), "T$it", intent("a.b/.A$it"), -100, 0, 0, 0, 1, 1, 0, halfCell = true) }
        val l = NovaImportMapper.map(NovaBackup(rows, prefs = mapOf("desktop_grid" to "2x2")))
        assertEquals(4, l.pages[0].items.size)
        assertTrue(l.skipped.any { it is ImportNote.NoRoomOnPage })
    }

    @Test
    fun novaAppsTabIsNotATab() {
        val l = NovaImportMapper.map(NovaBackup(emptyList(), drawerGroups = listOf(NovaDrawerGroup(1, "Apps", "TAB_APPS", 1, false))))
        assertTrue(l.tabs.isEmpty())
    }
}
