package com.asmahood.sous.engine.search

/**
 * Whether two ingredient names (or a name and an alias) name the same thing:
 * same words in the same order, ignoring case, accents, punctuation and
 * singular/plural ("Cherry tomatoes" = "cherry tomato", "Jalapeño" = "jalapenos").
 */
object IngredientName {

    fun same(a: String, b: String): Boolean {
        val aWords = IngredientQuery.words(a)
        val bWords = IngredientQuery.words(b)
        if (aWords.isEmpty() || aWords.size != bWords.size) return false
        return aWords.indices.all { i -> sameWord(aWords[i], bWords[i]) }
    }

    /**
     * Whether two words from [IngredientQuery.words] are the same word, ignoring
     * singular/plural ("tomatoes" = "tomato", "chilies" = "chili").
     */
    fun sameWord(a: String, b: String): Boolean = a == b || forms(a).any { it in forms(b) }

    /**
     * The word and its singular. An "-ies" word also gives its "-ie" and "-i"
     * stems, since [IngredientQuery.singular] can only guess "-y": "cookies" is
     * "cookie" and "chilies" is "chili".
     */
    private fun forms(word: String): Set<String> = buildSet {
        add(word)
        add(IngredientQuery.singular(word))
        if (word.endsWith("ies") && word.length > 4) {
            add(word.dropLast(1))
            add(word.dropLast(2))
        }
    }
}
