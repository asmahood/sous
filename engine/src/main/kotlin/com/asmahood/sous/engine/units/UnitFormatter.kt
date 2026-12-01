package com.asmahood.sous.engine.units

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor

/**
 * Formats amounts for reading, e.g. after scaling a recipe:
 * 1500 g → "1.5 kg", 0.33 cup → "⅓ cup", 0.5 tbsp → "1½ tsp".
 */
object UnitFormatter {

    private class Fraction(val value: Double, val glyph: String)

    private val eighth = Fraction(1.0 / 8, "⅛")
    private val quarter = Fraction(1.0 / 4, "¼")
    private val third = Fraction(1.0 / 3, "⅓")
    private val half = Fraction(1.0 / 2, "½")
    private val twoThirds = Fraction(2.0 / 3, "⅔")
    private val threeQuarters = Fraction(3.0 / 4, "¾")

    private val cupFractions = listOf(quarter, third, half, twoThirds, threeQuarters)
    private val tablespoonFractions = listOf(half)
    private val teaspoonFractions = listOf(eighth, quarter, half, threeQuarters)
    private val countFractions = listOf(quarter, third, half, twoThirds, threeQuarters)

    /** How close a count must be to a fraction to be shown as one. */
    private const val COUNT_FRACTION_TOLERANCE = 0.02

    /**
     * [amount] [unit] as readable text. Metric units move between g and kg,
     * ml and L; oz and lb likewise. Spoons and cups use the largest of cup,
     * tbsp and tsp that fits, rounded to a kitchen fraction. Other units are
     * kept as written, with a fraction when the amount is close to one.
     */
    fun format(amount: Double, unit: String?): String {
        require(amount.isFinite() && amount >= 0) { "amount must be finite and not negative, was $amount" }
        val global = GlobalUnit.of(UnitNames.normalise(unit))
        return when (global) {
            GlobalUnit.MILLIGRAM, GlobalUnit.GRAM, GlobalUnit.KILOGRAM ->
                metric(amount * global.baseFactor, "g", "kg")
            GlobalUnit.MILLILITRE, GlobalUnit.LITRE ->
                metric(amount * global.baseFactor, "ml", "L")
            GlobalUnit.OUNCE, GlobalUnit.POUND -> {
                val ounces = amount * global.baseFactor / GlobalUnit.OUNCE.baseFactor
                if (round(ounces).toDouble() >= 16) "${decimal(ounces / 16)} lb" else "${decimal(ounces)} oz"
            }
            GlobalUnit.TEASPOON, GlobalUnit.TABLESPOON, GlobalUnit.CUP -> kitchen(amount * global.baseFactor)
            null -> {
                val written = unit?.trim().orEmpty()
                val number = count(amount)
                if (written.isEmpty()) number else "$number $written"
            }
        }
    }

    private fun metric(base: Double, small: String, large: String): String =
        if (round(base).toDouble() >= 1000) "${decimal(base / 1000)} $large" else "${decimal(base)} $small"

    /** 4 tbsp (60 ml) reads as ¼ cup, given the 250 ml cup. */
    private const val CUP_FROM_ML = 60.0

    private fun kitchen(ml: Double): String {
        val (value, symbol, fractions) = when {
            ml >= CUP_FROM_ML -> Triple(ml / GlobalUnit.CUP.baseFactor, "cup", cupFractions)
            ml >= GlobalUnit.TABLESPOON.baseFactor -> Triple(ml / GlobalUnit.TABLESPOON.baseFactor, "tbsp", tablespoonFractions)
            else -> Triple(ml / GlobalUnit.TEASPOON.baseFactor, "tsp", teaspoonFractions)
        }
        var whole = floor(value).toLong()
        val rest = value - whole
        val nearest = fractions.minBy { abs(it.value - rest) }
        var fraction: Fraction? = null
        when {
            rest > (1 + nearest.value) / 2 -> whole += 1
            rest >= nearest.value / 2 -> fraction = nearest
        }
        if (whole == 0L && fraction == null && ml > 0) fraction = fractions.first()
        val number = join(whole, fraction)
        val label = if (symbol == "cup" && (whole > 1 || (whole == 1L && fraction != null))) "cups" else symbol
        return "$number $label"
    }

    private fun count(amount: Double): String {
        val whole = floor(amount).toLong()
        val rest = amount - whole
        return when {
            rest <= COUNT_FRACTION_TOLERANCE && (whole > 0 || amount == 0.0) -> whole.toString()
            rest >= 1 - COUNT_FRACTION_TOLERANCE -> (whole + 1).toString()
            else -> countFractions.firstOrNull { abs(it.value - rest) <= COUNT_FRACTION_TOLERANCE }
                ?.let { join(whole, it) }
                ?: decimal(amount)
        }
    }

    private fun join(whole: Long, fraction: Fraction?): String = when {
        fraction == null -> whole.toString()
        whole == 0L -> fraction.glyph
        else -> "$whole${fraction.glyph}"
    }

    /** [value] as shown: 2 significant digits below 1, 2 decimals below 10, 1 below 100, none above. */
    private fun round(value: Double): BigDecimal {
        val exact = BigDecimal.valueOf(value)
        return when {
            value >= 100 -> exact.setScale(0, RoundingMode.HALF_UP)
            value >= 10 -> exact.setScale(1, RoundingMode.HALF_UP)
            value >= 1 || value == 0.0 -> exact.setScale(2, RoundingMode.HALF_UP)
            else -> exact.round(MathContext(2, RoundingMode.HALF_UP))
        }
    }

    private fun decimal(value: Double): String = round(value).stripTrailingZeros().toPlainString()
}
