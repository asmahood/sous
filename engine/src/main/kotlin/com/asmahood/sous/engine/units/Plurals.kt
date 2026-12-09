package com.asmahood.sous.engine.units

/**
 * English singular and plural of unit and ingredient names: the one rule set
 * behind counted amounts ("2 potatoes"), unit normalising and search. Only the
 * last word of a phrase changes ("small can" → "small cans").
 *
 * Rules, in order: an exceptions table (potato → potatoes, leaf → leaves,
 * cookie → cookies), uncountable words left alone (dozen, molasses), already
 * plural words left alone, -ch/-sh/-ss/-x/-z → -es, consonant + y → -ies,
 * otherwise -s.
 */
object Plurals {

    /** Singular → plural where the suffix rules get it wrong in one direction or the other. */
    private val irregular = mapOf(
        "leaf" to "leaves", "loaf" to "loaves", "half" to "halves", "calf" to "calves", "knife" to "knives",
        "potato" to "potatoes", "tomato" to "tomatoes", "mango" to "mangoes", "hero" to "heroes", "echo" to "echoes",
        "cookie" to "cookies", "brownie" to "brownies", "smoothie" to "smoothies", "veggie" to "veggies",
        "chili" to "chilies",
    )
    private val singularOfIrregular = irregular.entries.associate { (singular, plural) -> plural to singular }

    /** Uncountable or invariant: the same word either way ("2 dozen"). */
    private val invariant = setOf("dozen", "molasses", "series", "species", "swiss", "fish", "sheep", "deer")

    private val esPlural = listOf("ch", "sh", "ss", "x", "z")
    private val esSingular = listOf("ches", "shes", "sses", "xes", "zzes")
    private val keepS = listOf("ss", "us")
    private const val VOWELS = "aeiou"

    /** English plural of the singular [word] or phrase; an already plural or uncountable one comes back unchanged. */
    fun plural(word: String): String = lastWord(word) { last ->
        val lower = last.lowercase()
        when {
            lower in irregular -> matchCase(last, irregular.getValue(lower))
            lower in invariant || isPlural(lower) -> last
            esPlural.any { lower.endsWith(it) } -> last + "es"
            lower.length > 1 && lower.endsWith("y") && lower[lower.length - 2] !in VOWELS -> last.dropLast(1) + "ies"
            else -> last + "s"
        }
    }

    /** English singular of the plural [word] or phrase; a singular or unknown one comes back unchanged. */
    fun singular(word: String): String = lastWord(word) { last ->
        val lower = last.lowercase()
        when {
            lower in singularOfIrregular -> matchCase(last, singularOfIrregular.getValue(lower))
            lower in invariant -> last
            lower.length > 4 && lower.endsWith("ies") -> last.dropLast(3) + "y"
            esSingular.any { lower.endsWith(it) } -> last.dropLast(2)
            lower.length > 1 && lower.endsWith("s") && keepS.none { lower.endsWith(it) } -> last.dropLast(1)
            else -> last
        }
    }

    /**
     * [unit] as read with [amount]: singular up to one, plural above ("1 clove",
     * "2 cloves"). A [stored] plural, when the catalog has one, wins over the rules.
     */
    fun forCount(unit: String, amount: Double, stored: String? = null): String = when {
        amount <= 1 -> unit
        !stored.isNullOrBlank() -> stored
        else -> plural(unit)
    }

    private fun isPlural(lower: String): Boolean =
        lower in singularOfIrregular || (lower.endsWith("s") && singular(lower) != lower)

    private inline fun lastWord(phrase: String, change: (String) -> String): String {
        val split = phrase.lastIndexOf(' ') + 1
        val last = phrase.substring(split)
        return if (last.isEmpty()) phrase else phrase.substring(0, split) + change(last)
    }

    private fun matchCase(written: String, replacement: String): String =
        if (written.first().isUpperCase()) replacement.replaceFirstChar { it.uppercaseChar() } else replacement
}
