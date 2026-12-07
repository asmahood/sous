package com.asmahood.sous.ui.recipes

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
}
