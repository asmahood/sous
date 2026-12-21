package com.asmahood.sous.engine.compose

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.score.Scorer
import com.asmahood.sous.engine.score.ScoringWeights
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/**
 * A meal being composed and not saved yet (#34): main [mainId], its sides
 * [sideIds] in order, the main's rub or marinade [seasoningId] if any, and each
 * side's seasoning, glaze or dressing in [sideSeasoningIds] (side recipe id to
 * seasoning recipe id, #364), all at [portions].
 */
data class ComposedMeal(
    val mainId: Long,
    val sideIds: List<Long> = emptyList(),
    val seasoningId: Long? = null,
    val portions: Int,
    val sideSeasoningIds: Map<Long, Long> = emptyMap(),
) {
    init {
        require(portions > 0) { "portions must be positive, was $portions" }
    }
}

/** A [ComposedMeal] matched as a whole against shared stock (#34 AC5). */
data class ComposedMealMatch(
    /**
     * The main's match, with its rub or marinade, then each side's, in the
     * meal's order; every dish at the meal's portions. Each is matched as if
     * made on its own: the stock the whole meal takes counts as available.
     */
    val dishes: List<RecipeMatch>,
    /** The distinct ingredients the meal as a whole is missing, by id. */
    val missingIngredientIds: Set<Long>,
    /** The meal's bucket: [Matcher.bucketOf] the missing ingredients' count. */
    val bucket: Bucket,
)

/**
 * Composing a meal (#34): the mains to start from (AC1, AC2), and the composed
 * meal's match and bucket (AC5). Sides for the chosen main come from
 * [SideSuggester.suggest], with the chosen cuisine passed as its `cuisineIds`.
 *
 * Nothing is random and nothing reads the clock.
 */
object MealComposer {

    /**
     * The mains for the [mealType] slot on [date] at [portions], best first.
     *
     * Which mains: recipes of type [RecipeType.MAIN]; when [cuisineId] is set,
     * only those tagged with it. A main with no cuisine isn't part of a
     * cuisine night ("goes with anything" is for sides). Null offers every
     * main. An unknown cuisine gives an empty list.
     *
     * How they rank: each main is matched against [simulation] at [portions]
     * and ranked by [Scorer.scoreAll] for the slot (bucket, then score, then
     * name and id).
     */
    fun mains(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        cuisineId: Long?,
        date: LocalDate,
        mealType: MealType,
        portions: Int,
        weights: ScoringWeights = ScoringWeights.DEFAULT,
    ): List<ScoredRecipe> {
        require(portions > 0) { "portions must be positive, was $portions" }
        val matches = kitchen.recipes
            .filter { it.type == RecipeType.MAIN }
            .filter { cuisineId == null || cuisineId in kitchen.cuisinesOf(it.id) }
            .map { Matcher.match(kitchen, simulation, it.id, portions)!! }
        return Scorer.scoreAll(matches, kitchen, simulation, date, mealType, weights)
    }

    /**
     * [composed] matched for the [mealType] slot on [date]: each dish's match
     * and the meal's combined missing ingredients and bucket. Null if the main
     * or a side isn't a recipe in the snapshot; an unknown rub or marinade is
     * left out, as in [Matcher.match]. [date] must be today or later, since the
     * plan simulation skips earlier slots.
     *
     * Stock: the meal is added to the plan as one hypothetical PLANNED meal of
     * all its dishes (main, sides, then the rub or marinade) at the meal's
     * portions, and the plan is simulated with it, so meals cooked before it
     * keep their stock and it takes its own before later ones.
     *
     * Combined: every dish's lines are matched together by [Matcher]'s rules,
     * against what's left plus what the meal took: the main's, the sides' in
     * order, then the rub's or marinade's, sharing one pool per ingredient. So
     * an ingredient two dishes share can be short only together, and counts
     * once. As for a single recipe, a slightly short line isn't missing; a
     * required "to taste" line with nothing in stock and a required staple
     * that's OUT are; a line an in-stock substitute covers isn't; and a
     * seasoning with a made-ahead batch adds no lines. Each side is matched with
     * its own seasoning, glaze or dressing ([ComposedMeal.sideSeasoningIds]).
     */
    fun match(
        kitchen: KitchenSnapshot,
        composed: ComposedMeal,
        date: LocalDate,
        mealType: MealType,
    ): ComposedMealMatch? {
        require(!date.isBefore(kitchen.today)) { "date must not be before today (${kitchen.today}), was $date" }
        val main = kitchen.recipe(composed.mainId) ?: return null
        val sides = composed.sideIds.map { kitchen.recipe(it) ?: return null }
        val seasoning = composed.seasoningId?.let { kitchen.recipe(it) }
        val sideSeasonings = sides.mapNotNull { side ->
            composed.sideSeasoningIds[side.id]?.let { kitchen.recipe(it) }?.let { side.id to it }
        }.toMap()
        val dishes = listOf(main to DishRole.MAIN) +
            sides.map { it to DishRole.SIDE } +
            listOfNotNull(seasoning?.let { it to DishRole.SEASONING }) +
            sideSeasonings.values.map { it to DishRole.SEASONING }
        val meal = kitchen.withHypotheticalMeal(dishes, date, mealType, composed.portions)
        val withMeal = meal.kitchen
        val simulation = PlanSimulator.simulate(withMeal)
        val portions = composed.portions
        val mainMatch = Matcher.match(withMeal, simulation, main.id, portions, forMealId = meal.mealId, seasoningId = seasoning?.id)!!
        val sideMatches = sides.map {
            Matcher.match(withMeal, simulation, it.id, portions, forMealId = meal.mealId, seasoningId = sideSeasonings[it.id]?.id)!!
        }
        val combined = matchDishes(
            withMeal, simulation, main.id, sides.map { it.id }, seasoning?.id, portions, forMealId = meal.mealId,
            sideSeasoningIds = sideSeasonings.mapValues { it.value.id },
        )!!
        return ComposedMealMatch(
            dishes = listOf(mainMatch) + sideMatches,
            missingIngredientIds = combined.missing.mapTo(LinkedHashSet()) { it.id },
            bucket = combined.bucket,
        )
    }

    /**
     * A meal's dishes matched together as one recipe by [Matcher]'s rules: main [mainId] with its
     * rub or marinade [seasoningId], then sides [sideIds] in order, each with its seasoning, glaze
     * or dressing in [sideSeasoningIds] (side recipe id to seasoning recipe id), every dish at [portions],
     * sharing one pool per ingredient, for planned meal [forMealId] if set (its own reservations
     * count as available) with the substitutes [chosen] per recipe line id, as in [Matcher.match].
     * The combined match's [RecipeMatch.missing] and [RecipeMatch.bucket] are the meal's; its
     * lines are the main's, the sides', then the main's seasoning's and the sides' seasonings' in
     * side order.
     *
     * A main or side that isn't a recipe in the snapshot is left out (the rub or marinade goes with
     * a missing main), as is an unknown rub or marinade. Null when no dish is left.
     */
    fun matchDishes(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        mainId: Long?,
        sideIds: List<Long>,
        seasoningId: Long?,
        portions: Int,
        forMealId: Long? = null,
        chosen: Map<Long, Long?> = emptyMap(),
        sideSeasoningIds: Map<Long, Long> = emptyMap(),
    ): RecipeMatch? {
        require(portions > 0) { "portions must be positive, was $portions" }
        val main = mainId?.let { RecipeScaler.scale(kitchen, it, portions) }
        val seasoning = main?.let { base -> seasoningId?.let { RecipeScaler.scaleSeasoning(kitchen, it, base) } }
        val sides = sideIds.mapNotNull { RecipeScaler.scale(kitchen, it, portions) }
        val sideSeasonings = sides.mapNotNull { side ->
            sideSeasoningIds[side.recipe.id]?.let { RecipeScaler.scaleSeasoning(kitchen, it, side) }
        }
        val dishes = listOfNotNull(main) + sides
        val first = dishes.firstOrNull() ?: return null
        // One recipe of every dish's lines, so they share stock as one meal.
        val allLines = first.copy(lines = dishes.flatMap { it.lines })
        return Matcher.match(
            kitchen, simulation, allLines, forMealId = forMealId, chosen = chosen,
            seasoning = seasoning, sideSeasonings = sideSeasonings,
        )
    }
}
