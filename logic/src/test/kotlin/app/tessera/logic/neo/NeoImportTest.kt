package app.tessera.logic.neo

import app.tessera.logic.neo.NeoFavoriteRow.Companion.CONTAINER_DESKTOP
import app.tessera.logic.neo.NeoFavoriteRow.Companion.CONTAINER_HOTSEAT
import app.tessera.logic.util.MiniJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NeoImportTest {

    // --- tiny protobuf writer for DataStore fixtures ---
    private fun varint(out: ByteArrayOutputStream, v: Long) {
        var x = v
        while (true) {
            if (x and 0x7fL.inv() == 0L) { out.write(x.toInt()); return }
            out.write(((x and 0x7f) or 0x80).toInt()); x = x ushr 7
        }
    }
    private fun lenField(out: ByteArrayOutputStream, field: Int, bytes: ByteArray) {
        varint(out, ((field shl 3) or 2).toLong()); varint(out, bytes.size.toLong()); out.write(bytes)
    }
    private fun pbValue(v: Any): ByteArray {
        val o = ByteArrayOutputStream()
        when (v) {
            is Boolean -> { varint(o, 1L shl 3); varint(o, if (v) 1 else 0) }
            is Int -> { varint(o, 3L shl 3); varint(o, v.toLong()) }
            is String -> lenField(o, 5, v.toByteArray())
            is Set<*> -> {
                val s = ByteArrayOutputStream()
                v.forEach { lenField(s, 1, (it as String).toByteArray()) }
                lenField(o, 6, s.toByteArray())
            }
            is Float -> { varint(o, (2L shl 3) or 5); val b = v.toRawBits(); for (k in 0 until 4) o.write((b ushr (8 * k)) and 0xff) }
        }
        return o.toByteArray()
    }
    private fun dataStore(map: Map<String, Any>): ByteArray {
        val out = ByteArrayOutputStream()
        map.forEach { (k, v) ->
            val e = ByteArrayOutputStream()
            lenField(e, 1, k.toByteArray())
            lenField(e, 2, pbValue(v))
            lenField(out, 1, e.toByteArray())
        }
        return out.toByteArray()
    }

    private val tabsJson = """
        {"version":2,"tabs":[
          {"type":"profile{\"matchesAll\":true}}","title":"Apps"},
          {"type":"2","title":"Games","color":"#ff4caf50","hideFromAllApps":true,
           "items":["com.supercell.clashroyale/com.supercell.clashroyale.GameApp#0","org.chess/.Main#0"]},
          {"type":"2","title":"Work","hideFromAllApps":false,"items":["com.slack/com.slack.Main#10"]},
          {"type":"4","title":"Pot","potName":"TOOLS"}
        ]}
    """.trimIndent()

    private fun app(pkg: String, cls: String) =
        "#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;launchFlags=0x10200000;component=$pkg/$cls;end"

    private val rows = listOf(
        // screen ids 7 and 3 -> pages ordered 3, 7
        NeoFavoriteRow(1, "Clock", app("com.google.android.deskclock", "com.android.deskclock.DeskClock"), CONTAINER_DESKTOP, 7, 1, 2, 1, 1, 0),
        NeoFavoriteRow(2, "Maps", app("com.google.android.apps.maps", ".Main"), CONTAINER_DESKTOP, 3, 0, 0, 1, 1, 0),
        NeoFavoriteRow(3, "Social", null, CONTAINER_DESKTOP, 3, 2, 4, 1, 1, 2),
        NeoFavoriteRow(4, null, app("org.telegram.messenger", "org.telegram.ui.LaunchActivity"), 3, -1, 0, 0, 1, 1, 0, rank = 1),
        NeoFavoriteRow(5, null, app("com.whatsapp", ".Main"), 3, -1, 0, 0, 1, 1, 0, rank = 0),
        NeoFavoriteRow(6, "Shortcut", "#Intent;action=android.intent.action.MAIN;package=com.foo;S.shortcut_id=abc%20d;end", 3, -1, 0, 0, 1, 1, 6, rank = 2),
        NeoFavoriteRow(7, null, null, CONTAINER_DESKTOP, 3, 0, 1, 4, 2, 4, appWidgetProvider = "com.weather/.Widget"),
        NeoFavoriteRow(8, null, app("com.android.chrome", "com.google.android.apps.chrome.Main"), CONTAINER_HOTSEAT, 1, 1, 0, 1, 1, 0),
        NeoFavoriteRow(9, "Dock folder", null, CONTAINER_HOTSEAT, 0, 0, 0, 1, 1, 2),
        NeoFavoriteRow(10, null, app("a.b", "a.b.C"), 9, -1, 0, 0, 1, 1, 0, rank = 0),
        NeoFavoriteRow(11, null, app("a.c", "a.c.D"), 9, -1, 0, 0, 1, 1, 0, rank = 1, profileId = 10),
        NeoFavoriteRow(12, "Pair", null, CONTAINER_DESKTOP, 7, 0, 0, 1, 1, 10),
        NeoFavoriteRow(13, null, app("x.y", "x.y.Z"), -102, 0, 0, 0, 1, 1, 0),
    )

    private val prefs = mapOf<String, Any>(
        "desktop_grid_columns" to 5,
        "desktop_grid_rows" to 6,
        "dock_columns" to 5,
        "drawer_grid_columns" to 5,
        "desktop_labels_hide" to true,
        "pref_drawer_tabs" to tabsJson,
        "drawer_hidden_apps" to setOf("com.hidden/.A#0", "com.hidden2/com.hidden2.B"),
        "drawer_protected_apps" to setOf("com.secret/.S#0"),
        "some_float" to 1.5f,
    )

    private val legacyXml = """
        <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
        <map>
            <string name="app_name_map">{&quot;com.whatsapp/com.whatsapp.Main#0&quot;:&quot;WA&quot;}</string>
            <int name="x" value="3" />
            <boolean name="b" value="true" />
            <set name="s"><string>one</string><string>two</string></set>
        </map>
    """.trimIndent()

    @Test
    fun dataStoreRoundTrip() {
        val parsed = DataStorePrefsParser.parse(dataStore(prefs))
        assertEquals(5, parsed["desktop_grid_columns"])
        assertEquals(true, parsed["desktop_labels_hide"])
        assertEquals(tabsJson, parsed["pref_drawer_tabs"])
        assertEquals(setOf("com.hidden/.A#0", "com.hidden2/com.hidden2.B"), parsed["drawer_hidden_apps"])
        assertEquals(1.5f, parsed["some_float"])
    }

    @Test
    fun legacyXml() {
        val m = SharedPrefsXmlParser.parse(legacyXml.toByteArray())
        assertEquals("{\"com.whatsapp/com.whatsapp.Main#0\":\"WA\"}", m["app_name_map"])
        assertEquals(3, m["x"])
        assertEquals(true, m["b"])
        assertEquals(setOf("one", "two"), m["s"])
    }

    @Test
    fun stringsHelpers() {
        assertEquals(NeoComponent("a.b", "a.b.C", 10), NeoStrings.parseComponentKey("a.b/.C#10"))
        assertEquals(NeoComponent("a.b", "x.Y", 0), NeoStrings.parseComponentKey("a.b/x.Y"))
        assertNull(NeoStrings.parseComponentKey("garbage"))
        assertEquals("abc d", NeoStrings.intentExtras(rows[5].intent!!)["S.shortcut_id"])
        assertEquals(NeoMetaParser.parse("""[1,"My backup",3,"24-11-2026 20:00:00"]"""),
            NeoBackupMeta(1, "My backup", 3, "24-11-2026 20:00:00"))
        assertEquals(listOf(1L, 2.5, "x", null, true), MiniJson.parse("""[1, 2.5, "x", null, true]"""))
    }

    @Test
    fun chooseDb() {
        val names = listOf("launcher_5_4_4.db", "launcher_6_5_5.db", "NeoLauncher.db")
        assertEquals("launcher_6_5_5.db", NeoImportMapper.chooseDatabase(names, prefs))
        assertEquals("launcher_5_4_4.db", NeoImportMapper.chooseDatabase(names, emptyMap()))
        assertEquals("launcher_6_5_5.db", NeoImportMapper.chooseDatabase(listOf("launcher_7_7_7.db", "launcher_6_5_5.db"), emptyMap(), mapOf("launcher_6_5_5.db" to 40, "launcher_7_7_7.db" to 3)))
        // stale name after a grid change: most recently modified wins over row count
        assertEquals("launcher_5_4_4.db", NeoImportMapper.chooseDatabase(listOf("launcher_5_4_4.db", "launcher_6_4_5.db"),
            mapOf("desktop_grid_rows" to 9, "desktop_grid_columns" to 5, "dock_columns" to 5),
            mapOf("launcher_6_4_5.db" to 40, "launcher_5_4_4.db" to 5), mapOf("launcher_6_4_5.db" to 10L, "launcher_5_4_4.db" to 20L)))
    }

    @Test
    fun mapsLayout() {
        val layout = NeoImportMapper.map(NeoBackup(null, rows, prefs, SharedPrefsXmlParser.parse(legacyXml.toByteArray())))
        assertEquals(2, layout.pages.size)
        val p0 = layout.pages[0]
        assertEquals(5, p0.columns); assertEquals(6, p0.rows)
        val maps = p0.items.first { (it.item as? ImportedItem.App)?.component?.packageName == "com.google.android.apps.maps" }
        assertEquals("com.google.android.apps.maps.Main", (maps.item as ImportedItem.App).component.className)
        val widget = p0.items.first { it.item is ImportedItem.Widget }
        assertEquals(4, widget.spanX); assertEquals(2, widget.spanY)
        val folder = p0.items.first { it.item is ImportedItem.Folder }.item as ImportedItem.Folder
        assertEquals("Social", folder.title)
        // ordered by rank: whatsapp(0), telegram(1), shortcut(2)
        assertEquals("com.whatsapp", (folder.children[0] as ImportedItem.App).component.packageName)
        assertEquals("org.telegram.messenger", (folder.children[1] as ImportedItem.App).component.packageName)
        assertEquals(ImportedItem.DeepShortcut("com.foo", "abc d", "Shortcut", 0), folder.children[2])
        // page 2 (screen 7): clock only, app pair skipped
        assertEquals(1, layout.pages[1].items.size)
        assertTrue(layout.skipped.any { it is ImportNote.AppPair })
        assertTrue(layout.skipped.any { it is ImportNote.OtherContainers })

        // dock: folder at 0, chrome at 1
        assertEquals(2, layout.dock.size)
        val dockFolder = layout.dock[0] as ImportedItem.Folder
        assertEquals(listOf("a.b", "a.c"), dockFolder.children.map { (it as ImportedItem.App).component.packageName })
        assertEquals(10L, (dockFolder.children[1] as ImportedItem.App).component.userSerial)
        assertEquals("com.android.chrome", (layout.dock[1] as ImportedItem.App).component.packageName)
        assertEquals(5, layout.dockColumns)
        assertEquals(5, layout.drawerColumns)
        assertEquals(true, layout.hideDesktopLabels)
        assertNull(layout.hideDrawerLabels)
    }

    @Test
    fun mapsTabsHiddenLabels() {
        val layout = NeoImportMapper.map(NeoBackup(null, rows, prefs, SharedPrefsXmlParser.parse(legacyXml.toByteArray())))
        // the protected-apps tab has no name of its own: the app names it in the user's language
        assertEquals(listOf("Games", "Work", "Pot", ""), layout.tabs.map { it.name })
        assertTrue(layout.tabs[3].isUntitled)
        val named = NeoImportMapper.nameUntitled(layout) { if (it == ImportedTabOrigin.PROTECTED_APPS) "Privat" else "Tab" }
        assertEquals(listOf("Games", "Work", "Pot", "Privat"), named.tabs.map { it.name })
        val games = layout.tabs[0]
        assertEquals(listOf("com.supercell.clashroyale", "org.chess"), games.apps.map { it.packageName })
        assertEquals("org.chess.Main", games.apps[1].className)
        assertEquals("#ff4caf50", games.color)
        assertFalse(layout.tabs[1].hideFromAllApps)
        assertEquals(10L, layout.tabs[1].apps.single().userSerial)
        assertEquals(ImportedTabOrigin.FLOWERPOT, layout.tabs[2].origin)
        val priv = layout.tabs[3]
        assertTrue(priv.sensitive); assertFalse(priv.selectedByDefault)
        assertEquals(setOf("com.hidden", "com.hidden2"), layout.hiddenApps.map { it.packageName }.toSet())
        assertEquals("WA", layout.customLabels[NeoComponent("com.whatsapp", "com.whatsapp.Main", 0)])
    }

    @Test
    fun defaultPageMapsToImportedPage() {
        // screens 3 and 7 -> pages 0, 1; Neo index 1 = screen 7 = page 1
        assertEquals(1, NeoImportMapper.map(NeoBackup(null, rows, prefs + ("desktop_default_page" to 1))).homePageIndex)
        assertEquals(0, NeoImportMapper.map(NeoBackup(null, rows, prefs + ("desktop_default_page" to 0))).homePageIndex)
        assertNull(NeoImportMapper.map(NeoBackup(null, rows, prefs + ("desktop_default_page" to 5))).homePageIndex)
        assertNull(NeoImportMapper.map(NeoBackup(null, rows, prefs)).homePageIndex)
    }

    @Test
    fun conflictsKeepFirstTab() {
        val json = """{"version":2,"tabs":[
            {"type":"2","title":"A","items":["p/.X#0","p/.Y#0"]},
            {"type":"2","title":"B","items":["p/.X#0","p/.Z#0"]},
            {"type":"2","title":"C","items":["p/.X#0","p/.Z#0"]}]}"""
        val layout = NeoImportMapper.map(NeoBackup(null, emptyList(), mapOf("pref_drawer_tabs" to json)))
        assertEquals(2, layout.tabConflicts.size)
        val x = layout.tabConflicts.first { it.component.className == "p.X" }
        assertEquals("A", x.keptIn); assertEquals(listOf("B", "C"), x.removedFrom)
        val z = layout.tabConflicts.first { it.component.className == "p.Z" }
        assertEquals("B", z.keptIn); assertEquals(listOf("C"), z.removedFrom)
        // unresolved in layout.tabs; resolving only selected tabs (B, C) keeps X in B
        val (clean, _) = NeoImportMapper.resolveTabConflicts(layout.tabs.drop(1))
        assertEquals(listOf("p.X", "p.Z"), clean[0].apps.map { it.className })
        assertTrue(clean[1].apps.isEmpty())
    }

    @Test
    fun tabsFallBackToLegacyAndOldVersion() {
        val v1 = """{"tabs":[{"type":2,"title":"Old","items":["p/.A"]}]}"""
        val layout = NeoImportMapper.map(NeoBackup(null, emptyList(), emptyMap(), mapOf("pref_drawer_tabs" to v1)))
        assertEquals("Old", layout.tabs.single().name)
        assertTrue(layout.pages.isEmpty())
        assertEquals(4, layout.dockColumns)
    }

    @Test
    fun readsZip() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            put("lcbkp", """[1,"b",3,"24-11-2026 20:00:00"]""".toByteArray())
            put("launcher_6_5_5.db", byteArrayOf(1, 2, 3))
            put("NeoLauncher.db", byteArrayOf(9))
            put("neo_launcher.preferences_pb", dataStore(prefs))
            put("com.android.launcher3.prefs.xml", legacyXml.toByteArray())
            put("../evil.db", byteArrayOf(6))
            put("wallpaper.png", byteArrayOf(0))
        }
        val c = NeoZip.read(ByteArrayInputStream(bos.toByteArray()))
        assertTrue(c.meta!!.hasHomeScreen && c.meta!!.hasSettings)
        assertEquals(listOf("launcher_6_5_5.db"), c.workspaceDbNames)
        assertEquals(6, c.prefs["desktop_grid_rows"])
        assertTrue("app_name_map" in c.legacyPrefs)
        assertEquals("launcher_6_5_5.db", NeoImportMapper.chooseDatabase(c.workspaceDbNames, c.prefs))
    }

    @Test
    fun untitledGroupsAreNamedByTheApp() {
        val groups = NeoImportMapper.parseGroups(
            """{"version":2,"tabs":[{"type":"2","items":["a.b/a.b.C"]},{"type":"2","title":"Work","items":["a.b/a.b.C"]}]}""",
            ImportedTabOrigin.DRAWER_FOLDER,
        )
        assertEquals(listOf("", "Work"), groups.map { it.name })
        val layout = NeoImportMapper.map(NeoBackup(null, emptyList(), emptyMap(), emptyMap())).copy(tabs = groups)
        val named = NeoImportMapper.nameUntitled(layout) { if (it == ImportedTabOrigin.DRAWER_FOLDER) "Ordner" else "Tab" }
        assertEquals(listOf("Ordner", "Work"), named.tabs.map { it.name })
        // the conflict (one app in both groups) names the tabs as they will be called
        assertEquals("Ordner", named.tabConflicts.single().keptIn)
        assertEquals(listOf("Work"), named.tabConflicts.single().removedFrom)
    }
}
