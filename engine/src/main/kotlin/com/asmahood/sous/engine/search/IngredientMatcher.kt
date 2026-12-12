package com.asmahood.sous.engine.search

/** One catalog name or alias to match typed ingredient text against. */
data class CatalogEntry(val ingredientId: Long, val text: String, val isAlias: Boolean)

/**
 * The catalog's answer for one piece of ingredient text.
 *
 * @property bestId the ingredient to pre-select, or null if nothing is close enough
 * @property rankedIds distinct ingredients for the picker, best first; starts with [bestId] when there is one
 * @property confident whether [bestId] is a name or alias equal to the text, with or without
 *   descriptors (tiers 0 and 1 of [IngredientMatcher]); false when there is no [bestId]
 */
data class IngredientMatch(val bestId: Long?, val rankedIds: List<Long>, val confident: Boolean = false)

/**
 * Suggests the catalog ingredient for the ingredient text of a recipe line
 * ("scallions", "large eggs", "extra virgin olive oil").
 *
 * Words are compared the way [IngredientName.same] compares them: ignoring case,
 * accents, punctuation and singular/plural. Each name or alias falls in a tier,
 * lower is better:
 *
 * 0. the same as the whole text ("scallions" → the "scallion" alias of Green onion);
 * 1. the same as the text without [DESCRIPTORS] ("large eggs" → Egg);
 * 2. a run of the text's words ending at its last word, the head noun, when the
 *    name has two or more words ("extra virgin olive oil" → Olive oil) or every
 *    word before it is a [DESCRIPTORS] or [HEAD_MODIFIERS] word ("baby spinach" → Spinach);
 * 3. any other run of the text's words: "garlic powder" → Garlic, and "garlic salt"
 *    → Salt, since "garlic" may name a different ingredient that isn't in the catalog;
 * 4. a name holding every word of the text, descriptors aside ("onion" → Red onion).
 *
 * Tiers 0–2 make the best match, and 0–1 a confident one; 3 and 4 are only
 * offered in the list. Within a tier, more matched words come first, then names before aliases, then shorter
 * names, then alphabetical. An ingredient ranks by its best name or alias.
 */
object IngredientMatcher {

    const val DEFAULT_LIMIT = 5

    /** Highest tier that may be pre-selected as the best match. */
    private const val BEST_TIER = 2

    /** Highest tier whose best match is [IngredientMatch.confident]. */
    private const val CONFIDENT_TIER = 1

    /**
     * Words that describe an ingredient rather than name it: size, freshness and
     * prep words the line parser leaves in front. They still match as ordinary
     * words when a name or alias has them ("Shredded coconut", "fresh basil").
     * "ground" and "whole" are left out: they name things ("Ground beef", "Whole chicken").
     */
    val DESCRIPTORS = setOf(
        "large", "small", "medium", "big", "jumbo", "extra",
        "fresh", "freshly", "ripe", "organic",
        "chopped", "minced", "diced", "sliced", "grated", "shredded", "crushed",
    )

    /**
     * Words in front of a one-word name that still leave it the same ingredient
     * ("baby spinach" is Spinach, "boneless pork" is Pork), unlike "garlic" in
     * "garlic salt" or "cashew" in "cashew milk".
     */
    val HEAD_MODIFIERS = setOf(
        "baby", "young", "boneless", "skinless", "raw", "cooked", "frozen", "thawed",
    )

    fun match(text: String, entries: List<CatalogEntry>, limit: Int = DEFAULT_LIMIT): IngredientMatch {
        val words = IngredientQuery.words(text)
        if (words.isEmpty() || limit <= 0) return IngredientMatch(null, emptyList())
        val core = words.filterNot { it in DESCRIPTORS }

        val ranked = entries
            .mapNotNull { entry -> score(entry, words, core)?.let { entry.ingredientId to it } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, scores) -> scores.minWith(SCORE_ORDER) }
            .entries
            .sortedWith(compareBy(SCORE_ORDER) { it.value })
            .take(limit)

        val top = ranked.firstOrNull()?.takeIf { it.value.tier <= BEST_TIER }
        val confident = top != null && top.value.tier <= CONFIDENT_TIER
        return IngredientMatch(top?.key, ranked.map { it.key }, confident)
    }

    private class Score(val tier: Int, val matchedWords: Int, val isAlias: Boolean, val nameWords: Int, val name: String)

    private val SCORE_ORDER: Comparator<Score> = compareBy<Score> { it.tier }
        .thenByDescending { it.matchedWords }
        .thenBy { it.isAlias }
        .thenBy { it.nameWords }
        .thenBy { it.name }

    private fun score(entry: CatalogEntry, words: List<String>, core: List<String>): Score? {
        val name = IngredientQuery.words(entry.text)
        if (name.isEmpty()) return null
        fun scored(tier: Int, matched: Int = name.size) =
            Score(tier, matched, entry.isAlias, name.size, name.joinToString(" "))

        if (same(name, words)) return scored(0)
        if (core.isNotEmpty() && same(name, core)) return scored(1)

        val runs = runStarts(name, words).map { it to words } + runStarts(name, core).map { it to core }
        if (runs.any { (start, of) -> start + name.size == of.size && headMatch(name, of.subList(0, start)) }) {
            return scored(2)
        }
        if (runs.isNotEmpty()) return scored(3)

        val wanted = core.ifEmpty { words }
        if (wanted.all { w -> name.any { IngredientName.sameWord(w, it) } }) return scored(4, wanted.size)
        return null
    }

    private fun same(a: List<String>, b: List<String>): Boolean =
        a.size == b.size && a.indices.all { IngredientName.sameWord(a[it], b[it]) }

    /** Where each run of [words] equal to [name] starts. */
    private fun runStarts(name: List<String>, words: List<String>): List<Int> =
        (0..words.size - name.size).filter { start ->
            name.indices.all { IngredientName.sameWord(name[it], words[start + it]) }
        }

    /** Whether [name], found at the end of the text after [before], is the ingredient the text names. */
    private fun headMatch(name: List<String>, before: List<String>): Boolean =
        name.size >= 2 || before.all { it in DESCRIPTORS || it in HEAD_MODIFIERS }
}
