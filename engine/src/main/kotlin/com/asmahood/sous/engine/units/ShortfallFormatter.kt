package com.asmahood.sous.engine.units

import com.asmahood.sous.engine.model.BaseUnit
import kotlin.math.ceil
import kotlin.math.floor

/**
 * How short amounts read, the one place they are formatted: "2 cartons short", "⅓ can short",
 * "have 1 carton of 1¼ cartons". Grams and millilitres read as [UnitFormatter] has them; a count
 * of the ingredient's own unit rounds to a whole or a kitchen fraction (¼ ⅓ ½ ⅔ ¾) and its unit
 * name pluralises with [Plurals].
 */
object ShortfallFormatter {

    /** How a count rounds. */
    enum class Rounding {
        /** What's missing: up to the next fraction below 1 ("⅓ can"), up to a whole count from 1 ("2 cartons"). */
        SHORTFALL,

        /** What a line needs: up to the next whole or fraction ("1¼ cartons"). */
        UP,

        /** What there is: down to a whole or fraction ("¾ carton"); less than ¼ reads as [UnitFormatter] has it. */
        DOWN,

        /** What to buy: up to a whole count ("2 cartons"). */
        WHOLE,
    }

    /** How far past a whole or fraction a count can be and still read as it: rounding dust, not more to buy. */
    private const val TOLERANCE = 0.02

    private val fractions = listOf(0.0, 1.0 / 4, 1.0 / 3, 1.0 / 2, 2.0 / 3, 3.0 / 4, 1.0)

    /** [amount] of an ingredient stored in [baseUnit] (a count names its unit [eachUnitName]), rounded as [rounding] says. */
    fun format(amount: Double, baseUnit: BaseUnit, eachUnitName: String?, rounding: Rounding = Rounding.SHORTFALL): String =
        when (baseUnit) {
            BaseUnit.GRAM -> UnitFormatter.format(amount, "g")
            BaseUnit.MILLILITRE -> UnitFormatter.format(amount, "ml")
            BaseUnit.EACH -> count(round(amount, rounding) ?: amount, eachUnitName)
        }

    /** The count [amount] rounds to; null when a positive amount would round down to nothing. */
    internal fun round(amount: Double, rounding: Rounding): Double? {
        require(amount.isFinite() && amount >= 0) { "amount must be finite and not negative, was $amount" }
        if (amount == 0.0) return 0.0
        val rounded = when (rounding) {
            Rounding.SHORTFALL -> if (amount > 1 + TOLERANCE) whole(amount) else up(amount)
            Rounding.UP -> up(amount)
            Rounding.DOWN -> down(amount)
            Rounding.WHOLE -> whole(amount)
        }
        return when {
            rounded > 0 -> rounded
            rounding == Rounding.DOWN -> null
            rounding == Rounding.WHOLE -> 1.0
            else -> fractions[1]
        }
    }

    private fun whole(amount: Double): Double = ceil(amount - TOLERANCE)

    private fun up(amount: Double): Double {
        val whole = floor(amount)
        val rest = amount - whole
        return whole + fractions.first { it >= rest - TOLERANCE }
    }

    private fun down(amount: Double): Double {
        val whole = floor(amount)
        val rest = amount - whole
        return whole + fractions.last { it <= rest + TOLERANCE }
    }

    private fun count(amount: Double, eachUnitName: String?): String =
        UnitFormatter.format(amount, eachUnitName?.takeIf { it.isNotBlank() }?.let { Plurals.forCount(it, amount) })
}
