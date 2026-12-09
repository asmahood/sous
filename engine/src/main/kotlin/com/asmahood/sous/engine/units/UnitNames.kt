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
        val singular = Plurals.singular(lower)
        return aliases[singular] ?: singular
    }
}
