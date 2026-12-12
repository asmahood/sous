package com.asmahood.sous.engine.compose

import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.protein.MainProteinSuggestion
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.score.Scorer
import com.asmahood.sous.engine.score.ScoringWeights
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import java.time.LocalDate

/** A side that goes with the main, matched and scored for the meal. */
data class SideSuggestion(
    val scored: ScoredRecipe,
    /**
     * True when the side shares a cuisine with the main, or with the chosen
     * cuisines when they're given; false for an untagged side that goes with
     * anything.
     */
    val sharesCuisine: Boolean,
) {
    val recipe: Recipe get() = scored.match.recipe.recipe
}

/**
 * Suggests sides for a main (#34 AC2, AC3).
 *
 * Which sides:
 * - Recipes of type [RecipeType.SIDE].
 * - If the main has cuisines, sides sharing at least one of them, plus sides
 *   with no cuisine ("goes with anything", always offered). Sides tagged only
 *   with other cuisines are left out. A main with no cuisine has nothing to
 *   filter by, so every side is offered.
 * - When cuisines are chosen (an "Italian night"), they replace the main's:
 *   sides sharing one of them, plus untagged sides, whatever the main's
 *   cuisines are.
 * - Not a side that repeats the main: one whose [mainIngredients] overlap the
 *   main's, or with the same main protein (other than [Protein.NONE] and
 *   [Protein.VEGETABLES]).
 *
 * How they rank: each side is matched at the meal's portions and ranked by
 * [Scorer.rank] for the slot (bucket, then score, then name and id). Whether a
 * side shares the cuisine doesn't change its place.
 *
 * Stock: sides are matched against what's left once the main has its share.
 * If the main is already planned in that slot, the plan simulation reserves
 * it; otherwise the main is added as a hypothetical planned meal at the given
 * portions before simulating; its reservations then show in the sides' line
 * matches under a meal id that isn't in the snapshot. A slot before today
 * isn't simulated, so nothing is reserved for it.
 *
 * Nothing is random and nothing reads the clock.
 */
object SideSuggester {

    /** How many of a recipe's heaviest lines count among its main ingredients. */
    const val TOP_BY_WEIGHT = 2

    /** Proteins that never make two recipes repeat each other. */
    private val NO_MAIN_PROTEIN = setOf(Protein.NONE, Protein.VEGETABLES)

    /**
     * Sides for main [mainId] in the [mealType] slot on [date], at [portions];
     * null if there's no such recipe.
     *
     * [cuisineIds] are the chosen cuisines: when set, sides must share one of
     * them or have no cuisine, and the main's own cuisines are ignored; an
     * empty set offers only untagged sides. Null filters by the main's
     * cuisines.
     */
    fun suggest(
        kitchen: KitchenSnapshot,
        mainId: Long,
        date: LocalDate,
        mealType: MealType,
        portions: Int,
        cuisineIds: Set<Long>? = null,
        weights: ScoringWeights = ScoringWeights.DEFAULT,
    ): List<SideSuggestion>? {
        require(portions > 0) { "portions must be positive, was $portions" }
        val main = kitchen.recipe(mainId) ?: return null
        val filterCuisines = cuisineIds ?: kitchen.cuisinesOf(mainId)
        // Chosen cuisines always filter, even an empty set; a main with no cuisine doesn't.
        val filters = cuisineIds != null || filterCuisines.isNotEmpty()
        val mainIngredients = mainIngredients(kitchen, mainId)
        val mainProtein = mainProtein(kitchen, main)
        val candidates = kitchen.recipes
            .filter { it.type == RecipeType.SIDE && it.id != mainId }
            .mapNotNull { side ->
                val cuisines = kitchen.cuisinesOf(side.id)
                val shares = (cuisines intersect filterCuisines).isNotEmpty()
                if (filters && cuisines.isNotEmpty() && !shares) return@mapNotNull null
                if (repeats(kitchen, side, mainIngredients, mainProtein)) return@mapNotNull null
                side.id to shares
            }
            .toMap()
        if (candidates.isEmpty()) return emptyList()
        val simulation = simulationWithMain(kitchen, main, date, mealType, portions)
        val matches = candidates.keys.map { Matcher.match(kitchen, simulation, it, portions)!! }
        return Scorer.scoreAll(matches, kitchen, simulation, date, mealType, weights)
            .map { SideSuggestion(it, candidates.getValue(it.match.recipe.recipe.id)) }
    }

    /**
     * The ingredient ids that make up recipe [recipeId]'s main ingredients:
     * from its required, exact-tracked lines,
     * 1. those of its main protein (set on the recipe, else suggested by
     *    [MainProteinSuggestion]; none for [Protein.NONE] and
     *    [Protein.VEGETABLES]), and
     * 2. the [TOP_BY_WEIGHT] heaviest by grams, summed per ingredient. Gram
     *    ingredients weigh their base amount; others weigh through their own
     *    g unit, and millilitres count as grams without one. Lines that can't be
     *    weighed ("to taste", unconverted, counted without a g unit) take no
     *    place. A tie goes to the ingredient whose first line comes earlier.
     *
     * Optional lines and level-tracked staples never count, so a shared garnish
     * or pinch of spice doesn't make two recipes repeat. Empty for an unknown
     * recipe.
     */
    fun mainIngredients(kitchen: KitchenSnapshot, recipeId: Long): Set<Long> {
        val recipe = kitchen.recipe(recipeId) ?: return emptySet()
        val lines = kitchen.linesOf(recipeId)
            .sortedBy { it.line.position }
            .filter { !it.optional && it.ingredient.trackingMode == TrackingMode.EXACT }
        val protein = mainProtein(kitchen, recipe)
        val proteinIds = lines.filter { protein != null && it.ingredient.protein == protein }.map { it.ingredient.id }
        val grams = linkedMapOf<Long, Double>()
        for (line in lines) {
            val weight = grams(kitchen, line) ?: continue
            grams.merge(line.ingredient.id, weight, Double::plus)
        }
        // sortedByDescending is stable, so a tie keeps the earlier ingredient.
        val heaviest = grams.entries.sortedByDescending { it.value }.take(TOP_BY_WEIGHT).map { it.key }
        return (proteinIds + heaviest).toSet()
    }

    private fun repeats(
        kitchen: KitchenSnapshot,
        side: Recipe,
        mainIngredients: Set<Long>,
        mainProtein: Protein?,
    ): Boolean {
        if (mainProtein != null && mainProtein(kitchen, side) == mainProtein) return true
        return (mainIngredients(kitchen, side.id) intersect mainIngredients).isNotEmpty()
    }

    /** The recipe's main protein, set or suggested; null when it has none that counts. */
    private fun mainProtein(kitchen: KitchenSnapshot, recipe: Recipe): Protein? {
        val protein = recipe.mainProtein ?: kitchen.linesOf(recipe.id).let { lines ->
            MainProteinSuggestion.suggest(
                lines = lines.map { it.line },
                ingredients = lines.associate { it.ingredient.id to it.ingredient },
                units = lines.associate { it.ingredient.id to kitchen.unitsOf(it.ingredient.id) },
            )
        }
        return protein.takeIf { it !in NO_MAIN_PROTEIN }
    }

    private fun grams(kitchen: KitchenSnapshot, line: RecipeLine): Double? {
        val amount = line.amount as? LineAmount.Base ?: return null
        if (amount.baseUnit == BaseUnit.GRAM) return amount.amount
        val ingredient = line.ingredient
        // One g is perGram of the base unit.
        val perGram = UnitConverter.toBase(1.0, "g", ingredient, kitchen.unitsOf(ingredient.id))
        return when {
            perGram is ConversionResult.Converted && perGram.amount > 0 -> amount.amount / perGram.amount
            amount.baseUnit == BaseUnit.MILLILITRE -> amount.amount
            else -> null
        }
    }

    /**
     * The plan simulation with [main] holding its stock: as planned if it's
     * already in the slot, else as a hypothetical planned meal of [portions].
     */
    private fun simulationWithMain(
        kitchen: KitchenSnapshot,
        main: Recipe,
        date: LocalDate,
        mealType: MealType,
        portions: Int,
    ): PlanSimulation {
        val planned = kitchen.plannedCookMeals(from = date).any { planned ->
            planned.slot.date == date &&
                planned.slot.mealType == mealType &&
                planned.dishes.any { it.recipeId == main.id }
        }
        if (planned) return PlanSimulator.simulate(kitchen)
        val mealId = (kitchen.meals.maxOfOrNull { it.id } ?: 0) + 1
        val dishId = (kitchen.mealDishes.maxOfOrNull { it.id } ?: 0) + 1
        val withMain = kitchen.copy(
            meals = kitchen.meals +
                Meal(id = mealId, status = MealStatus.PLANNED, portions = portions, createdAt = kitchen.now),
            mealDishes = kitchen.mealDishes +
                MealDish(
                    id = dishId,
                    mealId = mealId,
                    recipeId = main.id,
                    recipeName = main.name,
                    role = DishRole.MAIN,
                ),
            planSlots = kitchen.planSlots +
                PlanSlot(date = date, mealType = mealType, kind = SlotKind.COOK, mealId = mealId, portions = portions),
        )
        return PlanSimulator.simulate(withMain)
    }
}
