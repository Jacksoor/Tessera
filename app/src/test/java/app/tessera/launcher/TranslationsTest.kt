package app.tessera.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Checks every values-xx/strings.xml against values/strings.xml: the same keys, the same format
 * placeholders in each string, and plurals with exactly the quantities the language uses.
 * See docs/TRANSLATING.md.
 */
class TranslationsTest {
    private val res = File("src/main/res")

    /** Plural categories per language (CLDR); languages not listed use one + other. */
    private val pluralCategories = mapOf(
        "ru" to setOf("one", "few", "many", "other"),
        "uk" to setOf("one", "few", "many", "other"),
        "pl" to setOf("one", "few", "many", "other"),
        "es" to setOf("one", "many", "other"),
        "fr" to setOf("one", "many", "other"),
        "pt" to setOf("one", "many", "other"),
        "it" to setOf("one", "many", "other"),
        "ja" to setOf("other"),
        "zh" to setOf("other"),
        "ko" to setOf("other"),
        "in" to setOf("other"),
        "vi" to setOf("other"),
        "th" to setOf("other"),
    )

    /** The languages Tessera ships; a folder going missing fails the test. */
    private val shipped = setOf("es", "fr", "de", "zh-rCN", "pt-rBR", "ru", "ja", "in")

    private val placeholder = Regex("%(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[a-zA-Z]")

    private class Strings(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>)

    private fun parse(f: File): Strings {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val strings = LinkedHashMap<String, String>()
        val plurals = LinkedHashMap<String, Map<String, String>>()
        val nodes = doc.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            val name = e.getAttribute("name")
            when (e.tagName) {
                "string" -> if (e.getAttribute("translatable") != "false") strings[name] = e.textContent
                "plurals" -> {
                    val items = e.getElementsByTagName("item")
                    plurals[name] = (0 until items.length).associate { j ->
                        val item = items.item(j) as Element
                        item.getAttribute("quantity") to item.textContent
                    }
                }
            }
        }
        return Strings(strings, plurals)
    }

    /** Placeholders of [text], normalised so `%s` and `%1$s` compare equal; `%%` is no placeholder. */
    private fun placeholders(text: String): List<String> {
        var n = 0
        return placeholder.findAll(text.replace("%%", "")).map { m ->
            n++
            val index = m.groupValues[1].removeSuffix("$").ifEmpty { n.toString() }
            "%$index\$${m.value.last()}"
        }.sorted().toList()
    }

    private fun locales(): List<File> =
        res.listFiles { f -> f.isDirectory && f.name.startsWith("values-") && File(f, "strings.xml").isFile }
            .orEmpty().sortedBy { it.name }

    @Test
    fun shippedLanguagesArePresent() {
        val present = locales().map { it.name.removePrefix("values-") }.toSet()
        assertTrue("missing: ${shipped - present}", present.containsAll(shipped))
    }

    @Test
    fun everyLanguageMatchesEnglish() {
        val en = parse(File(res, "values/strings.xml"))
        assertTrue("no English strings found", en.strings.size > 100)
        val problems = ArrayList<String>()
        for (dir in locales()) {
            val lang = dir.name.removePrefix("values-")
            val tr = parse(File(dir, "strings.xml"))
            (en.strings.keys - tr.strings.keys).forEach { problems += "$lang: missing string $it" }
            (tr.strings.keys - en.strings.keys).forEach { problems += "$lang: extra string $it" }
            (en.plurals.keys - tr.plurals.keys).forEach { problems += "$lang: missing plurals $it" }
            (tr.plurals.keys - en.plurals.keys).forEach { problems += "$lang: extra plurals $it" }
            for ((key, text) in tr.strings) {
                val expected = en.strings[key] ?: continue
                if (placeholders(text) != placeholders(expected)) {
                    problems += "$lang: $key has ${placeholders(text)}, English has ${placeholders(expected)}"
                }
                if (text.isBlank()) problems += "$lang: $key is empty"
            }
            val wanted = pluralCategories[lang.substringBefore("-r")] ?: setOf("one", "other")
            for ((key, items) in tr.plurals) {
                val expected = en.plurals[key] ?: continue
                if (items.keys != wanted) problems += "$lang: plurals $key has ${items.keys}, $lang needs $wanted"
                val enOther = placeholders(expected.getValue("other"))
                items.forEach { (q, text) ->
                    if (placeholders(text) != enOther) problems += "$lang: plurals $key/$q has ${placeholders(text)}, English has $enOther"
                }
            }
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n", "${problems.size} problem(s):\n"))
    }

    @Test
    fun placeholderParsing() {
        assertEquals(listOf("%1\$d", "%2\$s"), placeholders("%2\$s has %1\$d"))
        assertEquals(listOf("%1\$d"), placeholders("%1\$d%%"))
        assertEquals(listOf("%1\$s", "%2\$s"), placeholders("%s and %s"))
    }
}
