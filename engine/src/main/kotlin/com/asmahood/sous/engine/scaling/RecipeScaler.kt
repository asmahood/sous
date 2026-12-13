package com.asmahood.sous.engine.scaling

import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.engine.units.GlobalUnit
import com.asmahood.sous.engine.units.Plurals
import com.asmahood.sous.engine.units.ShortfallFormatter
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import kotlin.math.abs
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
    /** True when a count was rounded up to a whole or kitchen fraction it isn't exactly: shown with "≈". */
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
 * [GlobalUnit]: eggs, cloves, cans) rounds up to the next whole or kitchen
 * fraction (¼ ⅓ ½ ⅔ ¾, as [ShortfallFormatter] rounds what a line needs) and
 * is marked approximate when that isn't its exact amount. "To taste" lines
 * and times aren't scaled.
 */
object RecipeScaler {

    /** Scaled counts this close to a whole or fraction are taken as it, so float noise doesn't round up. */
    private const val SAME_TOLERANCE = 1e-9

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

    /**
     * The snapshot's rub or marinade [seasoningId] at [base]'s portions (#14 AC5): a seasoning's
     * servings are the portions of a base it seasons. Null if there is no such recipe.
     */
    fun scaleSeasoning(snapshot: KitchenSnapshot, seasoningId: Long, base: ScaledRecipe): ScaledRecipe? =
        scale(snapshot, seasoningId, base.portions)

    /** [line] with its amounts multiplied by [factor]. */
    fun scaleLine(line: RecipeLine, factor: Double): ScaledLine {
        require(factor.isFinite() && factor > 0) { "factor must be positive, was $factor" }
        val written = line.line.amount
            ?: return ScaledLine(line, null, null, null, false, LineAmount.ToTaste, LineAmount.ToTaste)
        val unit = line.line.unit
        val exact = written * factor
        val countUnit = countUnitOf(unit)
        val rounds = countUnit != null && factor != 1.0
        val shown = if (rounds) kitchenAmount(exact) else exact
        val display = if (countUnit != null) {
            UnitFormatter.format(shown, countUnit.takeIf { it != UnitConverter.PLAIN_COUNT_UNIT }?.let { Plurals.forCount(it, shown) })
        } else {
            UnitFormatter.format(shown, unit)
        }
        return ScaledLine(
            source = line,
            amount = shown,
            unit = unit,
            display = display,
            approximate = rounds && !same(shown, exact),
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

    private fun same(a: Double, b: Double): Boolean = abs(a - b) <= SAME_TOLERANCE * max(1.0, b)

    /**
     * [value] as a count reads in a recipe: up to the next whole or kitchen fraction ("½", "2⅓"),
     * so it never reads as less than the recipe needs. A whole number stays as it is.
     */
    private fun kitchenAmount(value: Double): Double {
        val whole = value.roundToLong().toDouble()
        if (same(whole, value)) return whole
        return ShortfallFormatter.round(value, ShortfallFormatter.Rounding.UP) ?: value
    }

    private fun scaledBase(amount: LineAmount, by: Double): LineAmount = when (amount) {
        is LineAmount.Base -> amount.copy(amount = amount.amount * by)
        LineAmount.ToTaste, is LineAmount.Unconverted -> amount
    }
}
