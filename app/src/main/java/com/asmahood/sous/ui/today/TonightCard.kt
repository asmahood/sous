package com.asmahood.sous.ui.today

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.MadeAhead
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.ui.plan.SessionRef
import com.asmahood.sous.ui.plan.mealName
import com.asmahood.sous.ui.plan.thawNamesOf
import com.asmahood.sous.ui.recipes.inSentence
import java.time.LocalDate

/**
 * The Tonight card (#189): the meal planned for today's next slot, at the top of Today. [slot] is
 * today's lunch or dinner; [dishes] are the meal's main and sides, main first; [recipeId] is the
 * recipe Open recipe shows (the main, else the first side), null when none is left.
 */
sealed interface TonightCard {
    val slot: SlotRef
    val mealId: Long
    val dishes: List<String>
    val recipeId: Long?

    /**
     * Meal [mealId] is cooked here: [portions] in all, [eatsHere] when the slot overrides how many
     * are eaten here. [bucket] and [missing] (ingredient names, recipe order) are what stands
     * between the kitchen and cooking it; [thaw] are what the plan draws from the freezer:
     * ingredients and made-ahead rubs or marinades.
     */
    data class Cook(
        override val slot: SlotRef,
        override val mealId: Long,
        override val dishes: List<String>,
        override val recipeId: Long?,
        val portions: Int,
        val eatsHere: Int?,
        val bucket: Bucket,
        val missing: List<String>,
        val thaw: List<String>,
        /** The substitutes the plan uses for it (#30 AC2), in line order. */
        val substitutes: List<CardSubstitute> = emptyList(),
        /** Its rub or marinade (#38): "with Cajun rub"; null for none. */
        val seasoning: String? = null,
    ) : TonightCard

    /** [portions] of meal [mealId]'s leftovers are eaten here; it was cooked at [from]. */
    data class Leftovers(
        override val slot: SlotRef,
        override val mealId: Long,
        override val dishes: List<String>,
        override val recipeId: Long?,
        val from: SessionRef,
        val portions: Int,
    ) : TonightCard
}

/**
 * The Tonight card for [today] from the plan's [entries]: lunch while [beforeDinner] if lunch still
 * has something to eat, else dinner if it does; null when neither does. A slot has something to
 * eat when it cooks a meal not yet cooked, or eats leftovers not yet eaten. Skips and empty slots
 * have nothing.
 */
internal fun tonightCard(today: LocalDate, beforeDinner: Boolean, entries: List<PlanEntry>, kitchen: KitchenState): TonightCard? {
    fun card(mealType: MealType): TonightCard? =
        entries.firstOrNull { it.slot.date == today && it.slot.mealType == mealType }?.toTonightCard(kitchen)
    return (if (beforeDinner) card(MealType.LUNCH) else null) ?: card(MealType.DINNER)
}

private fun PlanEntry.toTonightCard(kitchen: KitchenState): TonightCard? {
    val mealId = slot.mealId ?: return null
    val meal = meal ?: return null
    val ref = SlotRef(slot.date, slot.mealType)
    val names = mealName(dishes)
    val recipeId = openRecipeId(dishes)
    return when (slot.kind) {
        SlotKind.SKIP -> null
        SlotKind.COOK -> {
            if (meal.status != MealStatus.PLANNED) return null
            val missing = plannedMissing(kitchen, mealId, dishes)
            TonightCard.Cook(
                slot = ref,
                mealId = mealId,
                dishes = names,
                recipeId = recipeId,
                portions = meal.portions,
                eatsHere = slot.portions,
                bucket = Matcher.bucketOf(missing.size),
                missing = missing.map { it.name },
                thaw = kitchen.thawNamesOf(mealId),
                substitutes = plannedSubstitutes(kitchen, mealId),
                seasoning = dishes.firstOrNull { it.role == DishRole.SEASONING }?.recipeName,
            )
        }
        SlotKind.LEFTOVERS -> {
            if (slot.consumedAt != null) return null
            val snapshot = kitchen.snapshot
            TonightCard.Leftovers(
                slot = ref,
                mealId = mealId,
                dishes = names,
                recipeId = recipeId,
                from = snapshot.cookSlotOf(mealId)?.let { SessionRef.Slot(SlotRef(it.date, it.mealType)) }
                    ?: snapshot.mealDate(meal)?.let { SessionRef.CookedOn(it) }
                    ?: SessionRef.Unknown,
                portions = slot.portions ?: snapshot.portionsFor(slot.date, slot.mealType),
            )
        }
    }
}

/** The main's recipe, else the first side's; null when none of them still has one. */
private fun openRecipeId(dishes: List<MealDish>): Long? =
    dishes.firstOrNull { it.role == DishRole.MAIN && it.recipeId != null }?.recipeId
        ?: dishes.firstOrNull { it.role == DishRole.SIDE && it.recipeId != null }?.recipeId

/**
 * The ingredients planned meal [mealId] is missing, counted as What can I make counts them
 * ([Matcher]) but against the stock the plan reserves for this meal: an exact ingredient whose
 * shortfall leaves less than [Matcher.SLIGHTLY_SHORT_FRACTION] of what it needs, a staple that's
 * OUT (the plan never reserves staples), and a "to taste" or unconverted line with no stock left
 * for it, unless a substitute covers it (#30: covered lines count as present; a covered exact line
 * is no longer a shortfall) and the user didn't choose to buy the original. Required lines only;
 * distinct, in dish then recipe order. A rub or marinade with a made-ahead batch good on the meal's
 * day ([MadeAhead]) misses nothing.
 */
internal fun plannedMissing(kitchen: KitchenState, mealId: Long, dishes: List<MealDish>): List<Ingredient> {
    val snapshot = kitchen.snapshot
    val simulation = kitchen.simulation
    val short = simulation.shortfallsOf(mealId)
        .groupBy { it.ingredientId }
        .filterValues { shortfalls ->
            val needed = shortfalls.sumOf { it.needed }
            val have = needed - shortfalls.sumOf { it.missing }
            have < needed * Matcher.SLIGHTLY_SHORT_FRACTION - EPSILON
        }
        .keys
    val reservedHere = simulation.reservationsFor(mealId).map { it.ingredientId }.toSet()
    // A need the user buys the original for isn't covered (#25 AC4).
    val covered = kitchen.substitutesOf(mealId).map { it.ingredientId }.toSet()
    val date = snapshot.cookSlotOf(mealId)?.date ?: snapshot.today
    // Every dish, rubs and marinades too, as the plan reserves for them all; but not a rub or
    // marinade with a made-ahead batch, which stands in for its lines as in the plan.
    return dishes.asSequence()
        .filterNot { it.role == DishRole.SEASONING && it.recipeId?.let { id -> MadeAhead.batchFor(snapshot, id, date) } != null }
        .mapNotNull { it.recipeId }
        .flatMap { snapshot.linesOf(it).asSequence() }
        .filter { !it.optional }
        .filter { line ->
            val ingredient = line.ingredient
            when {
                ingredient.trackingMode == TrackingMode.LEVEL -> ingredient.id !in covered && stapleOut(kitchen, ingredient)
                line.amount is LineAmount.Base -> ingredient.id in short
                else -> ingredient.id !in covered && ingredient.id !in reservedHere && simulation.availableNow(ingredient.id).amount <= EPSILON
            }
        }
        .map { it.ingredient }
        .distinctBy { it.id }
        .toList()
}

/**
 * The substitutes the plan uses for planned meal [mealId] (#30 AC2): "Use onion instead of shallot"
 * per covered ingredient, in line order. A need the user chose to buy the original for isn't listed.
 */
internal fun plannedSubstitutes(kitchen: KitchenState, mealId: Long): List<CardSubstitute> {
    val snapshot = kitchen.snapshot
    return kitchen.substitutesOf(mealId)
        .mapNotNull { cover ->
            val original = snapshot.ingredient(cover.ingredientId) ?: return@mapNotNull null
            val parts = cover.substituteIds.mapNotNull { snapshot.ingredient(it)?.name?.inSentence() }
            if (parts.isEmpty()) null else CardSubstitute(parts.joinToString(" + "), original.name.inSentence())
        }
}

/** True when the staple has no unexpired level batch above OUT, as [Matcher] reads its level. */
private fun stapleOut(kitchen: KitchenState, ingredient: Ingredient): Boolean {
    val snapshot = kitchen.snapshot
    val best = snapshot.batchesOf(ingredient.id)
        .filter { batch -> batch.level != null && batch.useBy?.isBefore(snapshot.today) != true }
        .minOfOrNull { it.level!! }
    return (best ?: Level.OUT) == Level.OUT
}

private const val EPSILON = 1e-9
