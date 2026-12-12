package com.asmahood.sous.engine.units

/**
 * Reads a written quantity: a whole number, a decimal ("1.5", "1,5"), a thousands
 * number ("1,000"), a fraction ("1/2"), a glyph ("½") or a mixed number ("1½",
 * "1 ½", "1 1/2", "1-1/2"). Shared by the ingredient line and step duration parsers.
 */
internal object QuantityText {

    private val glyphs = mapOf(
        '½' to 1.0 / 2, '⅓' to 1.0 / 3, '⅔' to 2.0 / 3, '¼' to 1.0 / 4, '¾' to 3.0 / 4,
        '⅕' to 1.0 / 5, '⅖' to 2.0 / 5, '⅗' to 3.0 / 5, '⅘' to 4.0 / 5, '⅙' to 1.0 / 6,
        '⅚' to 5.0 / 6, '⅛' to 1.0 / 8, '⅜' to 3.0 / 8, '⅝' to 5.0 / 8, '⅞' to 7.0 / 8,
    )

    private val glyph = "[${glyphs.keys.joinToString("")}]"

    /** Regex source for one quantity, with no groups; mixed numbers are tried before their parts. */
    val pattern = listOf(
        """\d+(?:\s+|-)?$glyph""", // 1½, 1 ½, 1-½
        """\d+\s+\d+/\d+""", // 1 1/2
        """\d+-\d+/\d+""", // 1-1/2
        """\d+/\d+""",
        glyph,
        """\d{1,3}(?:,\d{3})+(?:\.\d+)?""", // 1,000
        """\d+[.,]\d+|\d+|\.\d+""", // 1.5, 1,5
    ).joinToString("|")

    private val thousands = Regex("""\d{1,3}(?:,\d{3})+(?:\.\d+)?""")

    /** The value of a quantity matched by [pattern], or null for a zero denominator. */
    fun value(quantity: String): Double? {
        val q = quantity.trim()
        val fraction = q.last().let(glyphs::get)
        if (fraction != null) {
            val whole = q.dropLast(1).trimEnd('-', ' ').ifEmpty { "0" }
            return whole.toDouble() + fraction
        }
        val whole = q.substringBefore(' ').substringBefore('-').takeIf { ' ' in q || ('-' in q && '/' in q) }
        val rest = if (whole != null) q.substring(whole.length + 1).trim() else q
        val part = when {
            '/' in rest -> {
                val (numerator, denominator) = rest.split('/').map { it.toDouble() }
                if (denominator == 0.0) return null
                numerator / denominator
            }
            thousands.matches(rest) -> rest.replace(",", "").toDouble()
            else -> rest.replace(',', '.').toDouble() // "1,5" is a decimal comma
        }
        return (whole?.toDouble() ?: 0.0) + part
    }
}
