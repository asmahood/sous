package com.asmahood.sous.engine.recipes

import com.asmahood.sous.engine.units.GlobalUnit
import com.asmahood.sous.engine.units.UnitNames

/**
 * One typed ingredient line split into its parts. Lines up with
 * [com.asmahood.sous.engine.model.RecipeIngredient]: no [unit] without an [amount].
 */
data class ParsedIngredientLine(
    /** Null when no amount is written, as in "salt to taste". */
    val amount: Double?,
    /** Upper end of a range ("2-3 tbsp"), with [amount] the lower end; otherwise null. */
    val amountMax: Double?,
    /** Normalised unit ("clove", "cup", "tbsp"); null for a plain count. */
    val unit: String?,
    /** The ingredient as written ("garlic", "large onions"), not a catalog name. */
    val ingredient: String,
    /** Preparation and other notes ("minced", "14 oz; drained"); null when none. */
    val prepNote: String?,
    val optional: Boolean,
)

/**
 * Splits a typed ingredient line such as "2 cloves garlic, minced" into amount,
 * unit, ingredient and prep note. Never throws: a line it can't read comes
 * back whole as the ingredient.
 */
object IngredientLineParser {

    /** Units that only mean something per ingredient; [GlobalUnit]s are recognised too. */
    private val countUnits = setOf(
        "clove", "bulb", "can", "tin", "jar", "bottle", "package", "pkg", "packet", "bag", "box",
        "bunch", "head", "stalk", "rib", "sprig", "slice", "piece", "pinch", "dash",
        "handful", "sheet", "fillet", "stick", "cube", "drop", "knob", "ear", "container",
    )

    private val glyphs = mapOf(
        '½' to 1.0 / 2, '⅓' to 1.0 / 3, '⅔' to 2.0 / 3, '¼' to 1.0 / 4, '¾' to 3.0 / 4,
        '⅕' to 1.0 / 5, '⅖' to 2.0 / 5, '⅗' to 3.0 / 5, '⅘' to 4.0 / 5, '⅙' to 1.0 / 6,
        '⅚' to 5.0 / 6, '⅛' to 1.0 / 8, '⅜' to 3.0 / 8, '⅝' to 5.0 / 8, '⅞' to 7.0 / 8,
    )

    private val glyph = "[${glyphs.keys.joinToString("")}]"

    /** One quantity; mixed numbers are tried before their parts. */
    private val quantity = listOf(
        """\d+(?:\s+|-)?$glyph""", // 1½, 1 ½, 1-½
        """\d+\s+\d+/\d+""", // 1 1/2
        """\d+-\d+/\d+""", // 1-1/2
        """\d+/\d+""",
        glyph,
        """\d{1,3}(?:,\d{3})+(?:\.\d+)?""", // 1,000
        """\d+[.,]\d+|\d+|\.\d+""", // 1.5, 1,5
    ).joinToString("|")

    private val thousands = Regex("""\d{1,3}(?:,\d{3})+(?:\.\d+)?""")

    /** A quantity or range, then the end of the line, whitespace or a glued unit ("500g"). */
    private val amountPattern = Regex(
        """^(?:(?<article>an?)(?=\s|$)|(?<low>$quantity)(?:(?:\s*[-–—]\s*|\s+to\s+)(?<high>$quantity))?)""" +
            """(?<glued>\p{L}+)?(?=\s|$)""",
        RegexOption.IGNORE_CASE,
    )

    /** A comma between parts of the line, not one inside a number ("1,5", "1,000"). */
    private val separator = Regex(""",(?!\d)|(?<!\d),""")

    /** Words after "a"/"an" that make it a vague amount rather than one ("a few", "a dozen"). */
    private val vagueAmounts = setOf("few", "couple", "little", "dozen", "bit", "lot", "lots")

    /** Stands in for each parenthetical group while the rest of the line is split. */
    private const val MARK = '\u0000'
    private val toTaste = Regex("""^(?:or\s+)?(?:more\s+)?to\s+taste$""", RegexOption.IGNORE_CASE)
    private val trailingToTaste = Regex("""\s*\b(?:or\s+)?(?:more\s+)?to\s+taste$""", RegexOption.IGNORE_CASE)
    private val optionalWord = Regex("""^optional$""", RegexOption.IGNORE_CASE)
    private val leadingOf = Regex("""^of\s+""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("""\s+""")

    fun parse(line: String): ParsedIngredientLine {
        var optional = false
        val notes = mutableListOf<String>()

        /** Whether [text] is a real note; "optional" sets the flag and "to taste" is dropped. */
        fun isNote(text: String): Boolean = when {
            text.isEmpty() || toTaste.matches(text) -> false
            optionalWord.matches(text) -> false.also { optional = true }
            else -> true
        }

        fun addNote(text: String) {
            val kept = text.split(separator).map { it.collapse() }.filter(::isNote)
            if (kept.isNotEmpty()) notes += kept.joinToString(", ")
        }

        // Notes keep their order in the line: each parenthetical is one note, and so is
        // each run of comma-separated text after the ingredient.
        val (outside, groups) = splitParentheses(line.replace(MARK, ' '))
        val parts = outside.split(separator)
        val nextGroup = groups.iterator()
        repeat(parts.first().count { it == MARK }) { addNote(nextGroup.next()) }
        val commaRun = mutableListOf<String>()
        for (part in parts.drop(1)) {
            part.split(MARK).forEachIndexed { i, text ->
                if (i > 0) {
                    addNote(commaRun.joinToString(","))
                    commaRun.clear()
                    addNote(nextGroup.next())
                }
                commaRun += text
            }
        }
        addNote(commaRun.joinToString(","))

        val head = parts.first().replace(MARK, ' ').collapse().replace(trailingToTaste, "")
        val amount = readAmount(head) ?: return plain(head, notes, optional)
        val unit = amount.unitWord?.let(::asUnit)
        val ingredient = when {
            amount.glued != null && unit == null -> return plain(head, notes, optional) // "3rd": not an amount
            amount.glued != null -> amount.rest
            unit != null -> amount.rest.substringAfter(' ', "")
            else -> amount.rest
        }

        return ParsedIngredientLine(
            amount = amount.low,
            amountMax = amount.high,
            unit = unit,
            ingredient = ingredient.replace(leadingOf, ""),
            prepNote = notes.joinToString("; ").ifEmpty { null },
            optional = optional,
        )
    }

    private fun plain(head: String, notes: List<String>, optional: Boolean) = ParsedIngredientLine(
        amount = null,
        amountMax = null,
        unit = null,
        ingredient = head,
        prepNote = notes.joinToString("; ").ifEmpty { null },
        optional = optional,
    )

    /** An amount read from the start of a line, any unit glued to it ("500g"), and the [rest] of the line. */
    private class Amount(val low: Double, val high: Double?, val glued: String?, val rest: String) {
        /** The word that may be the unit: the glued one, else the first word of [rest]. */
        val unitWord: String? get() = glued ?: rest.substringBefore(' ').ifEmpty { null }
    }

    /** The amount at the start of [head], or null when it doesn't start with one. */
    private fun readAmount(head: String): Amount? {
        val match = amountPattern.find(head) ?: return null
        val groups = match.groups
        val rest = head.substring(match.range.last + 1).trim()
        if (groups["article"] != null && rest.substringBefore(' ').lowercase() in vagueAmounts) return null
        val low = if (groups["article"] != null) 1.0 else value(groups["low"]!!.value) ?: return null
        val high = groups["high"]?.let { value(it.value) ?: return null }
        return Amount(low, high, groups["glued"]?.value, rest)
    }

    /**
     * [line] with each outermost parenthetical group replaced by [MARK], and the
     * groups' contents in order. An unclosed "(" is left as text.
     */
    private fun splitParentheses(line: String): Pair<String, List<String>> {
        val outside = StringBuilder()
        val groups = mutableListOf<String>()
        var depth = 0
        var start = 0
        line.forEachIndexed { i, c ->
            when {
                c == '(' -> if (depth++ == 0) start = i
                c == ')' && depth > 0 -> if (--depth == 0) {
                    groups += line.substring(start + 1, i)
                    outside.append(' ').append(MARK).append(' ')
                }
                depth == 0 -> outside.append(c)
            }
        }
        if (depth > 0) outside.append(line, start, line.length)
        return outside.toString() to groups
    }

    /** The value of one quantity, or null for a zero denominator. */
    private fun value(quantity: String): Double? {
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

    private fun asUnit(word: String): String? {
        val normalised = UnitNames.normalise(word) ?: return null
        return normalised.takeIf { GlobalUnit.of(it) != null || it in countUnits }
    }

    private fun String.collapse() = trim().replace(whitespace, " ")
}
