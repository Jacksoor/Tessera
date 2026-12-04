package app.tessera.logic.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class LabelOrderTest {
    @Test
    fun accentedNamesSortWithTheirLetter() {
        val names = listOf("Zoom", "Écran", "files", "Álbum", "Drive")
        assertEquals(listOf("Álbum", "Drive", "Écran", "files", "Zoom"), names.sortedWith(LabelOrder.comparator(Locale.FRENCH)))
    }

    @Test
    fun germanUmlautsSortWithTheVowel() {
        val names = listOf("Zug", "Übersetzer", "Uhr", "Ärzte", "Bahn")
        assertEquals(listOf("Ärzte", "Bahn", "Übersetzer", "Uhr", "Zug"), names.sortedWith(LabelOrder.comparator(Locale.GERMAN)))
    }

    @Test
    fun searchKeyFoldsCaseAndAccents() {
        assertEquals("ecran", LabelOrder.searchKey("Écran"))
        assertEquals("muller", LabelOrder.searchKey("Müller"))
        assertTrue(LabelOrder.searchKey("Configurações").contains(LabelOrder.searchKey("configuracoes")))
        // scripts without accents stay as they are
        assertEquals("設定", LabelOrder.searchKey("設定"))
        assertEquals("музыка", LabelOrder.searchKey("Музыка"))
    }
}
