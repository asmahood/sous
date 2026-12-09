package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.PlannedMeal
import java.time.LocalDate

/**
 * Works out what planned meals claim from inventory (#40) and what is left for
 * cooking now (#8 AC3, #29).
 *
 * Planned COOK meals from today on are taken in cooking order. Each meal's
 * dishes are scaled to the meal's portions, and every exact line is allocated
 * from batches of its ingredient still good on the meal's date: unfrozen
 * batches before freezer ones, then earliest use-by, then batch id. What can't
 * be allocated is the meal's shortfall.
 *
 * Not allocated: "to taste" and unconverted lines, optional lines, and
 * level-tracked staples (checked by level only, never reserved). Leftovers and
 * prepared items are not ingredient stock.
 */
object PlanSimulator {

    /** Amounts this small are floating-point dust, not stock or shortage. */
    private const val EPSILON = 1e-9

    fun simulate(kitchen: KitchenSnapshot): PlanSimulation {
        val remaining = mutableMapOf<Long, Double>()
        val reservations = mutableListOf<Reservation>()
        val shortfalls = mutableListOf<Shortfall>()
        val frozenDraws = mutableListOf<FrozenDraw>()

        for (planned in kitchen.plannedCookMeals(from = kitchen.today)) {
            val claims = MealClaims()
            for ((ingredientId, needed) in neededLines(kitchen, planned)) {
                var left = needed
                for (batch in eligibleBatches(kitchen, ingredientId, planned.slot.date)) {
                    if (left <= EPSILON) break
                    val have = remaining.getOrPut(batch.id) { batch.amount!! }
                    if (have <= EPSILON) continue
                    val take = minOf(have, left)
                    remaining[batch.id] = have - take
                    left -= take
                    claims.reserve(batch, take)
                }
                claims.need(ingredientId, needed, left)
            }
            reservations += claims.reservations(planned)
            shortfalls += claims.shortfalls(planned.meal.id)
            frozenDraws += claims.frozenDraws(planned.meal.id)
        }

        return PlanSimulation(
            reservations = reservations,
            shortfalls = shortfalls,
            frozenDraws = frozenDraws,
            available = availableOn(kitchen, remaining, kitchen.today),
        )
    }

    /**
     * Unreserved stock by ingredient as it will stand on [date]: like
     * [PlanSimulation.available], but only batches still good on [date], so
     * nothing counts after its use-by. [simulation] must come from [kitchen].
     */
    fun availableOn(kitchen: KitchenSnapshot, simulation: PlanSimulation, date: LocalDate): Map<Long, Availability> {
        val reserved = simulation.reservations.groupBy({ it.batchId }, { it.amount }).mapValues { it.value.sum() }
        val remaining = kitchen.inventory
            .filter { it.id in reserved && it.amount != null }
            .associate { it.id to it.amount!! - reserved.getValue(it.id) }
        return availableOn(kitchen, remaining, date)
    }

    /** [amount] for the recipe's [servings], scaled to [portions]. */
    internal fun scaledAmount(amount: Double, servings: Int, portions: Int): Double =
        amount * portions / servings

    /** The meal's allocatable lines in order, as (ingredient id, scaled amount). */
    private fun neededLines(kitchen: KitchenSnapshot, planned: PlannedMeal): List<Pair<Long, Double>> =
        planned.dishes.flatMap { dish ->
            val recipe = dish.recipeId?.let { kitchen.recipe(it) } ?: return@flatMap emptyList()
            kitchen.linesOf(recipe.id).mapNotNull { line ->
                val amount = line.amount as? LineAmount.Base ?: return@mapNotNull null
                if (line.optional || line.ingredient.trackingMode == TrackingMode.LEVEL) return@mapNotNull null
                line.ingredient.id to scaledAmount(amount.amount, recipe.servings, planned.meal.portions)
            }
        }

    /** Exact batches of the ingredient still good on [date], in allocation order. */
    private fun eligibleBatches(kitchen: KitchenSnapshot, ingredientId: Long, date: LocalDate): List<InventoryItem> =
        kitchen.batchesOf(ingredientId)
            .filter { it.amount != null && goodOn(it, date) }
            .sortedWith(
                compareBy<InventoryItem>({ it.location == Location.FREEZER }, { it.useBy ?: LocalDate.MAX }, { it.id }),
            )

    private fun goodOn(batch: InventoryItem, date: LocalDate): Boolean = batch.useBy?.let { !it.isBefore(date) } ?: true

    private fun availableOn(kitchen: KitchenSnapshot, remaining: Map<Long, Double>, date: LocalDate): Map<Long, Availability> =
        kitchen.ingredients.sortedBy { it.id }.mapNotNull { ingredient ->
            val batches = kitchen.batchesOf(ingredient.id).filter { it.amount != null && goodOn(it, date) }
            if (batches.isEmpty()) return@mapNotNull null
            fun left(batch: InventoryItem) = (remaining[batch.id] ?: batch.amount!!).coerceAtLeast(0.0)
            ingredient.id to Availability(
                amount = batches.sumOf(::left),
                frozenAmount = batches.filter { it.location == Location.FREEZER }.sumOf(::left),
            )
        }.toMap()

    /** One meal's draws and needs, merged per batch and per ingredient in first-seen order. */
    private class MealClaims {
        private val byBatch = linkedMapOf<Long, Pair<InventoryItem, Double>>()
        private val needed = linkedMapOf<Long, Double>()
        private val missing = linkedMapOf<Long, Double>()
        private val frozen = linkedMapOf<Long, Double>()

        fun reserve(batch: InventoryItem, amount: Double) {
            byBatch[batch.id] = batch to (byBatch[batch.id]?.second ?: 0.0) + amount
            if (batch.location == Location.FREEZER) {
                frozen.merge(batch.ingredientId!!, amount, Double::plus)
            }
        }

        fun need(ingredientId: Long, amount: Double, short: Double) {
            needed.merge(ingredientId, amount, Double::plus)
            missing.merge(ingredientId, short.coerceAtLeast(0.0), Double::plus)
        }

        fun reservations(planned: PlannedMeal): List<Reservation> = byBatch.values.map { (batch, amount) ->
            Reservation(
                batchId = batch.id,
                ingredientId = batch.ingredientId!!,
                mealId = planned.meal.id,
                date = planned.slot.date,
                mealType = planned.slot.mealType,
                amount = amount,
            )
        }

        fun shortfalls(mealId: Long): List<Shortfall> = missing.filterValues { it > EPSILON }.map { (id, short) ->
            Shortfall(mealId = mealId, ingredientId = id, needed = needed.getValue(id), missing = short)
        }

        fun frozenDraws(mealId: Long): List<FrozenDraw> =
            frozen.map { (id, amount) -> FrozenDraw(mealId = mealId, ingredientId = id, amount = amount) }
    }
}
