package com.asmahood.sous.ui.today

import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.rating.UnratedMeal
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.ui.kitchen.AdjustDone
import com.asmahood.sous.ui.kitchen.UndoProblem
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.kitchen.useByDisplay
import java.time.LocalDate

/** Which suggestions "What can I make" shows (#29 AC4). */
enum class RecipeTypeFilter(val types: Set<RecipeType>) {
    MAINS(setOf(RecipeType.MAIN)),
    SIDES(setOf(RecipeType.SIDE)),
    ALL(setOf(RecipeType.MAIN, RecipeType.SIDE)),
}

/** The Today tab. */
sealed interface TodayUiState {

    /** The kitchen state hasn't been computed yet. */
    data object Loading : TodayUiState

    /** No mains or sides saved: nothing to suggest. */
    data object NoRecipes : TodayUiState

    /** "What can I make" for today's dinner. */
    data class Loaded(
        /** Portions every suggestion is matched at. */
        val portions: Int,
        val filter: RecipeTypeFilter,
        /** Ready, Almost and Needs shopping, always all three, in that order. */
        val sections: List<TodaySection>,
    ) : TodayUiState
}

/**
 * One bucket's suggestions, ranked. [cards] is the top [TOP_FEW] unless [expanded]; [total] is how
 * many there are in all.
 */
data class TodaySection(
    val bucket: Bucket,
    val cards: List<RecipeCard>,
    val total: Int,
    val expanded: Boolean,
) {
    /** True when there are more than the top few, so the section offers Show all / Show fewer. */
    val canExpand: Boolean get() = total > TOP_FEW

    companion object {
        /** How many suggestions a collapsed section shows. */
        const val TOP_FEW = 3
    }
}

/** A suggestion card. */
data class RecipeCard(
    val recipeId: Long,
    val name: String,
    val photoPath: String?,
    /** Prep plus cook; null when neither is set. */
    val totalMinutes: Int?,
    val bucket: Bucket,
    /** The missing ingredients' names, in recipe order. */
    val missing: List<String>,
    val caveats: List<CardCaveat>,
)

/** Something that stands in the way of cooking a recipe tonight (#29 AC5). */
sealed interface CardCaveat {
    /** [ingredients] have to come out of the freezer first. */
    data class Thaw(val ingredients: List<String>) : CardCaveat

    /** The marinade needs [needHours]; only [leftHours] are left until dinner. */
    data class Marinade(val needHours: Double, val leftHours: Double) : CardCaveat
}

/** Today's screen for [state], filtered to [filter], with the [expanded] buckets showing everything. */
internal fun KitchenState?.toTodayUiState(filter: RecipeTypeFilter, expanded: Set<Bucket>): TodayUiState {
    if (this == null) return TodayUiState.Loading
    if (snapshot.recipes.none { it.type in RecipeTypeFilter.ALL.types }) return TodayUiState.NoRecipes
    val shown = suggestions.filter { it.match.recipe.recipe.type in filter.types }
    val byBucket = shown.groupBy { it.match.bucket }
    return TodayUiState.Loaded(
        portions = portions,
        filter = filter,
        sections = Bucket.entries.map { bucket ->
            val all = byBucket[bucket].orEmpty()
            val isExpanded = bucket in expanded
            TodaySection(
                bucket = bucket,
                cards = (if (isExpanded) all else all.take(TodaySection.TOP_FEW)).map { it.toCard() },
                total = all.size,
                expanded = isExpanded,
            )
        },
    )
}

private fun ScoredRecipe.toCard(): RecipeCard {
    val recipe = match.recipe.recipe
    val total = if (recipe.prepMinutes == null && recipe.cookMinutes == null) {
        null
    } else {
        (recipe.prepMinutes ?: 0) + (recipe.cookMinutes ?: 0)
    }
    return RecipeCard(
        recipeId = recipe.id,
        name = recipe.name,
        photoPath = recipe.photoPath,
        totalMinutes = total,
        bucket = match.bucket,
        missing = match.missing.map { it.name },
        caveats = match.caveats.map { caveat ->
            when (caveat) {
                is TonightCaveat.Thaw -> CardCaveat.Thaw(caveat.ingredients.map { it.name })
                is TonightCaveat.MarinadeWontFit -> CardCaveat.Marinade(caveat.marinateMinHours, caveat.hoursUntilDinner)
            }
        },
    )
}

/** One-off messages for the Today tab's snackbar. */
sealed interface TodayMessage {
    /** A portion was eaten from the Leftovers card: the screen words [done] and offers its undo. */
    data class Ate(val done: AdjustDone) : TodayMessage

    /** The leftover was deleted before it could be eaten. */
    data object ItemGone : TodayMessage

    /** The change couldn't be saved. */
    data object SaveFailed : TodayMessage

    /** Undo didn't change anything, for [problem]. */
    data class UndoFailed(val problem: UndoProblem) : TodayMessage

    /** The rating card was dismissed; the meal can still be rated from History. */
    data object RatingDismissed : TodayMessage
}

/** A dish on the rating card. */
data class RatingDish(val dishId: Long, val name: String)

/**
 * The rating card (#44 AC1, AC3): "How was [subject]?" for the newest cooked meal not yet rated
 * or dismissed. [main] is rated with one tap; [sides] only when the card is expanded.
 */
data class RatingCard(
    val mealId: Long,
    /** The main (or, without one, the first side) with any rub or marinade: "Roast chicken + Cajun rub". */
    val subject: String,
    /** The dish rated with one tap: the main, or the first side of a meal of sides only. */
    val main: RatingDish,
    /** The other sides, rated only when the card is expanded. */
    val sides: List<RatingDish>,
)

/** The rating card for this meal; null when it has nothing to rate. */
internal fun UnratedMeal.toRatingCard(): RatingCard? {
    val sideDishes = sides.map { RatingDish(it.dishId, it.recipeName) }
    val first = main?.let { RatingDish(it.dishId, it.recipeName) } ?: sideDishes.firstOrNull() ?: return null
    val seasonings = dishes.filter { it.role == DishRole.SEASONING }.map { it.recipeName }
    return RatingCard(
        mealId = mealId,
        subject = (listOf(first.name) + seasonings).joinToString(" + "),
        main = first,
        sides = sideDishes - first,
    )
}

/** A row of the Leftovers card (#29 AC3): "Chili · 3 portions · Use by tomorrow". */
data class LeftoverLine(
    val itemId: Long,
    val name: String,
    /** Formatted like a count: "2", "1½". */
    val portions: String,
    /** Null when it doesn't expire. */
    val useBy: UseByDisplay?,
    /** The portions left, for Eat 1. */
    val portionsLeft: Double = 1.0,
) {
    /** Whether [portions] reads as one portion, for the singular wording. */
    val singlePortion: Boolean get() = portions == "1"
}

/**
 * The leftovers among these entries as the Leftovers card lists them on [today]: earliest use-by
 * first, then those that don't expire, then by name. Empty when there are none.
 */
internal fun List<InventoryEntry>.toLeftoverLines(today: LocalDate, useSoonWindowDays: Int): List<LeftoverLine> =
    filterIsInstance<InventoryEntry.Leftover>()
        .sortedWith(compareBy<InventoryEntry.Leftover, LocalDate?>(nullsLast()) { it.useBy }.thenBy { it.name.lowercase() })
        .map { leftover ->
            LeftoverLine(
                itemId = leftover.itemId,
                name = leftover.name,
                portions = UnitFormatter.format(leftover.portions, null),
                useBy = useByDisplay(leftover.useBy, today, useSoonWindowDays),
                portionsLeft = leftover.portions,
            )
        }
