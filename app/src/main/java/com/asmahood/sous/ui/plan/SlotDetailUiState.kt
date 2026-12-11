package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.LeftoverAllocator
import com.asmahood.sous.engine.score.Score
import com.asmahood.sous.engine.score.ScoreFactor
import com.asmahood.sous.engine.score.Scorer
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.ui.recipes.inSentence
import java.time.LocalDate

/** The sheet a tapped slot opens (#35 AC7). */
sealed interface SlotDetailUi {
    val ref: SlotRef

    /**
     * Meal [mealId] cooks (or cooked, if [cooked]) at [ref]: [dishes], main first, [portions] of
     * them, [eatsHere] as on the slot. A planned meal has a [bucket], its [missing] ingredients and
     * the [substitutes] the plan uses for it; [canCookNow] when the slot is today. [moveTargets]
     * are the empty slots it can move to. [pairing] is the rub or marinade of a rubbed or
     * marinated main (#38 AC2), null for any other. [slotPortions] are the portions eaten here,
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
        val pairing: PairingUi? = null,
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

/** A main suggested for an empty slot, with its [bucket] there and why it ranks ([reason], if any). */
data class SuggestionUi(val recipeId: Long, val name: String, val bucket: Bucket, val reason: SuggestionReason?)

/** The reason line under a suggestion, from its score. */
sealed interface SuggestionReason {
    /** It uses [ingredients] that are due soon. */
    data class UsesSoon(val ingredients: List<String>) : SuggestionReason

    data object NeverCooked : SuggestionReason

    data object NotCookedLately : SuggestionReason

    /** Its latest rating lifts it. */
    data object Liked : SuggestionReason
}

/**
 * The rub or marinade of a meal whose main [baseId] is seasoned as [kind]: recipe [recipeId] named
 * [name] (both null: "None this time"; only [recipeId] once that recipe is deleted). [protein] is
 * the main's protein, which the picker can filter by.
 */
data class PairingUi(val kind: Seasoning, val baseId: Long, val recipeId: Long?, val name: String?, val protein: Protein?)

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
 * The detail of [ref] as it is in [weeks]: null if [ref] isn't in them. [entries] give the meal's
 * dishes; [kitchen] the planned meal's bucket and missing ingredients, or an empty slot's
 * suggestions. [leftovers] are the options an empty [ref] offers.
 */
internal fun buildSlotDetail(
    ref: SlotRef,
    weeks: List<WeekUi>,
    entries: List<PlanEntry>,
    kitchen: KitchenState,
    leftovers: List<LeftoverOption> = emptyList(),
): SlotDetailUi? {
    val days = weeks.flatMap { it.days }
    val day = days.firstOrNull { it.date == ref.date } ?: return null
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
            val missing = if (slot.cooked) emptyList() else missingOf(slot.mealId, entry, kitchen)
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
                    days.flatMap { listOf(it.lunch, it.dinner) }.filterIsInstance<SlotUi.Empty>().map { it.ref }
                },
                substitutes = if (slot.cooked) emptyList() else substitutesOf(slot.mealId, kitchen),
                pairing = pairingOf(entry, kitchen.snapshot),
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
 * The meal's rub or marinade when its main is rubbed or marinated, as it is now: its first
 * SEASONING dish's name, or null for "None this time". Null when the main isn't seasoned (or is gone).
 */
internal fun pairingOf(entry: PlanEntry?, snapshot: KitchenSnapshot): PairingUi? {
    val dishes = entry?.dishes ?: return null
    val main = dishes.firstOrNull { it.role == DishRole.MAIN }?.recipeId?.let { snapshot.recipe(it) } ?: return null
    if (main.seasoning == Seasoning.NONE) return null
    val seasoning = dishes.firstOrNull { it.role == DishRole.SEASONING }
    return PairingUi(
        kind = main.seasoning,
        baseId = main.id,
        recipeId = seasoning?.recipeId,
        name = seasoning?.recipeName,
        protein = main.mainProtein?.takeIf { it != Protein.NONE },
    )
}

/**
 * The planned meal's missing ingredients, as the bucket counts them: exact lines the plan's stock
 * can't cover once earlier meals have reserved theirs, then required staples that are out and no
 * substitute stands in for (one the user buys the original for is still missing).
 */
private fun missingOf(mealId: Long, entry: PlanEntry?, kitchen: KitchenState): List<MissingUi> {
    val snapshot = kitchen.snapshot
    val short = kitchen.simulation.shortfallsOf(mealId)
        .groupBy { it.ingredientId }
        .mapNotNull { (id, shortfalls) ->
            val ingredient = snapshot.ingredient(id) ?: return@mapNotNull null
            val unit = when (ingredient.baseUnit) {
                BaseUnit.GRAM -> "g"
                BaseUnit.MILLILITRE -> "ml"
                BaseUnit.EACH -> ingredient.eachUnitName
            }
            MissingUi.Short(ingredient.name, UnitFormatter.format(shortfalls.sumOf { it.missing }, unit))
        }
    val shortIds = kitchen.simulation.shortfallsOf(mealId).map { it.ingredientId }.toSet()
    val covered = kitchen.substitutesOf(mealId).map { it.ingredientId }.toSet()
    val out = entry?.dishes.orEmpty()
        .mapNotNull { it.recipeId }
        .flatMap { snapshot.linesOf(it) }
        .filter { !it.optional && it.ingredient.trackingMode == TrackingMode.LEVEL }
        .filter { it.ingredient.id !in shortIds && it.ingredient.id !in covered }
        .map { it.ingredient }
        .distinctBy { it.id }
        .filter { ingredient ->
            snapshot.batchesOf(ingredient.id)
                .filter { batch -> batch.level != null && batch.useBy?.isBefore(snapshot.today) != true }
                .minOfOrNull { it.level!! }
                .let { it == null || it == Level.OUT }
        }
        .map { MissingUi.Out(it.name) }
    return short + out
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

/** How many due-soon ingredients a reason names. */
private const val REASON_INGREDIENTS = 2

/**
 * The top [limit] mains for the empty slot [ref] (#35 AC6): every main matched at the slot's
 * portions and scored for its date and meal type by the [Scorer], in its ranking.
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
            SuggestionUi(recipe.id, recipe.name, scored.match.bucket, reasonOf(scored.score, snapshot))
        }
}

/** The first that applies: due-soon ingredients it uses, never cooked, not cooked lately, rated well. */
private fun reasonOf(score: Score, snapshot: KitchenSnapshot): SuggestionReason? {
    val useSoon = score.useSoon
        .sortedByDescending { it.points }
        .mapNotNull { snapshot.ingredient(it.ingredientId)?.name }
        .distinct()
        .take(REASON_INGREDIENTS)
    return when {
        useSoon.isNotEmpty() && score.pointsFor(ScoreFactor.USE_SOON) > 0 -> SuggestionReason.UsesSoon(useSoon)
        score.pointsFor(ScoreFactor.NEVER_COOKED) > 0 -> SuggestionReason.NeverCooked
        score.pointsFor(ScoreFactor.NOT_COOKED_LATELY) > 0 -> SuggestionReason.NotCookedLately
        score.pointsFor(ScoreFactor.RATING) > 0 -> SuggestionReason.Liked
        else -> null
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
