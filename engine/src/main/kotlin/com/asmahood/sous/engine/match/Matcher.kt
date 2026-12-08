package com.asmahood.sous.engine.match

import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.scaling.ScaledRecipe
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import java.time.Duration

/**
 * Matches a recipe at some portions against what's available now (#8 AC1-AC3,
 * #29): a status per line, a bucket, and the caveats for cooking it tonight.
 *
 * Line statuses:
 * - A level-tracked staple shows its best unexpired level (none: OUT),
 *   whatever the line's amount. It counts as missing only when OUT.
 * - A "to taste" or unconverted line is checked for presence only: any
 *   unreserved stock is [LineStatus.Present], none is [LineStatus.Missing].
 * - An exact line compares its scaled amount (rounded counts included) with
 *   the unreserved stock from [PlanSimulation.availableNow]: enough is
 *   [LineStatus.InStock], at least [SLIGHTLY_SHORT_FRACTION] of it is
 *   [LineStatus.SlightlyShort], less is [LineStatus.Short], none is
 *   [LineStatus.Missing].
 *
 * Lines of the same ingredient share its stock, unfrozen first: required lines
 * in recipe order, then optional ones, so an optional line never takes stock a
 * required one needs. A line that has to draw on frozen stock needs thawing.
 *
 * The bucket counts the distinct ingredients of required lines that are
 * Missing, Short or a staple that's OUT. Slightly short isn't missing.
 */
object Matcher {

    /** A line with at least this share of what it needs is slightly short, not short. */
    const val SLIGHTLY_SHORT_FRACTION = 0.8

    /** At most this many missing ingredients is [Bucket.ALMOST]. */
    const val ALMOST_MAX_MISSING = 3

    /** Amounts this small are floating-point dust, as in the plan simulator. */
    private const val EPSILON = 1e-9

    private const val MINUTES_PER_HOUR = 60.0

    /** The snapshot's recipe [recipeId] at [portions]; null if there is no such recipe. */
    fun match(kitchen: KitchenSnapshot, simulation: PlanSimulation, recipeId: Long, portions: Int): RecipeMatch? =
        RecipeScaler.scale(kitchen, recipeId, portions)?.let { match(kitchen, simulation, it) }

    /** [recipe], already scaled, against the unreserved stock in [simulation]. */
    fun match(kitchen: KitchenSnapshot, simulation: PlanSimulation, recipe: ScaledRecipe): RecipeMatch {
        val pools = mutableMapOf<Long, Pool>()
        val reservations = reservationsByIngredient(simulation)
        val order = recipe.lines.indices.sortedBy { recipe.lines[it].source.optional }
        val matched = arrayOfNulls<LineMatch>(recipe.lines.size)
        for (index in order) {
            val line = recipe.lines[index]
            val ingredient = line.source.ingredient
            val pool = pools.getOrPut(ingredient.id) { Pool.of(simulation, ingredient.id) }
            matched[index] = matchLine(kitchen, line, pool, reservations[ingredient.id].orEmpty())
        }
        val lines = matched.map { it!! }
        val missing = lines.filter { it.countsAsMissing }.map { it.ingredient }.distinctBy { it.id }
        return RecipeMatch(
            recipe = recipe,
            lines = lines,
            missing = missing,
            bucket = bucketOf(missing.size),
            caveats = caveats(kitchen, recipe, lines),
        )
    }

    /** The bucket for [missingCount] missing ingredients. */
    fun bucketOf(missingCount: Int): Bucket {
        require(missingCount >= 0) { "missingCount must not be negative, was $missingCount" }
        return when {
            missingCount == 0 -> Bucket.READY
            missingCount <= ALMOST_MAX_MISSING -> Bucket.ALMOST
            else -> Bucket.NEEDS_SHOPPING
        }
    }

    private fun matchLine(
        kitchen: KitchenSnapshot,
        line: ScaledLine,
        pool: Pool,
        reserved: List<LineReservation>,
    ): LineMatch {
        val ingredient = line.source.ingredient
        var needsThaw = false
        val status = when {
            ingredient.trackingMode == TrackingMode.LEVEL -> LineStatus.Staple(stapleLevel(kitchen, ingredient))
            else -> when (val amount = line.base) {
                is LineAmount.Base -> {
                    val have = pool.total
                    needsThaw = pool.take(amount.amount) > EPSILON
                    exactStatus(have, amount)
                }
                LineAmount.ToTaste, is LineAmount.Unconverted -> presence(pool, amount).also {
                    needsThaw = it is LineStatus.Present && pool.unfrozen <= EPSILON
                }
            }
        }
        return LineMatch(
            line = line,
            status = status,
            optional = line.source.optional,
            needsThaw = needsThaw,
            reserved = if (ingredient.trackingMode == TrackingMode.EXACT) reserved else emptyList(),
        )
    }

    private fun exactStatus(have: Double, amount: LineAmount.Base): LineStatus {
        val needed = amount.amount
        return when {
            have >= needed - EPSILON -> LineStatus.InStock(have, needed, amount.baseUnit)
            have >= needed * SLIGHTLY_SHORT_FRACTION - EPSILON -> LineStatus.SlightlyShort(have, needed, amount.baseUnit)
            have > EPSILON -> LineStatus.Short(have, needed, amount.baseUnit)
            else -> LineStatus.Missing
        }
    }

    private fun presence(pool: Pool, amount: LineAmount): LineStatus {
        if (pool.total <= EPSILON) return LineStatus.Missing
        val reason = if (amount is LineAmount.ToTaste) PresenceCheck.TO_TASTE else PresenceCheck.UNCONVERTED
        return LineStatus.Present(reason)
    }

    /** The best level among the staple's unexpired level batches; OUT if there are none. */
    private fun stapleLevel(kitchen: KitchenSnapshot, ingredient: Ingredient): Level =
        kitchen.batchesOf(ingredient.id)
            .filter { batch -> batch.level != null && batch.useBy?.isBefore(kitchen.today) != true }
            .minOfOrNull { it.level!! } ?: Level.OUT

    /** Each ingredient's reservations, merged per planned meal, in cooking order. */
    private fun reservationsByIngredient(simulation: PlanSimulation): Map<Long, List<LineReservation>> =
        simulation.reservations.groupBy { it.ingredientId }.mapValues { (_, list) ->
            list.groupBy { it.mealId }.map { (mealId, perMeal) ->
                val first = perMeal.first()
                LineReservation(mealId, first.date, first.mealType, perMeal.sumOf { it.amount })
            }
        }

    private fun caveats(kitchen: KitchenSnapshot, recipe: ScaledRecipe, lines: List<LineMatch>): List<TonightCaveat> {
        val caveats = mutableListOf<TonightCaveat>()
        val thaw = lines.filter { it.needsThaw }.map { it.ingredient }.distinctBy { it.id }
        if (thaw.isNotEmpty()) caveats += TonightCaveat.Thaw(thaw)
        marinadeCaveat(kitchen, recipe)?.let { caveats += it }
        return caveats
    }

    private fun marinadeCaveat(kitchen: KitchenSnapshot, recipe: ScaledRecipe): TonightCaveat? {
        val minHours = recipe.recipe.marinateMinHours
        if (recipe.recipe.seasoning != Seasoning.MARINATED || minHours == null) return null
        val hoursLeft = hoursUntilDinner(kitchen)
        return if (minHours > hoursLeft + EPSILON) TonightCaveat.MarinadeWontFit(minHours, hoursLeft) else null
    }

    /** Hours from now to today's dinner time; 0 once it has passed. */
    internal fun hoursUntilDinner(kitchen: KitchenSnapshot): Double =
        (Duration.between(kitchen.currentTime, kitchen.settings.dinnerTime).toMinutes() / MINUTES_PER_HOUR)
            .coerceAtLeast(0.0)

    /** An ingredient's unreserved stock still free for this recipe. */
    private class Pool(var unfrozen: Double, var frozen: Double) {
        val total: Double get() = unfrozen + frozen

        /** Takes up to [amount], unfrozen first; returns how much came from the freezer. */
        fun take(amount: Double): Double {
            val fromUnfrozen = minOf(unfrozen, amount).coerceAtLeast(0.0)
            val fromFrozen = minOf(frozen, amount - fromUnfrozen).coerceAtLeast(0.0)
            unfrozen -= fromUnfrozen
            frozen -= fromFrozen
            return fromFrozen
        }

        companion object {
            fun of(simulation: PlanSimulation, ingredientId: Long): Pool {
                val available = simulation.availableNow(ingredientId)
                return Pool(unfrozen = available.unfrozenAmount, frozen = available.frozenAmount)
            }
        }
    }
}
