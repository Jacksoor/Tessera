package app.tessera.logic.util

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/**
 * Sorting and searching app names the way people of a language expect: "Écran" between "Drive"
 * and "Files" in French, not after "Z"; pinyin order in Chinese, kana order in Japanese.
 */
object LabelOrder {
    /** Compares names with the [locale]'s collation, ignoring case. A new instance per sort (Collator isn't thread-safe). */
    fun comparator(locale: Locale = Locale.getDefault()): Comparator<String> {
        val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        return Comparator { a, b -> collator.compare(a, b) }
    }

    private val marks = Regex("\\p{Mn}+")

    /** Folds case and accents for search, so "ecran" finds "Écran" and "muller" finds "Müller". */
    fun searchKey(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").lowercase(Locale.ROOT)
}
