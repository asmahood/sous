package com.asmahood.sous.data.rating

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Rating
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** A dish of a cooked meal, as the rating prompt shows it. */
data class RateableDish(
    val dishId: Long,
    /** Null once the recipe is deleted; [recipeName] is the name it was cooked under. */
    val recipeId: Long?,
    val recipeName: String,
    val role: DishRole,
)

/**
 * A cooked meal waiting for a rating, with every dish in id order. A SEASONING dish (a rub or
 * marinade) names the prompt ("Roast chicken + Cajun rub") and its rating is the pairing rating:
 * how the rub went with this base (#242).
 */
data class UnratedMeal(val mealId: Long, val cookedAt: Instant?, val dishes: List<RateableDish>) {
    /** The main, rated by default. */
    val main: RateableDish? get() = dishes.firstOrNull { it.role == DishRole.MAIN }

    /** The sides, each rated only if the user expands the prompt. */
    val sides: List<RateableDish> get() = dishes.filter { it.role == DishRole.SIDE }

    /** The rub or marinade whose rating is the pairing's: the first SEASONING dish, as the engine reads it. */
    val seasoning: RateableDish? get() = dishes.firstOrNull { it.role == DishRole.SEASONING }
}

sealed interface RateResult {
    /** Saved (or nothing needed saving). */
    data object Saved : RateResult

    /** The meal no longer exists. Nothing was saved. */
    data object MealNotFound : RateResult

    /** The meal is only planned. Nothing was saved. */
    data object NotCooked : RateResult
}

/**
 * Ratings of cooked meals (#44): rating a meal's dishes, dismissing its rating prompt and the
 * meals still waiting for one.
 *
 * Every rating stays on its own cook's dish; the engine uses each recipe's most recent cooked
 * rating for scoring and display. Ratings aren't inventory actions: they write no events and
 * have no undo. A mistaken rating is corrected by rating the dish again, or clearing it.
 */
interface RatingRepository {

    /**
     * Cooked meals whose prompt is still open (not rated, not dismissed, with a main or side to
     * rate), newest cooked first. Emits again whenever meals or dishes change.
     */
    val unratedMeals: Flow<List<UnratedMeal>>

    /**
     * Sets the ratings of [mealId]'s dishes, in one transaction: dish id to its rating, null to
     * clear it. Dishes not in [ratings] keep theirs. A changed rating gets rated-at now; the same
     * rating again changes nothing; a cleared one loses its rated-at too. Rating also closes the
     * meal's prompt (rating dismissed), so clearing every rating later doesn't reopen it.
     * Passing just the main is the default; sides are optional. A SEASONING dish's rating is the
     * pairing rating, of the rub or marinade with this meal's base.
     *
     * @throws IllegalArgumentException if a dish id isn't one of the meal's dishes
     */
    suspend fun rate(mealId: Long, ratings: Map<Long, Rating?>): RateResult

    /** Closes [mealId]'s prompt without rating; its dishes can still be rated from history. */
    suspend fun dismiss(mealId: Long): RateResult
}
