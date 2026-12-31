package app.tessera.logic.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupImportTest {
    private val clock = AppRef("com.example.clock/.Main")
    private val gone = AppRef("com.example.gone/.Main")
    private val renamed = AppRef("com.example.notes/.OldMain")
    private val work = AppRef("com.example.mail/.Inbox", user = 10, work = true)

    /** clock installed, notes under a new activity, gone not installed; the work profile is serial 12 here (or absent). */
    private fun resolver(hasWork: Boolean = true): (AppRef) -> Resolution = { ref ->
        val user = if (ref.work) (if (hasWork) 12L else null) else 0L
        when {
            user == null -> Resolution.NoProfile
            ref.packageName == "com.example.gone" -> Resolution.NotInstalled(AppId(ref.component, user))
            ref.packageName == "com.example.notes" -> Resolution.Installed(AppId("com.example.notes/.Main", user))
            else -> Resolution.Installed(AppId(ref.component, user))
        }
    }
    private val profile: (Long, Boolean) -> Long? = { _, w -> if (w) 12L else 0L }

    @Test fun missingAppsLeaveHomeAndFoldersButStayInTabs() {
        val c = BackupContent(
            pages = listOf(BackupPage(6, 4, listOf(
                BackupItem(ItemKind.APP, 0, 0, app = clock),
                BackupItem(ItemKind.APP, 1, 0, app = gone),
                BackupItem(ItemKind.FOLDER, 2, 0, folder = 0),
                BackupItem(ItemKind.FOLDER, 3, 0, folder = 1),
            ))),
            folders = listOf(
                BackupFolder("Mixed", slots = listOf(BackupFolderSlot(0, 0, app = gone), BackupFolderSlot(1, 0, app = renamed), BackupFolderSlot(0, 1, app = clock))),
                BackupFolder("Empty here", slots = listOf(BackupFolderSlot(0, 0, app = gone))),
            ),
            tabs = listOf(BackupTab("Tools", apps = listOf(BackupTabApp(clock, 1), BackupTabApp(gone, 0)))),
            apps = listOf(BackupApp(gone, label = "Gone but named")),
        )
        val plan = BackupImport.plan(c, resolver(), profile)
        val items = plan.pages.single().items
        assertEquals(listOf(ItemKind.APP, ItemKind.FOLDER), items.map { it.type })
        assertEquals(1, plan.folders.size)
        // exact cells kept; the renamed activity follows the package's main one
        assertEquals(listOf(Triple(1, 0, "com.example.notes/.Main"), Triple(0, 1, "com.example.clock/.Main")),
            plan.folders.single().slots.map { Triple(it.x, it.y, it.app.component) })
        assertEquals(listOf("com.example.gone/.Main"), plan.missing)
        assertTrue(ImportSkip.Folder("Empty here") in plan.skipped)
        val members = plan.tabs.single().members
        assertEquals(listOf(true, false), members.map { it.installed })
        assertEquals(listOf(1, 0), members.map { it.position })
        assertEquals(listOf(AppId("com.example.gone/.Main", 0)), plan.rememberedInTabs)
        assertEquals("Gone but named", plan.apps.single().label)
    }

    @Test fun workProfileFollowsThisPhonesSerial() {
        val c = BackupContent(
            dock = listOf(BackupItem(ItemKind.APP, 0, 0, app = work)),
            tabs = listOf(BackupTab("Work", apps = listOf(BackupTabApp(work)))),
        )
        val plan = BackupImport.plan(c, resolver(), profile)
        assertEquals(12L, plan.dock.single().app?.user)
        assertEquals(12L, plan.tabs.single().members.single().app.user)

        val none = BackupImport.plan(c, resolver(hasWork = false), { _, w -> if (w) null else 0L })
        assertTrue(none.dock.isEmpty())
        assertTrue(none.tabs.single().members.isEmpty())
        assertTrue(ImportSkip.WorkProfileMissing in none.skipped)
    }

    @Test fun widgetsKeepPlaceSizePaddingAndScale() {
        val c = BackupContent(pages = listOf(BackupPage(6, 4, listOf(
            BackupItem(ItemKind.WIDGET, 0, 1, 4, 2, widget = BackupWidget("com.example.gone/.W", paddingDp = 6, scale = 0.8f)),
        ))))
        val w = BackupImport.plan(c, resolver(), profile).pages.single().items.single()
        assertEquals(listOf(0, 1, 4, 2), listOf(w.x, w.y, w.spanX, w.spanY))
        assertEquals(ImportPlan.Widget("com.example.gone/.W", 0, 6, 0.8f), w.widget)
    }

    @Test fun itemsOutsideTheGridAndBadIndicesAreDropped() {
        val c = BackupContent(
            pages = listOf(BackupPage(4, 4, listOf(
                BackupItem(ItemKind.APP, 4, 0, app = clock),
                BackupItem(ItemKind.WIDGET, 2, 2, 3, 2, widget = BackupWidget("a/.W")),
                BackupItem(ItemKind.FOLDER, 0, 0, folder = 7),
                BackupItem(ItemKind.SHORTCUT, 1, 1, app = clock),
            ))),
            homePage = 3,
        )
        val plan = BackupImport.plan(c, resolver(), profile)
        assertTrue(plan.pages.single().items.isEmpty())
        assertTrue(ImportSkip.OutsideGrid(0) in plan.skipped)
        assertNull(plan.homePage)
    }

    @Test fun emptyPagesStay() {
        val plan = BackupImport.plan(BackupContent(pages = listOf(BackupPage(6, 4), BackupPage(5, 5, listOf(BackupItem(ItemKind.APP, 0, 0, app = gone)))), homePage = 1), resolver(), profile)
        assertEquals(listOf(6 to 4, 5 to 5), plan.pages.map { it.rows to it.cols })
        assertEquals(1, plan.homePage)
    }

    @Test fun folderUsedTwiceIsWrittenOnce() {
        val c = BackupContent(
            pages = listOf(BackupPage(6, 4, listOf(BackupItem(ItemKind.FOLDER, 0, 0, folder = 0)))),
            dock = listOf(BackupItem(ItemKind.FOLDER, 0, 0, folder = 0)),
            folders = listOf(BackupFolder("F", slots = listOf(BackupFolderSlot(0, 0, app = clock), BackupFolderSlot(0, 0, app = renamed)))),
        )
        val plan = BackupImport.plan(c, resolver(), profile)
        assertEquals(1, plan.folders.size)
        assertEquals(1, plan.folders.single().slots.size) // same cell twice: first wins
    }

    @Test fun folderCellsFarOutAreDropped() {
        val c = BackupContent(
            pages = listOf(BackupPage(6, 4, listOf(BackupItem(ItemKind.FOLDER, 0, 0, folder = 0)))),
            folders = listOf(BackupFolder("F", slots = listOf(BackupFolderSlot(0, 0, app = clock), BackupFolderSlot(3000, 0, app = renamed), BackupFolderSlot(0, -22, app = renamed)))),
        )
        assertEquals(listOf(0 to 0), BackupImport.plan(c, resolver(), profile).folders.single().slots.map { it.x to it.y })
    }

    @Test fun summaryCounts() {
        val s = BackupSummary.of(BackupContent(
            pages = listOf(BackupPage(6, 5, listOf(BackupItem(ItemKind.FOLDER, 0, 0, folder = 0), BackupItem(ItemKind.WIDGET, 1, 0, widget = BackupWidget("a/.W"))))),
            tabs = listOf(BackupTab("A"), BackupTab("B", sensitive = true)),
            apps = listOf(BackupApp(clock, label = "x", hidden = true), BackupApp(gone, icon = "icons/a.png")),
        ))
        assertEquals(5 to 6, s.firstGrid)
        assertEquals(listOf(1, 1, 2, 1, 1, 1, 1), listOf(s.folders, s.widgets, s.tabs, s.hiddenTabs, s.hiddenApps, s.customLabels, s.customIcons))
    }
}
