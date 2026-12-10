package com.asmahood.sous.data.kitchen

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/**
 * The engine's view of the kitchen right now (#29, #8 AC5): the snapshot it
 * read, what the plan reserves, every recipe matched, and the ranked
 * suggestions for today's dinner.
 */
data class KitchenState(
    /** Inventory (leftovers, use-by status), recipes, history and plan, as read. */
    val snapshot: KitchenSnapshot,
    /** Reservations, shortfalls and unreserved stock now. */
    val simulation: PlanSimulation,
    /** Portions every recipe is matched at: today's dinner slot override, else the household default. */
    val portions: Int,
    /** Mains and sides scored for today's dinner, ranked: bucket, then score, then name. */
    val suggestions: List<ScoredRecipe>,
    /**
     * Every recipe by id, all types (spice rubs and marinades too, for their
     * badges), matched at [portions]. A rubbed or marinated main or side is matched with the
     * rub or marinade pre-selected for it ([RecipeMatch.seasoning]), or alone when none is offered.
     */
    val matches: Map<Long, RecipeMatch>,
) {
    val today: LocalDate get() = snapshot.today

    /** The slot [suggestions] are scored for. */
    val mealType: MealType get() = SUGGESTION_MEAL_TYPE

    private val suggestionsById: Map<Long, ScoredRecipe> by lazy {
        suggestions.associateBy { it.match.recipe.recipe.id }
    }

    /** The suggestion for [recipeId]; null for a rub, a marinade or an unknown id. */
    fun suggestion(recipeId: Long): ScoredRecipe? = suggestionsById[recipeId]

    /** The suggestions in [bucket], in ranked order. */
    fun inBucket(bucket: Bucket): List<ScoredRecipe> = suggestions.filter { it.match.bucket == bucket }

    companion object {
        val SUGGESTION_MEAL_TYPE = MealType.DINNER
    }
}
