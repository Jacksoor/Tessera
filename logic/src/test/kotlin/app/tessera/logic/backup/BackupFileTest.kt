package app.tessera.logic.backup

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupFileTest {
    private val manifest = BackupManifest(
        format = BackupFile.FORMAT, appVersionName = "1.2.0", appVersionCode = 102,
        createdAt = "2026-12-31T10:15:30Z", dbSchemaVersion = 4,
    )

    private val clock = AppRef("com.example.clock/.Main")
    private val mail = AppRef("com.example.mail/.Inbox")
    private val work = AppRef("com.example.mail/.Inbox", user = 10, work = true)

    private val content = BackupContent(
        pages = listOf(
            BackupPage(6, 4, listOf(
                BackupItem(ItemKind.APP, 0, 0, app = clock),
                BackupItem(ItemKind.FOLDER, 1, 0, folder = 0),
                BackupItem(ItemKind.WIDGET, 0, 2, 4, 2, widget = BackupWidget("com.example.clock/.Widget", paddingDp = 8, scale = 0.9f)),
                BackupItem(ItemKind.SHORTCUT, 3, 5, app = mail, shortcutId = "compose", shortcutPackage = "com.example.mail", label = "Compose"),
            )),
            BackupPage(5, 5),
        ),
        homePage = 1,
        dock = listOf(BackupItem(ItemKind.APP, 0, 0, app = mail)),
        folders = listOf(BackupFolder("Tools", previewWindowX = -1, previewWindowY = 0, slots = listOf(
            BackupFolderSlot(0, 0, app = clock), BackupFolderSlot(-1, 2, app = work),
        ))),
        tabs = listOf(
            BackupTab("Work", apps = listOf(BackupTabApp(work, 0), BackupTabApp(mail))),
            BackupTab("Secret", sensitive = true, hiddenFromAll = true, apps = listOf(BackupTabApp(clock))),
        ),
        apps = listOf(BackupApp(clock, label = "Time", icon = BackupFile.iconEntry(0), hidden = true, themeParams = "FOREGROUND;ALPHA;0.6;0.15;false;2;1.0;1.0;false")),
        settings = listOf(BackupSetting("hide_app_labels", SettingType.BOOLEAN, JsonPrimitive(true))),
        iconBiasExcluded = listOf("com.example.clock/.Main#0=MONOCHROME;ALPHA;0.5;0.25;false;2;1.0;1.0;false"),
    )

    private fun bytes(a: BackupArchive) = ByteArrayOutputStream().also { BackupFile.write(a, it) }.toByteArray()

    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private fun problemOf(data: ByteArray): BackupProblem {
        try {
            BackupFile.read(ByteArrayInputStream(data))
        } catch (e: BackupException) {
            return e.problem
        }
        fail("expected a BackupException"); throw AssertionError()
    }

    @Test fun roundTrip() {
        val icon = byteArrayOf(-119, 80, 78, 71, 1, 2, 3)
        val back = BackupFile.read(ByteArrayInputStream(bytes(BackupArchive(manifest, content, mapOf(BackupFile.iconEntry(0) to icon)))))
        assertEquals(manifest, back.manifest)
        assertEquals(content, back.content)
        assertArrayEquals(icon, back.icons.getValue(BackupFile.iconEntry(0)))
    }

    @Test fun unknownFieldsAndKindsAreIgnored() {
        val m = """{"format":1,"app":"app.tessera.launcher","appVersionName":"9.0","futureField":{"a":1}}"""
        val c = """{"pages":[{"rows":6,"cols":4,"items":[
            {"type":"app","x":0,"y":0,"app":{"component":"a/.B","colour":"red"},"glow":true},
            {"type":"hologram","x":1,"y":0}]}],
            "newTopLevel":[1,2,3]}"""
        val back = BackupFile.read(ByteArrayInputStream(zip(BackupFile.MANIFEST to m, BackupFile.CONTENT to c, "extra/file.txt" to "x")))
        assertEquals("9.0", back.manifest.appVersionName)
        assertEquals(2, back.content.pages.single().items.size)
        val plan = BackupImport.plan(back.content, { Resolution.Installed(AppId(it.component, 0)) }, { _, _ -> 0 })
        assertEquals(listOf("a/.B"), plan.pages.single().items.map { it.app?.component })
    }

    @Test fun newerFormatIsRefused() {
        val m = """{"format":2,"app":"app.tessera.launcher","somethingNew":true}"""
        // content in a shape this version can't read: the format is checked first
        val p = problemOf(zip(BackupFile.MANIFEST to m, BackupFile.CONTENT to """{"pages":"elsewhere"}"""))
        assertTrue(p is BackupProblem.NewerFormat)
        p as BackupProblem.NewerFormat
        assertEquals(2, p.found)
        assertEquals(BackupFile.FORMAT, p.supported)
        assertTrue(p.message.contains("update Tessera"))
    }

    @Test fun corruptZip() {
        val good = bytes(BackupArchive(manifest, content))
        assertTrue(problemOf(good.copyOf(good.size / 2)) is BackupProblem.Corrupt)
        assertTrue(problemOf("definitely not a zip".toByteArray()) is BackupProblem.Corrupt)
        assertTrue(problemOf(ByteArray(0)) is BackupProblem.Corrupt)
        // flip bytes inside the compressed content.json
        val damaged = good.copyOf().also { for (i in 200 until 260) it[i] = (it[i].toInt() xor 0x5a).toByte() }
        assertTrue(problemOf(damaged) is BackupProblem.Corrupt)
    }

    @Test fun brokenJsonIsCorrupt() {
        val m = """{"format":1,"app":"app.tessera.launcher"}"""
        assertTrue(problemOf(zip(BackupFile.MANIFEST to m, BackupFile.CONTENT to "{not json")) is BackupProblem.Corrupt)
        assertTrue(problemOf(zip(BackupFile.MANIFEST to m)) is BackupProblem.Corrupt)
        assertTrue(problemOf(zip(BackupFile.MANIFEST to "[]", BackupFile.CONTENT to "{}")) is BackupProblem.Corrupt)
    }

    @Test fun otherZipsAreNotBackups() {
        assertEquals(BackupProblem.NotABackup, problemOf(zip("lcbkp" to "{}", "launcher.db" to "x")))
        assertEquals(BackupProblem.NotABackup, problemOf(zip(BackupFile.MANIFEST to """{"format":1,"app":"other.app"}""", BackupFile.CONTENT to "{}")))
    }

    @Test fun iconEntriesMustBeFlatSafeNames() {
        assertTrue(BackupFile.isIconEntry("icons/icon-0.png"))
        listOf("icons/../x.png", "icons/a/b.png", "icons/", "icons/..", "other/x.png", "icons/ä.png").forEach {
            assertTrue(it, !BackupFile.isIconEntry(it))
        }
        val back = BackupFile.read(ByteArrayInputStream(zip(
            BackupFile.MANIFEST to """{"format":1,"app":"app.tessera.launcher"}""",
            BackupFile.CONTENT to "{}",
            "icons/../../evil.png" to "x",
            "icons/ok.png" to "y",
        )))
        assertEquals(setOf("icons/ok.png"), back.icons.keys)
    }

    @Test fun fileName() {
        assertEquals("tessera-backup-2026-12-31.tessera", BackupFile.fileName(java.time.LocalDate.of(2026, 12, 31)))
    }
}
