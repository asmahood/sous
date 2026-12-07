package com.asmahood.sous.ui.recipes

import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.engine.recipes.ParsedIngredientLine
import com.asmahood.sous.engine.units.GlobalUnit
import com.asmahood.sous.engine.units.UnitFormatter
import java.math.BigDecimal
import java.math.RoundingMode

/** How the recipe form shows the parts of a parsed ingredient line. */
internal object IngredientLineText {

    /** Units written as decimals ("1.5 kg"); spoons, cups and counts use kitchen fractions. */
    private val decimalUnits = setOf(
        GlobalUnit.MILLIGRAM, GlobalUnit.GRAM, GlobalUnit.KILOGRAM,
        GlobalUnit.MILLILITRE, GlobalUnit.LITRE,
        GlobalUnit.OUNCE, GlobalUnit.POUND,
    )

    /**
     * The amount and unit in the line's own unit: "2 clove", "1½ cup", "2–3 tbsp", "1.5 kg",
     * "1 L". Null for a line without an amount, which is "to taste".
     */
    fun amount(line: ParsedIngredientLine): String? {
        val low = line.amount ?: return null
        val decimal = GlobalUnit.of(line.unit) in decimalUnits
        val number = listOfNotNull(low, line.amountMax).joinToString("–") { if (decimal) decimal(it) else fraction(it) }
        return listOfNotNull(number, line.unit?.let(::unit)).joinToString(" ")
    }

    /** At most two decimals, so "1 1/3 kg" reads "1.33 kg". */
    private fun decimal(value: Double): String =
        BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    /** A null unit formats as a plain count, which keeps the number and turns ½ into a glyph. */
    private fun fraction(value: Double): String = UnitFormatter.format(value, null)

    /** A normalised unit as it reads: litres are "L", everything else as normalised. */
    private fun unit(unit: String): String = if (unit == "l") "L" else unit

    /** What marking a line optional appends to it. */
    const val OPTIONAL_MARKER = "(optional)"

    private val optionalWord = Regex("""^\s*optional\s*$""", RegexOption.IGNORE_CASE)
    private val innermostGroup = Regex("""\s*\(([^()]*)\)""")
    private val commaOptional = Regex("""\s*,\s*optional\s*(?=,|\(|$)""", RegexOption.IGNORE_CASE)
    private val anyOptional = Regex("""\boptional\b""", RegexOption.IGNORE_CASE)
    private val emptyGroup = Regex("""\(\s*[,\s]*\)""")
    private val spaceBeforeComma = Regex("""\s+,""")
    private val repeatedCommas = Regex(""",(\s*,)+""")
    private val whitespace = Regex("""\s+""")

    /**
     * [text] marked [optional] or not, the way the parser reads it: on appends "(optional)";
     * off removes the optional note wherever it is ("(optional)", ", optional", or one entry of
     * a group such as "(optional, chopped)"). The rest of the line is left as written, so the
     * ingredient and its link stay the same. [text] comes back unchanged when it is blank or
     * already in the asked-for state.
     */
    fun withOptional(text: String, optional: Boolean): String {
        if (text.isBlank() || isOptional(text) == optional) return text
        if (optional) return "${text.trimEnd()} $OPTIONAL_MARKER"
        val removed = tidy(removeOptionalNotes(text))
        // A form the steps above don't cover: drop every "optional" word, so the toggle always works.
        return if (isOptional(removed)) tidy(removed.replace(anyOptional, "")) else removed
    }

    private fun isOptional(text: String): Boolean = IngredientLineParser.parse(text).optional

    private fun removeOptionalNotes(text: String): String {
        val withoutGroups = innermostGroup.replace(text) { match ->
            val entries = match.groupValues[1].split(',')
            val kept = entries.filterNot { optionalWord.matches(it) }
            when {
                kept.size == entries.size -> match.value
                kept.isEmpty() -> ""
                else -> " (" + kept.joinToString(",").trim() + ")"
            }
        }
        return commaOptional.replace(withoutGroups, "")
    }

    private fun tidy(text: String): String = text
        .replace(emptyGroup, "")
        .replace(spaceBeforeComma, ",")
        .replace(repeatedCommas, ",")
        .replace(whitespace, " ")
        .trim()
        .trimEnd(',')
        .trim()
}
