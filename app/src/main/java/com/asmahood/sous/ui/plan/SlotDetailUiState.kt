package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.compose.MealComposer
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.model.mainSeasoningOf
import com.asmahood.sous.engine.model.seasoningFor
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.plan.LeftoverAllocator
import com.asmahood.sous.engine.score.Reasons
import com.asmahood.sous.engine.score.Scorer
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.units.ShortfallFormatter
import com.asmahood.sous.ui.recipes.inSentence
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.suggest.cardBadges
import com.asmahood.sous.ui.suggest.toReasonUi
import java.time.LocalDate

/** The sheet a tapped slot opens (#35 AC7). */
sealed interface SlotDetailUi {
    val ref: SlotRef

    /**
     * Meal [mealId] cooks (or cooked, if [cooked]) at [ref]: [dishes], main first, [portions] of
     * them, [eatsHere] as on the slot. A planned meal has a [bucket], its [missing] ingredients and
     * the [substitutes] the plan uses for it; [canCookNow] when the slot is today. [moveTargets]
     * are the empty slots it can move to. [pairings] are the rub or marinade of a rubbed or
     * marinated main (#38 AC2) and the seasoning, glaze or dressing of each seasoned side (#364),
     * main first then in dish order. [slotPortions] are the portions eaten here,
     * which a planned meal can change (#39 AC1); null once cooked.
     */
    data class Cook(
        override val ref: SlotRef,
        val mealId: Long,
        val dishes: List<DishUi>,
        val portions: Int,
        val eatsHere: Int?,
        val cooked: Boolean,
        val leftoverSlots: List<SlotRef>,
        val unassigned: Int,
        val bucket: Bucket?,
        val missing: List<MissingUi>,
        val canCookNow: Boolean,
        val moveTargets: List<SlotRef>,
        val substitutes: List<SubstituteUi> = emptyList(),
        val pairings: List<PairingUi> = emptyList(),
        val slotPortions: SlotPortionsUi? = null,
    ) : SlotDetailUi

    /**
     * [portions] of meal [mealId]'s leftovers ([dishes]) are eaten at [ref]; cooked at [from]. The
     * meal has [unassigned] portions no slot eats (#39 AC3). [slotPortions] can change them while
     * the slot isn't eaten; null once it is.
     */
    data class Leftovers(
        override val ref: SlotRef,
        val mealId: Long,
        val dishes: List<String>,
        val from: SessionRef,
        val portions: Int,
        val unassigned: Int = 0,
        val slotPortions: SlotPortionsUi? = null,
    ) : SlotDetailUi

    data class Skip(override val ref: SlotRef) : SlotDetailUi

    /**
     * Nothing planned; the sheet offers Add meal and Skip, then [leftovers] that can fill it
     * (#36 AC4) and [suggestions] for it (#35 AC6). The slot eats [portions], which
     * [slotPortions] can change (#39 AC1).
     */
    data class Empty(
        override val ref: SlotRef,
        val portions: Int,
        val leftovers: List<LeftoverOptionUi> = emptyList(),
        val suggestions: List<SuggestionUi> = emptyList(),
        val slotPortions: SlotPortionsUi = SlotPortionsUi(portions, portions, overridden = false),
    ) : SlotDetailUi
}

/** The portions eaten at the slot, when they can be changed. */
internal fun SlotDetailUi.editablePortions(): SlotPortionsUi? = when (this) {
    is SlotDetailUi.Empty -> slotPortions
    is SlotDetailUi.Cook -> slotPortions
    is SlotDetailUi.Leftovers -> slotPortions
    is SlotDetailUi.Skip -> null
}

/**
 * The portions eaten at a slot (#39 AC1): [portions] now, [default] for its meal type (lunch or
 * dinner portions in Settings), and whether [portions] is the slot's own ([overridden]). Portions
 * the slot stores that equal the default (leftover slots filled at their default) aren't overridden:
 * there's nothing to reset.
 */
data class SlotPortionsUi(val portions: Int, val default: Int, val overridden: Boolean)

/**
 * Meal [mealId]'s unassigned leftovers ([name]) that can fill an empty slot: [portions] whole
 * portions good that day, until [lastDate] (null: they keep). [frozen] if some are frozen;
 * [toCook] while the meal is still planned.
 */
data class LeftoverOptionUi(
    val mealId: Long,
    val name: String,
    val portions: Int,
    val lastDate: LocalDate?,
    val frozen: Boolean,
    val toCook: Boolean,
)

/**
 * A main suggested for an empty slot, with its [bucket] there and its top [reasons] (#32 AC1-AC2):
 * the strongest positives, then any significant drawback. [badges] are up to two of the recipe's
 * own nutrition badges, High in first (#66 AC6), leaving out any [reasons] already show.
 */
data class SuggestionUi(
    val recipeId: Long,
    val name: String,
    val bucket: Bucket,
    val reasons: List<ReasonUi> = emptyList(),
    val badges: List<NutritionBadge> = emptyList(),
)

/**
 * The rub, marinade, seasoning, glaze or dressing of meal dish [dishId], recipe [baseId] seasoned as
 * [kind]: recipe [recipeId] named [name] (both null: "None this time"; only [recipeId] once that
 * recipe is deleted). [protein] is the base's protein, which the picker can filter by (Vegetables
 * for a side without one). [forDishId] is what [com.asmahood.sous.data.plan.PlanRepository.setSeasoning]
 * takes: null for the main, else the side's [dishId].
 */
data class PairingUi(
    val kind: Seasoning,
    val baseId: Long,
    val recipeId: Long?,
    val name: String?,
    val protein: Protein?,
    val dishId: Long = 0,
    val forDishId: Long? = null,
)

/** A dish of the meal: [recipeId] is null once its recipe is deleted. */
data class DishUi(val id: Long, val recipeId: Long?, val name: String, val role: DishRole)

/** An ingredient the planned meal is missing. */
sealed interface MissingUi {
    val name: String

    /** [amount] (formatted, "300 g") of it has no stock. */
    data class Short(override val name: String, val amount: String) : MissingUi

    /** A level-tracked staple that's out. */
    data class Out(override val name: String) : MissingUi
}

/**
 * A need of the planned meal an in-stock substitute covers (#25 AC4, #30): "Use [use] instead of
 * [original]", names in sentence case. When [boughtOriginal], the user chose to buy the original
 * (ingredient [ingredientId]) instead, and it's on the grocery list.
 */
data class SubstituteUi(
    val ingredientId: Long,
    val original: String,
    val use: String,
    val boughtOriginal: Boolean,
)

/** Picking another recipe for dish [dishId] ([role]): [query] typed, [candidates] that match it. */
data class RecipePickerUi(
    val dishId: Long,
    val role: DishRole,
    val query: String,
    val candidates: List<RecipeOptionUi>,
)

/** A recipe to swap in, with its bucket now (null when it has no match). */
data class RecipeOptionUi(val id: Long, val name: String, val bucket: Bucket?)

/**
 * The detail of [ref] as it is in [planDays]: null if it isn't a day a sheet opens on (a past day
 * of this week, or an empty later day). Move offers the empty slots of this week from today and
 * next week only (#372 AC3). [entries] give the meal's
 * dishes; [kitchen] the planned meal's bucket and missing ingredients, or an empty slot's
 * suggestions. [leftovers] are the options an empty [ref] offers.
 */
internal fun buildSlotDetail(
    ref: SlotRef,
    planDays: PlanDays,
    entries: List<PlanEntry>,
    kitchen: KitchenState,
    leftovers: List<LeftoverOption> = emptyList(),
): SlotDetailUi? {
    val day = planDays.openable.firstOrNull { it.date == ref.date } ?: return null
    val slot = if (ref.mealType == MealType.LUNCH) day.lunch else day.dinner
    val defaultPortions = kitchen.snapshot.settings.defaultPortions(ref.mealType)
    return when (slot) {
        is SlotUi.Empty -> SlotDetailUi.Empty(
            ref = ref,
            portions = kitchen.snapshot.portionsFor(ref.date, ref.mealType),
            slotPortions = SlotPortionsUi(
                portions = kitchen.snapshot.portionsFor(ref.date, ref.mealType),
                default = defaultPortions,
                overridden = kitchen.snapshot.portionsFor(ref.date, ref.mealType) != defaultPortions,
            ),
            leftovers = leftovers.map {
                LeftoverOptionUi(it.mealId, it.name, it.portions, it.lastDate, it.frozen, toCook = it.status == MealStatus.PLANNED)
            },
            suggestions = buildSlotSuggestions(ref, kitchen),
        )
        is SlotUi.Skip -> SlotDetailUi.Skip(ref)
        is SlotUi.Leftovers -> {
            val entry = entries.firstOrNull { it.slot.date == ref.date && it.slot.mealType == ref.mealType }
            val portions = entry?.slot?.portions ?: defaultPortions
            SlotDetailUi.Leftovers(
                ref = ref,
                mealId = slot.mealId,
                dishes = slot.dishes,
                from = slot.from,
                portions = portions,
                unassigned = LeftoverAllocator.unassignedPortions(kitchen.snapshot, slot.mealId),
                slotPortions = if (entry?.slot?.consumedAt == null) {
                    SlotPortionsUi(portions, defaultPortions, overridden = portions != defaultPortions)
                } else {
                    null
                },
            )
        }
        is SlotUi.Cook -> {
            val entry = entries.firstOrNull { it.slot.date == ref.date && it.slot.mealType == ref.mealType }
            val dishes = entry?.dishes.orEmpty()
                .filter { it.role != DishRole.SEASONING }
                .map { DishUi(it.id, it.recipeId, it.recipeName, it.role) }
            val missing = if (slot.cooked) emptyList() else missingOf(slot.mealId, entry, slot.portions, kitchen)
            SlotDetailUi.Cook(
                ref = ref,
                mealId = slot.mealId,
                dishes = dishes,
                portions = slot.portions,
                eatsHere = slot.eatsHere,
                cooked = slot.cooked,
                leftoverSlots = slot.leftoverSlots,
                unassigned = slot.unassigned,
                bucket = if (slot.cooked) null else Matcher.bucketOf(missing.size),
                missing = missing,
                canCookNow = !slot.cooked && ref.date == kitchen.today,
                moveTargets = if (slot.cooked) {
                    emptyList()
                } else {
                    planDays.weeks.flatMap { it.days }.flatMap { listOf(it.lunch, it.dinner) }
                        .filterIsInstance<SlotUi.Empty>().map { it.ref }
                        .filter { marinateFits(slot.mealId, it, kitchen.snapshot) }
                },
                substitutes = if (slot.cooked) emptyList() else substitutesOf(slot.mealId, kitchen),
                pairings = pairingsOf(entry, kitchen.snapshot),
                slotPortions = if (slot.cooked) {
                    null
                } else {
                    SlotPortionsUi(slot.eatsHere ?: defaultPortions, defaultPortions, overridden = (slot.eatsHere ?: defaultPortions) != defaultPortions)
                },
            )
        }
    }
}

/**
 * Whether planned meal [mealId]'s marinade still has its lead time if the meal moves to [target]:
 * the same check as Add meal's Another day, so Move never makes a meal too late to marinate. True
 * for a meal without a marinade with a minimum time.
 */
private fun marinateFits(mealId: Long, target: SlotRef, snapshot: KitchenSnapshot): Boolean {
    val timing = MarinadeTiming.forMeal(snapshot, mealId) ?: return true
    val marinade = snapshot.recipe(timing.marinadeId) ?: return true
    val dish = snapshot.recipe(timing.dishId) ?: return true
    return MarinadeTiming.of(snapshot.settings, snapshot.zone, target.date, target.mealType, marinade, dish)?.tooLate(snapshot.now) != true
}

/**
 * The meal's pairings as they are now: one for its main when it's rubbed or marinated, then one for
 * each side that's seasoned, glazed or dressed (#364), each naming the SEASONING dish that goes with
 * it ([seasoningFor]), or null for "None this time". Empty for a meal with neither (or gone).
 */
internal fun pairingsOf(entry: PlanEntry?, snapshot: KitchenSnapshot): List<PairingUi> {
    val dishes = entry?.dishes ?: return emptyList()
    return dishes.filter { it.role == DishRole.MAIN || it.role == DishRole.SIDE }.mapNotNull { dish ->
        val base = dish.recipeId?.let { snapshot.recipe(it) } ?: return@mapNotNull null
        val kind = SeasoningRules.normalise(base.type, base.seasoning)
        if (kind == Seasoning.NONE) return@mapNotNull null
        val side = dish.role == DishRole.SIDE
        val seasoning = if (side) seasoningFor(dish, dishes) else mainSeasoningOf(dishes)
        PairingUi(
            kind = kind,
            baseId = base.id,
            recipeId = seasoning?.recipeId,
            name = seasoning?.recipeName,
            protein = base.mainProtein?.takeIf { it != Protein.NONE } ?: Protein.VEGETABLES.takeIf { side },
            dishId = dish.id,
            forDishId = dish.id.takeIf { side },
        )
    }.sortedBy { it.forDishId != null }
}

/**
 * The planned meal's missing ingredients, as its recipe counts them ([plannedMatch]), in dish then
 * line order: an exact ingredient its required lines are short of or have none of, with how much
 * ("300 g short"); otherwise (a staple that's OUT, a "to taste" or unconverted line with no stock)
 * just that it's out.
 */
private fun missingOf(mealId: Long, entry: PlanEntry?, portions: Int, kitchen: KitchenState): List<MissingUi> {
    val match = plannedMatch(kitchen, mealId, entry?.dishes.orEmpty(), portions) ?: return emptyList()
    val missingLines = match.lines.filter { it.countsAsMissing }
    return match.missing.map { ingredient ->
        val short = missingLines.filter { it.ingredient.id == ingredient.id }.sumOf { line ->
            when (val status = line.status) {
                is LineStatus.Short -> status.needed - status.have
                LineStatus.Missing -> (line.line.base as? LineAmount.Base)?.amount ?: 0.0
                else -> 0.0
            }
        }
        if (short > 0.0) {
            MissingUi.Short(ingredient.name, ShortfallFormatter.format(short, ingredient.baseUnit, ingredient.eachUnitName))
        } else {
            MissingUi.Out(ingredient.name)
        }
    }
}

/**
 * Planned meal [mealId] of [dishes] at [portions] matched as its recipe is ([Matcher], #323):
 * every dish together ([MealComposer.matchDishes]), with the stock the plan reserves for it. A
 * line whose ingredient the user buys the original for (#25 AC4) uses the original, so it stays
 * missing. Null when none of its dishes still has a recipe.
 */
internal fun plannedMatch(kitchen: KitchenState, mealId: Long, dishes: List<MealDish>, portions: Int): RecipeMatch? {
    val snapshot = kitchen.snapshot
    val recipeIds = dishes.mapNotNull { it.recipeId }
    val bought = recipeIds.flatMap { snapshot.linesOf(it) }
        .filter { kitchen.buysOriginal(mealId, it.ingredient.id) }
        .associate { it.line.id to null as Long? }
    return MealComposer.matchDishes(
        kitchen = snapshot,
        simulation = kitchen.simulation,
        mainId = dishes.firstOrNull { it.role == DishRole.MAIN }?.recipeId,
        sideIds = dishes.filter { it.role == DishRole.SIDE }.mapNotNull { it.recipeId },
        seasoningId = mainSeasoningOf(dishes)?.recipeId,
        sideSeasoningIds = dishes.filter { it.role == DishRole.SIDE && it.recipeId != null }
            .mapNotNull { side -> seasoningFor(side, dishes)?.recipeId?.let { side.recipeId!! to it } }
            .toMap(),
        portions = portions,
        forMealId = mealId,
        chosen = bought,
    )
}

/** The substitutes the plan uses for planned meal [mealId], in line order, with the user's buy-original choices. */
private fun substitutesOf(mealId: Long, kitchen: KitchenState): List<SubstituteUi> {
    val snapshot = kitchen.snapshot
    return kitchen.simulation.coversOf(mealId).mapNotNull { cover ->
        val original = snapshot.ingredient(cover.ingredientId) ?: return@mapNotNull null
        val parts = cover.substituteIds.mapNotNull { snapshot.ingredient(it)?.name?.inSentence() }
        if (parts.isEmpty()) return@mapNotNull null
        SubstituteUi(
            ingredientId = original.id,
            original = original.name.inSentence(),
            use = parts.joinToString(" + "),
            boughtOriginal = kitchen.buysOriginal(mealId, original.id),
        )
    }
}

/** How many suggestions an empty slot offers. */
internal const val SLOT_SUGGESTIONS = 5

/**
 * The top [limit] mains for the empty slot [ref] (#35 AC6): every main matched at the slot's
 * portions and scored for its date and meal type by the [Scorer], in its ranking, each with its
 * top reasons there (#32).
 */
internal fun buildSlotSuggestions(ref: SlotRef, kitchen: KitchenState, limit: Int = SLOT_SUGGESTIONS): List<SuggestionUi> {
    val snapshot = kitchen.snapshot
    val portions = snapshot.portionsFor(ref.date, ref.mealType)
    val matches = snapshot.recipes
        .filter { it.type == RecipeType.MAIN }
        .mapNotNull { Matcher.match(snapshot, kitchen.simulation, it.id, portions) }
    return Scorer.scoreAll(matches, snapshot, kitchen.simulation, ref.date, ref.mealType)
        .take(limit)
        .map { scored ->
            val recipe = scored.match.recipe.recipe
            val reasons = Reasons.of(scored, snapshot, ref.date).top().toReasonUi(kitchen, ref.date)
            val badges = cardBadges(snapshot.nutritionOf(recipe.id)?.badges.orEmpty(), reasons)
            SuggestionUi(recipe.id, recipe.name, scored.match.bucket, reasons, badges)
        }
}

/**
 * Recipes to swap in for [dish] of a meal whose dishes are [dishes]: mains for a main, sides for a
 * side, not already in the meal, whose name contains [query]; ready first, then by name.
 */
internal fun buildRecipePicker(dish: DishUi, dishes: List<DishUi>, query: String, kitchen: KitchenState): RecipePickerUi {
    val type = if (dish.role == DishRole.MAIN) RecipeType.MAIN else RecipeType.SIDE
    val inMeal = dishes.mapNotNull { it.recipeId }.toSet()
    return RecipePickerUi(dish.id, dish.role, query, recipeOptions(type, inMeal, query, kitchen))
}

/**
 * Recipes of [type] not in [exclude] whose name contains [query], each with its bucket now: ready
 * first, then by name. The search behind the swap picker and Add meal's main and side pickers.
 */
internal fun recipeOptions(type: RecipeType, exclude: Set<Long>, query: String, kitchen: KitchenState): List<RecipeOptionUi> {
    val needle = query.trim()
    return kitchen.snapshot.recipes
        .filter { it.type == type && it.id !in exclude && it.name.contains(needle, ignoreCase = true) }
        .map { RecipeOptionUi(it.id, it.name, kitchen.matches[it.id]?.bucket) }
        .sortedWith(compareBy({ it.bucket?.ordinal ?: Bucket.entries.size }, { it.name.lowercase() }))
}
