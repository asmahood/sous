package com.asmahood.sous.engine.compose

import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.score.Scorer
import com.asmahood.sous.engine.score.ScoringWeights
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/**
 * Candidates for composing a meal (#34 AC1, AC2): the mains to start from.
 * Sides for the chosen main come from [SideSuggester.suggest], with the chosen
 * cuisine passed as its `cuisineIds`.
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
}
