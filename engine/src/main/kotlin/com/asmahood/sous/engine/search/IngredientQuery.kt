package com.asmahood.sous.engine.search

import com.asmahood.sous.engine.units.Plurals
import java.text.Normalizer
import java.util.Locale

/**
 * What the user typed into an ingredient search, normalised for prefix
 * matching against ingredient names and aliases.
 *
 * The text is split into words the way SQLite's unicode61 tokenizer splits
 * (any run of letters and digits), lowercased and stripped of accents. Each
 * word becomes a small set of prefixes, any one of which may match the start
 * of a word in the name or aliases: the word itself plus its singular and
 * plural, so "tomatoes" finds "Tomato" and "berry" finds "Mixed berries".
 * Every word must match.
 */
class IngredientQuery private constructor(
    /** One set of alternative prefixes per typed word, in typed order. */
    val words: List<Set<String>>,
) {
    val isEmpty: Boolean get() = words.isEmpty()

    /**
     * One FTS4 MATCH expression per word, e.g. `tomato*` or `berry* OR berries*`.
     * Each holds only lowercase letters, digits, `*` and `OR`, so it is safe
     * to bind as a MATCH argument; a row matches the query when it matches all of them.
     */
    fun matchExpressions(): List<String> =
        words.map { prefixes -> prefixes.joinToString(" OR ") { "$it*" } }

    /**
     * How well [name] matches, lower is better: 0 when the name starts with the
     * typed words in order, 1 when every typed word starts some word of the
     * name, 2 otherwise (the match came from an alias).
     */
    fun nameRank(name: String): Int {
        val nameWords = words(name)
        val startsWith = words.size <= nameWords.size &&
            words.indices.all { i -> words[i].any { nameWords[i].startsWith(it) } }
        return when {
            startsWith -> 0
            words.all { prefixes -> nameWords.any { w -> prefixes.any { w.startsWith(it) } } } -> 1
            else -> 2
        }
    }

    companion object {
        /** Search uses at most this many words; anything after is ignored. */
        const val MAX_WORDS = 8

        fun parse(text: String): IngredientQuery =
            IngredientQuery(words(text).take(MAX_WORDS).map(::prefixesFor))

        /** Lowercase, accent-free words of [text], split like the unicode61 tokenizer. */
        fun words(text: String): List<String> {
            val folded = Normalizer.normalize(text, Normalizer.Form.NFD)
                .replace(COMBINING_MARKS, "")
                .lowercase(Locale.ROOT)
            return folded.split(NON_WORD).filter { it.isNotEmpty() }
        }

        /**
         * The word, its singular and its plural, dropping any that another one
         * is a prefix of (it would match nothing extra). An "-ies" word also
         * tries its "-ie"/"-i" stem, since [singular] can only guess "-y":
         * "cookies" finds "Cookie" and "chilies" finds "Chili".
         */
        internal fun prefixesFor(word: String): Set<String> {
            val singular = singular(word)
            val iesStem = word.dropLast(2).takeIf { word.endsWith("ies") && word.length > 4 }
            val candidates = listOfNotNull(word, singular, plural(singular), iesStem).distinct()
            return candidates
                .filter { c -> candidates.none { other -> other != c && c.startsWith(other) } }
                .toCollection(LinkedHashSet())
        }

        /**
         * English singular for common ingredient plurals ([Plurals.singular]);
         * words of three letters or fewer stay as typed, so a short prefix
         * isn't cut down to an even shorter one.
         */
        fun singular(word: String): String = if (word.length <= 3) word else Plurals.singular(word)

        /** English plural of a singular [word] ([Plurals.plural]). */
        fun plural(word: String): String = Plurals.plural(word)

        private val COMBINING_MARKS = Regex("\\p{Mn}+")
        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    }
}
