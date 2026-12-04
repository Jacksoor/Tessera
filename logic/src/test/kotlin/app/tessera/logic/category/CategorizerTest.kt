package app.tessera.logic.category

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategorizerTest {

    private val tabs = listOf(
        TabDescriptor(1, "Spiele", setOf("com.supercell.clashroyale")),
        TabDescriptor(2, "Social", setOf("org.telegram.messenger")),
        TabDescriptor(3, "Google", setOf("com.google.android.apps.docs", "com.google.android.apps.maps", "com.google.android.apps.photos")),
        TabDescriptor(4, "Banking", setOf("de.dkb.portalapp")),
        TabDescriptor(5, "Secret", setOf("com.example.secret"), sensitive = true),
    )

    @Test
    fun androidCategoryWins() {
        val s = Categorizer.suggest(AppDescriptor("com.foo.bar", "Bar", Categorizer.CATEGORY_GAME), tabs)!!
        assertEquals(1L, s.tabId)
        assertEquals(AppCategory.GAMES, s.category)
        assertEquals(SuggestionSource.ANDROID_CATEGORY, s.source)
    }

    @Test
    fun siblingPackagesWinOverCategory() {
        val s = Categorizer.suggest(AppDescriptor("com.google.android.apps.tasks", "Tasks", Categorizer.CATEGORY_PRODUCTIVITY), tabs)!!
        assertEquals(3L, s.tabId)
        assertEquals(SuggestionSource.SIBLING_PACKAGES, s.source)
    }

    @Test
    fun genericVendorPrefixesAreNarrow() {
        assertEquals("com.google.android.apps", Categorizer.vendorPrefix("com.google.android.apps.docs"))
        assertEquals("com.supercell", Categorizer.vendorPrefix("com.supercell.clashroyale"))
    }

    @Test
    fun packagePatterns() {
        assertEquals(AppCategory.SOCIAL, Categorizer.categorize(AppDescriptor("com.whatsapp", "WhatsApp"))!!.first)
        assertEquals(AppCategory.FINANCE, Categorizer.categorize(AppDescriptor("de.number26.android", "N26 Bank"))!!.first)
        assertEquals(AppCategory.MUSIC, Categorizer.categorize(AppDescriptor("com.spotify.music", "Spotify"))!!.first)
        assertEquals(AppCategory.PRODUCTIVITY, Categorizer.categorize(AppDescriptor("com.google.android.gm", "Gmail"))!!.first)
        assertNull(Categorizer.categorize(AppDescriptor("xyz.qwerty.zzz", "Zzz")))
    }

    @Test
    fun synonymMatchingAndNoTabYet() {
        val s = Categorizer.suggest(AppDescriptor("de.comdirect.app", "comdirect"), tabs)!!
        assertEquals(4L, s.tabId) // "Banking" is a FINANCE synonym
        val m = Categorizer.suggest(AppDescriptor("com.foo", "Foo", Categorizer.CATEGORY_AUDIO), tabs)!!
        assertNull(m.tabId)
        assertEquals("Music", m.tabName)
    }

    @Test
    fun localTabNamesNameNewTabsAndMatch() {
        val es: (AppCategory) -> String = { if (it == AppCategory.MUSIC) "Música" else it.defaultTabName }
        val m = Categorizer.suggest(AppDescriptor("com.foo", "Foo", Categorizer.CATEGORY_AUDIO), tabs, es)!!
        assertNull(m.tabId)
        assertEquals("Música", m.tabName)
        val withTab = tabs + TabDescriptor(9, "música", emptySet())
        assertEquals(9L, Categorizer.suggest(AppDescriptor("com.foo", "Foo", Categorizer.CATEGORY_AUDIO), withTab, es)!!.tabId)
    }

    @Test
    fun sensitiveTabsNeverSuggested() {
        val s = Categorizer.suggest(AppDescriptor("com.example.other", "Other"), tabs)
        assertNull(s?.tabId)
    }
}
