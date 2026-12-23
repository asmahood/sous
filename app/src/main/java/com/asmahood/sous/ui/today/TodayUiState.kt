package com.asmahood.sous.ui.today

import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.rating.UnratedMeal
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.MatchedDish
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.score.Reason
import com.asmahood.sous.engine.score.Reasons
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.ui.kitchen.AdjustDone
import com.asmahood.sous.ui.kitchen.UndoProblem
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.kitchen.useByDisplay
import com.asmahood.sous.ui.plan.PlanMessage
import com.asmahood.sous.ui.plan.mealName
import com.asmahood.sous.ui.recipes.NutritionFilter
import com.asmahood.sous.ui.recipes.inSentence
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.suggest.cardBadges
import com.asmahood.sous.ui.suggest.toReasonUi
import java.time.LocalDate

/**
 * Which suggestions "What can I make" shows (#29 AC4): mains and sides for today's dinner, or
 * snacks or desserts (#368 AC2), each matched for one batch at its own servings.
 */
enum class RecipeTypeFilter(val types: Set<RecipeType>) {
    MAINS(setOf(RecipeType.MAIN)),
    SIDES(setOf(RecipeType.SIDE)),

    /** Mains and sides: everything for dinner. */
    ALL(setOf(RecipeType.MAIN, RecipeType.SIDE)),
    SNACKS(setOf(RecipeType.SNACK)),
    DESSERTS(setOf(RecipeType.DESSERT)),
    ;

    /** Snacks or desserts: made on their own, not for dinner, so not scored for it. */
    val offPlan: Boolean get() = types.all(RecipeTypes::isOffPlan)
}

/** The Today tab. */
sealed interface TodayUiState {

    /** The kitchen state hasn't been computed yet. */
    data object Loading : TodayUiState

    /** No mains, sides, snacks or desserts saved: nothing to suggest. */
    data object NoRecipes : TodayUiState

    /** "What can I make" for today's dinner, or snacks or desserts for one batch each. */
    data class Loaded(
        /** Portions every dinner suggestion is matched at; a snack or dessert is matched at its own servings. */
        val portions: Int,
        val filter: RecipeTypeFilter,
        /** Ready, Almost and Needs shopping, always all three, in that order. */
        val sections: List<TodaySection>,
        /**
         * The slot every suggestion is scored for (today's dinner); a card opens its recipe with it
         * (#32 AC3). Null for snacks and desserts, which take no slot.
         */
        val slot: SlotRef? = null,
        /** The Nutrition filter (#68 AC3), applied before bucketing and ANDed with [filter]. */
        val nutrition: NutritionFilter = NutritionFilter(),
        /**
         * True when [filter] leaves some suggestions but [nutrition] hides every one of them, so the
         * screen says so instead of showing three empty sections.
         */
        val hiddenByNutrition: Boolean = false,
    ) : TodayUiState {
        /** How many suggestions are shown in all, for the Nutrition sheet's count. */
        val shownCount: Int get() = sections.sumOf { it.total }
    }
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
    /** The substitutes it uses, in recipe order (#30 AC2). */
    val substitutes: List<CardSubstitute> = emptyList(),
    /** The rub or marinade it was matched with (#29 AC6): "with Cajun rub"; null for none. */
    val seasoning: String? = null,
    /** That rub or marinade's id, cooked with it from Cooked it (#389); null for none. */
    val seasoningId: Long? = null,
    /**
     * Its top reasons as chips (#32 AC1-AC2, #29 AC2). Thaw and marinade drawbacks are left out:
     * the card's [caveats] already say them, with what to thaw and the hours.
     */
    val reasons: List<ReasonUi> = emptyList(),
    /**
     * Up to two of the recipe's own nutrition badges (no rub or marinade), High in first (#66 AC6),
     * leaving out any [reasons] already show.
     */
    val badges: List<NutritionBadge> = emptyList(),
    /**
     * An Almost recipe's first missing line (no substitute in stock covers it), whose Ask for a
     * substitute opens the recipe with that line's sheet (#50 AC1); null otherwise.
     */
    val askLineId: Long? = null,
    /**
     * A snack or dessert (#368): the servings of one batch, which its Made it button marks made;
     * null for a main or side, cooked at today's dinner portions.
     */
    val batchServings: Int? = null,
) {
    /** A snack or dessert: made on its own, never planned. */
    val offPlan: Boolean get() = batchServings != null

    /**
     * Whether a chip already shows the total time ("30 min", "1 h 15 min on a weeknight"), so the
     * details line leaves it out.
     */
    val timeInReasons: Boolean get() = reasons.any { it is ReasonUi.Quick || it is ReasonUi.OverTime }
}

/** "Use [use] instead of [insteadOf]": a substitute a card's recipe uses (#30 AC2). */
data class CardSubstitute(val use: String, val insteadOf: String)

/** Something that stands in the way of cooking a recipe tonight (#29 AC5). */
sealed interface CardCaveat {
    /** [ingredients] have to come out of the freezer first. */
    data class Thaw(val ingredients: List<String>) : CardCaveat

    /** The marinade needs [needHours]; only [leftHours] are left until dinner. */
    data class Marinade(val needHours: Double, val leftHours: Double) : CardCaveat
}

/**
 * Today's screen for [state], filtered to [filter] and [nutrition], with the [expanded] buckets
 * showing everything. [nutrition] goes by each recipe's own badges (no rub or marinade), as its
 * card shows them, so a recipe without nutrition data never matches a High in pick and is never
 * left out by an exclude.
 */
internal fun KitchenState?.toTodayUiState(
    filter: RecipeTypeFilter,
    expanded: Set<Bucket>,
    nutrition: NutritionFilter = NutritionFilter(),
): TodayUiState {
    if (this == null) return TodayUiState.Loading
    if (snapshot.recipes.none { it.type in SUGGESTED_TYPES }) return TodayUiState.NoRecipes
    // Dinner suggestions come scored and ranked; snacks and desserts aren't scored for dinner, so
    // they come straight from their matches (at their own servings), fewest missing first.
    val ofType: List<Pair<RecipeMatch, ScoredRecipe?>> = if (filter.offPlan) {
        snapshot.recipes.filter { it.type in filter.types }
            .mapNotNull { matches[it.id] }
            .sortedWith(compareBy<RecipeMatch>({ it.bucket.ordinal }, { it.missingCount }, { it.recipe.recipe.name.lowercase() }))
            .map { it to null }
    } else {
        suggestions.filter { it.match.recipe.recipe.type in filter.types }.map { it.match to it }
    }
    val shown = if (nutrition.isSet) {
        ofType.filter { (match, _) -> nutrition.matches(snapshot.nutritionOf(match.recipe.recipe.id)?.badges.orEmpty()) }
    } else {
        ofType
    }
    val byBucket = shown.groupBy { (match, _) -> match.bucket }
    return TodayUiState.Loaded(
        portions = portions,
        filter = filter,
        slot = SlotRef(snapshot.today, mealType).takeUnless { filter.offPlan },
        nutrition = nutrition,
        hiddenByNutrition = shown.isEmpty() && ofType.isNotEmpty(),
        sections = Bucket.entries.map { bucket ->
            val all = byBucket[bucket].orEmpty()
            val isExpanded = bucket in expanded
            TodaySection(
                bucket = bucket,
                cards = (if (isExpanded) all else all.take(TodaySection.TOP_FEW)).map { (match, scored) ->
                    match.toCard(scored, this, prefer = nutrition.highIn)
                },
                total = all.size,
                expanded = isExpanded,
            )
        },
    )
}

/** The types What can I make offers: mains and sides for dinner, snacks and desserts on their own. */
private val SUGGESTED_TYPES = RecipeTypeFilter.entries.flatMapTo(HashSet()) { it.types }

/** The card for [this] match; [scored] is its dinner suggestion, null for a snack or dessert. */
private fun RecipeMatch.toCard(scored: ScoredRecipe?, kitchen: KitchenState, prefer: Set<NutritionBadge>): RecipeCard {
    val match = this
    val recipe = match.recipe.recipe
    val total = if (recipe.prepMinutes == null && recipe.cookMinutes == null) {
        null
    } else {
        (recipe.prepMinutes ?: 0) + (recipe.cookMinutes ?: 0)
    }
    val reasons = scored?.let {
        Reasons.of(it, kitchen.snapshot, kitchen.snapshot.today).top()
            .filterNot { reason -> reason is Reason.Drawback.ThawNeeded || reason is Reason.Drawback.MarinadeWontFit }
            .toReasonUi(kitchen, kitchen.snapshot.today)
    }.orEmpty()
    return RecipeCard(
        recipeId = recipe.id,
        name = recipe.name,
        photoPath = recipe.photoPath,
        totalMinutes = total,
        bucket = match.bucket,
        missing = match.missing.map { it.name },
        askLineId = match.lines
            .firstOrNull { it.countsAsMissing && it.dish == MatchedDish.BASE }
            ?.line?.source?.line?.id
            ?.takeIf { match.bucket == Bucket.ALMOST },
        caveats = match.caveats.map { caveat ->
            when (caveat) {
                is TonightCaveat.Thaw -> CardCaveat.Thaw(caveat.ingredients.map { it.name } + listOfNotNull(caveat.madeAhead?.name))
                is TonightCaveat.MarinadeWontFit -> CardCaveat.Marinade(caveat.marinateMinHours, caveat.hoursUntilDinner)
            }
        },
        substitutes = match.lines
            .mapNotNull { line ->
                (line.status as? LineStatus.Substitute)?.let { substitute ->
                    CardSubstitute(
                        use = substitute.parts.joinToString(" + ") { it.ingredient.name.inSentence() },
                        insteadOf = line.ingredient.name.inSentence(),
                    )
                }
            }
            .distinct(),
        seasoning = match.seasoning?.recipe?.name,
        seasoningId = match.seasoning?.recipe?.id,
        reasons = reasons,
        // The Nutrition filter's High in picks show first (#368).
        badges = cardBadges(kitchen.snapshot.nutritionOf(recipe.id)?.badges.orEmpty(), reasons, prefer),
        batchServings = recipe.servings.takeIf { RecipeTypes.isOffPlan(recipe.type) },
    )
}

/** One-off messages for the Today tab's snackbar. */
sealed interface TodayMessage {
    /**
     * A portion was eaten from the Leftovers card: the screen words [done] and offers its undo.
     * [short] are planned leftovers slots the eat left uncovered (#43 AC3), in slot order.
     */
    data class Ate(val done: AdjustDone, val short: List<SlotRef> = emptyList()) : TodayMessage

    /** A missed meal was moved or removed, or couldn't be: worded as on the Plan tab. */
    data class Plan(val message: PlanMessage) : TodayMessage

    /** A rolled-over leftovers slot of [dishes] was corrected to "didn't eat": its portions are back. */
    data class NotEaten(val dishes: List<String>) : TodayMessage

    /** "Didn't eat" changed nothing: a later change ate from the same leftovers. */
    data object NotEatenSuperseded : TodayMessage

    /** The leftover was deleted before it could be eaten. */
    data object ItemGone : TodayMessage

    /** The change couldn't be saved. */
    data object SaveFailed : TodayMessage

    /** Undo didn't change anything, for [problem]. */
    data class UndoFailed(val problem: UndoProblem) : TodayMessage

    /** The rating card was dismissed; the meal can still be rated from History. */
    data object RatingDismissed : TodayMessage

    /** The rating card's note was added to recipe [name]'s cook notes. */
    data class NoteAdded(val name: String) : TodayMessage

    /** The rating card's note couldn't be saved. */
    data object NoteFailed : TodayMessage

    /** Adding to the grocery list, or undoing it, couldn't be saved. */
    data object GroceryFailed : TodayMessage
}

/** A dish on the rating card. */
data class RatingDish(val dishId: Long, val name: String)

/**
 * The rating card (#44 AC1, AC3): "How was [subject]?" for the newest cooked meal not yet rated
 * or dismissed. [main] is rated with one tap, and with it the [pairing] if there is one; [sides]
 * only when the card is expanded.
 */
data class RatingCard(
    val mealId: Long,
    /** The main (or, without one, the first side) with any rub or marinade: "Roast chicken + Cajun rub". */
    val subject: String,
    /** The dish rated with one tap: the main, or the first side of a meal of sides only. */
    val main: RatingDish,
    /** The other sides, rated only when the card is expanded. */
    val sides: List<RatingDish>,
    /**
     * The pairing rating (#242): the rub or marinade's dish, named for the pair ("Roast chicken +
     * Cajun rub"). Null when the meal has no seasoning.
     */
    val pairing: RatingDish? = null,
    /**
     * The recipe of [main], which the card's Add a note adds to (#45 AC1), linked to the meal; null
     * once that recipe is deleted.
     */
    val noteRecipeId: Long? = null,
) {
    /** The ratings one tap saves: the main's, and the pairing's alike since the question names the pair. */
    fun oneTap(rating: Rating): Map<Long, Rating> =
        listOfNotNull(main, pairing).associate { it.dishId to rating }
}

/** The rating card for this meal; null when it has nothing to rate. */
internal fun UnratedMeal.toRatingCard(): RatingCard? {
    val sideDishes = sides.map { RatingDish(it.dishId, it.recipeName) }
    val firstDish = main ?: sides.firstOrNull() ?: return null
    val first = RatingDish(firstDish.dishId, firstDish.recipeName)
    val seasonings = dishes.filter { it.role == DishRole.SEASONING }.map { it.recipeName }
    return RatingCard(
        mealId = mealId,
        subject = (listOf(first.name) + seasonings).joinToString(" + "),
        main = first,
        sides = sideDishes - first,
        pairing = seasoning?.let { RatingDish(it.dishId, "${first.name} + ${it.recipeName}") },
        noteRecipeId = firstDish.recipeId,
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
 * The leftovers among these entries, and snack and dessert servings (#368), as the Leftovers card
 * lists them on [today]: earliest use-by first, then those that don't expire, then by name. Empty
 * when there are none.
 */
internal fun List<InventoryEntry>.toLeftoverLines(today: LocalDate, useSoonWindowDays: Int): List<LeftoverLine> =
    mapNotNull { entry ->
        when (entry) {
            is InventoryEntry.Leftover -> LeftoverLine(
                itemId = entry.itemId,
                name = entry.name,
                portions = UnitFormatter.format(entry.portions, null),
                useBy = useByDisplay(entry.useBy, today, useSoonWindowDays),
                portionsLeft = entry.portions,
            ) to entry.useBy
            // A batch of a snack or dessert, counted in servings and eaten one at a time (#368 AC4).
            is InventoryEntry.Prepared -> entry.servings?.let { servings ->
                LeftoverLine(
                    itemId = entry.itemId,
                    name = entry.name,
                    portions = UnitFormatter.format(servings, null),
                    useBy = useByDisplay(entry.useBy, today, useSoonWindowDays),
                    portionsLeft = servings,
                ) to entry.useBy
            }
            else -> null
        }
    }
        .sortedWith(compareBy<Pair<LeftoverLine, LocalDate?>, LocalDate?>(nullsLast()) { it.second }.thenBy { it.first.name.lowercase() })
        .map { it.first }

/**
 * A planned meal whose cook slot passed without it being marked cooked (#40 AC4): cooked at [slot]
 * (a day that has ended), [dishes] its main and sides, main first.
 */
data class MissedMeal(val mealId: Long, val slot: SlotRef, val dishes: List<String>)

/** The missed meals among [entries] (the rollover's, oldest first), in their order. */
internal fun List<PlanEntry>.toMissedMeals(): List<MissedMeal> = mapNotNull { entry ->
    val mealId = entry.slot.mealId ?: return@mapNotNull null
    MissedMeal(mealId, SlotRef(entry.slot.date, entry.slot.mealType), mealName(entry.dishes))
}

/**
 * A LEFTOVERS slot the day rollover marked eaten (#43 AC1), which can be corrected to "didn't eat"
 * (#43 AC4): [dishes] of meal [mealId] at [slot].
 */
data class RolledLeftovers(val slot: SlotRef, val mealId: Long, val dishes: List<String>)

/** The eaten LEFTOVERS slots among [entries], in slot order. */
internal fun List<PlanEntry>.toRolledLeftovers(): List<RolledLeftovers> =
    filter { it.slot.kind == SlotKind.LEFTOVERS && it.slot.consumedAt != null && it.slot.mealId != null }
        .sortedWith(compareBy({ it.slot.date }, { it.slot.mealType.ordinal }))
        .map { RolledLeftovers(SlotRef(it.slot.date, it.slot.mealType), it.slot.mealId!!, mealName(it.dishes)) }

/** The Move dialog for missed meal [mealId]: [targets] are the empty slots it can move to, in slot order. */
data class MoveRequest(val mealId: Long, val targets: List<SlotRef>)
