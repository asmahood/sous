package com.asmahood.sous.engine.grocery

import com.asmahood.sous.engine.match.MadeAhead
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.Availability
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.PlannedMeal
import com.asmahood.sous.engine.units.Plurals
import com.asmahood.sous.engine.units.UnitFormatter
import java.time.LocalDate
import kotlin.math.ceil

/**
 * Works out what the plan and the kitchen need to buy: the grocery list's
 * auto items (#25 AC1-AC5).
 *
 * - Planned meals: the planned COOK meals from today through the next
 *   [HORIZON_DAYS] days. Each ingredient's shortfall is what the plan
 *   simulation couldn't allocate to those meals: scaled to their portions,
 *   across all their dishes (rubs and marinades included), after the stock
 *   that's left once earlier meals have their share. Each meal it's short for
 *   is a source, with its amount.
 * - A required "to taste" or unconverted line counts as needed, without an
 *   amount, when its ingredient has no unreserved stock still good on the
 *   meal's date and the meal has none reserved (as [Matcher] checks presence).
 * - A planned rub or marinade with a made-ahead batch still good on the meal's
 *   date ([MadeAhead]) needs nothing: the batch stands in for its lines, as in
 *   [PlanSimulator].
 * - A level-tracked staple that's [Level.LOW] or [Level.OUT] is an item when
 *   it has a stock row, or when a planned meal needs it and it's OUT. Never
 *   stocked staples aren't listed otherwise, so the seeded catalog doesn't
 *   flood the list. Planned meals that need a LOW or OUT staple are its sources.
 * - A keep-stocked ingredient whose unreserved stock is below its minimum is an
 *   item; the top-up to the minimum adds to any planned shortfall.
 * - A meal's need covered by a [SubstituteCover] (by default the simulation's
 *   covers) isn't added but is reported in [GroceryAutoItems.substitutions],
 *   unless [BuyOriginal] asks for the original. A covered exact line is no
 *   longer a simulated shortfall, so its amount is the cover's shortfall.
 * - Optional lines never count.
 *
 * The result depends only on the inputs: items by name then id, sources and
 * substitutions in cooking order.
 */
object GroceryAutoItemBuilder {

    /** Planned meals this many days from today, today included, are shopped for. */
    const val HORIZON_DAYS = 7L

    /** Amounts this small are floating-point dust, as in the plan simulator. */
    private const val EPSILON = 1e-9

    fun build(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation = PlanSimulator.simulate(kitchen),
        covers: List<SubstituteCover> = simulation.covers,
        buyOriginal: Set<BuyOriginal> = emptySet(),
    ): GroceryAutoItems {
        val end = kitchen.today.plusDays(HORIZON_DAYS)
        val meals = kitchen.plannedCookMeals(from = kitchen.today).filter { it.slot.date.isBefore(end) }
        val coversByNeed = covers.groupBy { it.mealId to it.ingredientId }
        val coverOf = coversByNeed.mapValues { (_, list) -> list.flatMap { it.substituteIds }.distinct() }
        val coveredShortfall = coversByNeed.mapNotNull { (need, list) ->
            list.mapNotNull { it.shortfall }.takeIf { it.isNotEmpty() }?.let { need to it.sum() }
        }.toMap()

        val availableByDate = mutableMapOf<LocalDate, Map<Long, Availability>>()
        val sources = mutableMapOf<Long, MutableList<GroceryMealSource>>()
        val substitutions = mutableListOf<GrocerySubstitution>()
        for (planned in meals) {
            val name = mealName(planned)
            val covered = coveredShortfall.filterKeys { it.first == planned.meal.id }.mapKeys { it.key.second }
            val available = availableByDate.getOrPut(planned.slot.date) {
                PlanSimulator.availableOn(kitchen, simulation, planned.slot.date)
            }
            for ((ingredient, amount) in mealNeeds(kitchen, simulation, planned, covered, available)) {
                val source = GroceryMealSource(
                    mealId = planned.meal.id,
                    date = planned.slot.date,
                    mealType = planned.slot.mealType,
                    name = name,
                    amount = amount,
                    mealCreatedAt = planned.meal.createdAt,
                )
                val substituteIds = coverOf[planned.meal.id to ingredient.id]
                if (substituteIds != null) {
                    val bought = BuyOriginal(planned.meal.id, ingredient.id) in buyOriginal
                    substitutions += GrocerySubstitution(
                        mealId = source.mealId,
                        date = source.date,
                        mealType = source.mealType,
                        name = name,
                        ingredient = ingredient,
                        substitutes = substituteIds.mapNotNull { kitchen.ingredient(it) },
                        shortfall = amount,
                        boughtOriginal = bought,
                    )
                    if (!bought) continue
                }
                sources.getOrPut(ingredient.id) { mutableListOf() } += source
            }
        }

        val items = kitchen.ingredients.sortedWith(compareBy({ it.name.lowercase() }, { it.id })).mapNotNull { ingredient ->
            item(kitchen, simulation, ingredient, sources[ingredient.id].orEmpty())
        }
        return GroceryAutoItems(items = items, substitutions = substitutions)
    }

    private fun item(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        ingredient: Ingredient,
        sources: List<GroceryMealSource>,
    ): GroceryAutoItem? {
        val stapleLevel = if (ingredient.trackingMode == TrackingMode.LEVEL) {
            Matcher.stapleLevel(kitchen, ingredient).takeIf { it != Level.FULL }
        } else {
            null
        }
        val listedStaple = stapleLevel != null && (kitchen.batchesOf(ingredient.id).isNotEmpty() || sources.isNotEmpty())
        val keepStocked = keepStocked(simulation, ingredient)
        if (sources.isEmpty() && !listedStaple && keepStocked == null) return null

        val shortfall = sources.sumOf { it.amount ?: 0.0 }
        val topUp = keepStocked?.let { it.min - it.have } ?: 0.0
        val amount = (shortfall + topUp).takeIf { it > EPSILON }
        return GroceryAutoItem(
            ingredient = ingredient,
            amount = amount,
            baseUnit = ingredient.baseUnit,
            displayAmount = amount?.let { displayAmount(it, ingredient) },
            shortfall = shortfall,
            sources = sources,
            stapleLevel = stapleLevel,
            keepStocked = keepStocked,
        )
    }

    private fun keepStocked(simulation: PlanSimulation, ingredient: Ingredient): KeepStockedShortfall? {
        val min = ingredient.keepStockedMin ?: return null
        if (ingredient.trackingMode != TrackingMode.EXACT) return null
        val have = simulation.availableNow(ingredient.id).amount
        return if (have < min - EPSILON) KeepStockedShortfall(have = have, min = min) else null
    }

    /**
     * What [planned] needs bought, by ingredient in line order: the simulated
     * shortfall, or null for a need without an amount. [covered] maps an
     * ingredient the meal's covers made up for to their shortfall: a need,
     * though no longer a simulated one. [available] is the unreserved stock on
     * the meal's date.
     */
    private fun mealNeeds(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        planned: PlannedMeal,
        covered: Map<Long, Double>,
        available: Map<Long, Availability>,
    ): Map<Ingredient, Double?> {
        val mealId = planned.meal.id
        val short = covered + simulation.shortfallsOf(mealId).associate { it.ingredientId to it.missing }
        val needs = linkedMapOf<Ingredient, Double?>()
        for (dish in planned.dishes) {
            val recipe = dish.recipeId?.let { kitchen.recipe(it) } ?: continue
            if (dish.role == DishRole.SEASONING && MadeAhead.batchFor(kitchen, recipe.id, planned.slot.date) != null) continue
            for (line in kitchen.linesOf(recipe.id)) {
                if (line.optional) continue
                val ingredient = line.ingredient
                val needed = when {
                    ingredient.trackingMode == TrackingMode.LEVEL ->
                        Matcher.stapleLevel(kitchen, ingredient) != Level.FULL
                    line.amount is LineAmount.Base -> ingredient.id in short
                    else -> noStockFor(simulation, available, mealId, ingredient.id)
                }
                if (needed && (ingredient !in needs || needs[ingredient] == null)) {
                    needs[ingredient] = short[ingredient.id]
                }
            }
        }
        return needs
    }

    /** Whether the meal has none of the ingredient: none unreserved in [available], none reserved for it. */
    private fun noStockFor(
        simulation: PlanSimulation,
        available: Map<Long, Availability>,
        mealId: Long,
        ingredientId: Long,
    ): Boolean {
        val own = simulation.reservationsFor(mealId).filter { it.ingredientId == ingredientId }.sumOf { it.amount }
        return (available[ingredientId]?.amount ?: 0.0) + own <= EPSILON
    }

    /** The meal's name: its main dish, else its first dish. */
    private fun mealName(planned: PlannedMeal): String =
        (planned.dishes.firstOrNull { it.role == DishRole.MAIN } ?: planned.dishes.firstOrNull())?.recipeName.orEmpty()

    /** [amount] base units of [ingredient] for reading; counts round up to whole ones ("2 eggs"). */
    internal fun displayAmount(amount: Double, ingredient: Ingredient): String = when (ingredient.baseUnit) {
        BaseUnit.GRAM -> UnitFormatter.format(amount, "g")
        BaseUnit.MILLILITRE -> UnitFormatter.format(amount, "ml")
        BaseUnit.EACH -> {
            val count = ceil(amount - EPSILON)
            UnitFormatter.format(count, ingredient.eachUnitName?.let { Plurals.forCount(it, count) })
        }
    }
}
