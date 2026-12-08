package com.asmahood.sous.engine.units

/**
 * Normalises free-form unit names as written in recipes and stored in
 * ingredient units, so "Cups", "cup" and "c" all compare equal.
 */
object UnitNames {

    /** Case-sensitive cookbook shorthands: capital T is a tablespoon, small t a teaspoon. */
    private val caseSensitive = mapOf(
        "T" to "tbsp", "Tb" to "tbsp", "Tbs" to "tbsp",
        "t" to "tsp",
    )

    private val aliases: Map<String, String> = mapOf(
        "mg" to listOf("milligram", "milligramme"),
        "g" to listOf("gram", "gramme", "gr"),
        "kg" to listOf("kilo", "kilogram", "kilogramme"),
        "oz" to listOf("ounce"),
        "lb" to listOf("pound"),
        "ml" to listOf("millilitre", "milliliter", "cc"),
        "l" to listOf("litre", "liter", "ltr"),
        "tsp" to listOf("teaspoon", "tspn", "ts"),
        "tbsp" to listOf("tablespoon", "tbs", "tbl", "tblsp"),
        "cup" to listOf("c"),
    ).flatMap { (symbol, names) -> (names + symbol).map { it to symbol } }.toMap()

    /** Plurals the suffix rules get wrong; "-ies" here are singulars in "-ie", not "-y". */
    internal val irregularPlurals = mapOf(
        "leaves" to "leaf", "loaves" to "loaf", "halves" to "half",
        "cookies" to "cookie", "brownies" to "brownie", "smoothies" to "smoothie", "veggies" to "veggie",
    )

    private val esPlural = Regex("(ch|sh|ss|x)es$")

    /**
     * The canonical form of [unit]: a [GlobalUnit.symbol] for global units,
     * otherwise lowercase with the last word made singular. Null when [unit]
     * is missing or blank, meaning a plain count.
     */
    fun normalise(unit: String?): String? {
        val cleaned = unit?.trim()?.removeSuffix(".")?.trim()?.replace(Regex("\\s+"), " ")
        if (cleaned.isNullOrEmpty()) return null
        caseSensitive[cleaned]?.let { return it }
        val lower = cleaned.lowercase()
        aliases[lower]?.let { return it }
        val words = lower.split(' ')
        val singular = (words.dropLast(1) + singularise(words.last())).joinToString(" ")
        return aliases[singular] ?: singular
    }

    private fun singularise(word: String): String = when {
        word in irregularPlurals -> irregularPlurals.getValue(word)
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        esPlural.containsMatchIn(word) -> word.dropLast(2)
        word.length > 1 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }
}
