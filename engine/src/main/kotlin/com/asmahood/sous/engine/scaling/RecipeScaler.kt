package com.asmahood.sous.engine.scaling

import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.engine.units.GlobalUnit
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/** One recipe line at a number of portions. The [source] line is never changed. */
data class ScaledLine(
    /** The line as saved, with its ingredient and its amount at the recipe's own servings. */
    val source: RecipeLine,
    /** The amount to use, in [unit]; null for "to taste". */
    val amount: Double?,
    /** The unit as written on the line; null for a plain count. */
    val unit: String?,
    /** [amount] [unit] as readable text ("1.5 kg", "⅓ cup", "3 cloves", "3"); null for "to taste". */
    val display: String?,
    /** True when a count was rounded up to a whole unit: shown with "≈". */
    val approximate: Boolean,
    /** How much of the ingredient the line needs as shown, rounded counts included: for stock statuses. */
    val base: LineAmount,
    /** The exactly proportional amount, before any count rounding: for reserving stock. */
    val exactBase: LineAmount,
)

/** A recipe at [portions]. The [recipe] is the saved one, times included, unchanged. */
data class ScaledRecipe(
    val recipe: Recipe,
    val portions: Int,
    /** [portions] divided by the recipe's servings. */
    val factor: Double,
    /** The recipe's lines in order. */
    val lines: List<ScaledLine>,
)

/**
 * Scales a recipe's amounts to a number of portions. Every amount scales in
 * proportion to the recipe's servings and reads in a friendly unit through
 * [UnitFormatter]. A count-style line (no unit, or a unit that isn't a
 * [GlobalUnit]: eggs, cloves, cans) that scales to a fraction rounds up to
 * the next whole unit and is marked approximate. "To taste" lines and times
 * aren't scaled.
 */
object RecipeScaler {

    /** Scaled counts this close to a whole number are taken as whole, so float noise doesn't round up. */
    private const val WHOLE_TOLERANCE = 1e-9

    /** How much to multiply a recipe's amounts by to make [portions] instead of [servings]. */
    fun factor(servings: Int, portions: Int): Double {
        require(servings > 0) { "servings must be positive, was $servings" }
        require(portions > 0) { "portions must be positive, was $portions" }
        return portions.toDouble() / servings
    }

    /** [recipe], whose lines are [lines], at [portions]. */
    fun scale(recipe: Recipe, lines: List<RecipeLine>, portions: Int): ScaledRecipe {
        require(lines.all { it.line.recipeId == recipe.id }) { "lines must belong to recipe ${recipe.id}" }
        val factor = factor(recipe.servings, portions)
        return ScaledRecipe(recipe, portions, factor, lines.map { scaleLine(it, factor) })
    }

    /** The snapshot's recipe [recipeId] at [portions]; null if there is no such recipe. */
    fun scale(snapshot: KitchenSnapshot, recipeId: Long, portions: Int): ScaledRecipe? =
        snapshot.recipe(recipeId)?.let { scale(it, snapshot.linesOf(recipeId), portions) }

    /** [line] with its amounts multiplied by [factor]. */
    fun scaleLine(line: RecipeLine, factor: Double): ScaledLine {
        require(factor.isFinite() && factor > 0) { "factor must be positive, was $factor" }
        val written = line.line.amount
            ?: return ScaledLine(line, null, null, null, false, LineAmount.ToTaste, LineAmount.ToTaste)
        val unit = line.line.unit
        val exact = written * factor
        val countUnit = countUnitOf(unit)
        val rounds = countUnit != null && factor != 1.0
        val shown = if (rounds) wholeAtLeast(exact) else exact
        val display = if (countUnit != null) {
            UnitFormatter.format(shown, countUnit.takeIf { it != UnitConverter.PLAIN_COUNT_UNIT }?.let { plural(it, shown) })
        } else {
            UnitFormatter.format(shown, unit)
        }
        return ScaledLine(
            source = line,
            amount = shown,
            unit = unit,
            display = display,
            approximate = rounds && !isWhole(exact),
            base = scaledBase(line.amount, if (written == 0.0) factor else shown / written),
            exactBase = scaledBase(line.amount, factor),
        )
    }

    /**
     * The normalised unit of a count-style line ([UnitConverter.PLAIN_COUNT_UNIT]
     * for a plain count), or null when [unit] is a [GlobalUnit].
     */
    private fun countUnitOf(unit: String?): String? {
        val normalised = UnitNames.normalise(unit) ?: return UnitConverter.PLAIN_COUNT_UNIT
        return if (GlobalUnit.of(normalised) == null) normalised else null
    }

    private fun isWhole(value: Double): Boolean =
        abs(value - value.roundToLong()) <= WHOLE_TOLERANCE * max(1.0, value)

    /** [value] as a whole number, rounded up unless it is already whole. */
    private fun wholeAtLeast(value: Double): Double =
        if (isWhole(value)) value.roundToLong().toDouble() else ceil(value)

    private fun scaledBase(amount: LineAmount, by: Double): LineAmount = when (amount) {
        is LineAmount.Base -> amount.copy(amount = amount.amount * by)
        LineAmount.ToTaste, is LineAmount.Unconverted -> amount
    }

    private val pluralOfIrregular: Map<String, String> =
        UnitNames.irregularPlurals.entries.associate { (plural, singular) -> singular to plural }
    private val esEnding = Regex("(ch|sh|ss|x)$")
    private val consonantY = Regex("[^aeiou]y$")

    /** The singular count [unit] as read with [amount]: "clove", "cloves". */
    internal fun plural(unit: String, amount: Double): String {
        if (amount <= 1) return unit
        val words = unit.split(' ')
        val last = words.last()
        val plural = pluralOfIrregular[last] ?: when {
            esEnding.containsMatchIn(last) -> last + "es"
            consonantY.containsMatchIn(last) -> last.dropLast(1) + "ies"
            else -> last + "s"
        }
        return (words.dropLast(1) + plural).joinToString(" ")
    }
}
