package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.units.UnitFormatter

/** The sheet a tapped slot opens (#35 AC7). */
sealed interface SlotDetailUi {
    val ref: SlotRef

    /**
     * Meal [mealId] cooks (or cooked, if [cooked]) at [ref]: [dishes], main first, [portions] of
     * them, [eatsHere] as on the slot. A planned meal has a [bucket] and its [missing] ingredients;
     * [canCookNow] when the slot is today. [moveTargets] are the empty slots it can move to.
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
    ) : SlotDetailUi

    /** [portions] of meal [mealId]'s leftovers ([dishes]) are eaten at [ref]; cooked at [from]. */
    data class Leftovers(
        override val ref: SlotRef,
        val mealId: Long,
        val dishes: List<String>,
        val from: SessionRef,
        val portions: Int,
    ) : SlotDetailUi

    data class Skip(override val ref: SlotRef) : SlotDetailUi

    /** Nothing planned; the sheet offers Add meal and Skip. */
    data class Empty(override val ref: SlotRef) : SlotDetailUi
}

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
 * dishes; [kitchen] the planned meal's bucket and missing ingredients.
 */
internal fun buildSlotDetail(
    ref: SlotRef,
    weeks: List<WeekUi>,
    entries: List<PlanEntry>,
    kitchen: KitchenState,
): SlotDetailUi? {
    val days = weeks.flatMap { it.days }
    val day = days.firstOrNull { it.date == ref.date } ?: return null
    val slot = if (ref.mealType == MealType.LUNCH) day.lunch else day.dinner
    return when (slot) {
        is SlotUi.Empty -> SlotDetailUi.Empty(ref)
        is SlotUi.Skip -> SlotDetailUi.Skip(ref)
        is SlotUi.Leftovers -> {
            val entry = entries.firstOrNull { it.slot.date == ref.date && it.slot.mealType == ref.mealType }
            val settings = kitchen.snapshot.settings
            SlotDetailUi.Leftovers(
                ref = ref,
                mealId = slot.mealId,
                dishes = slot.dishes,
                from = slot.from,
                portions = entry?.slot?.portions
                    ?: if (ref.mealType == MealType.LUNCH) settings.lunchPortions else settings.dinnerPortions,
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
            )
        }
    }
}

/**
 * The planned meal's missing ingredients, as the bucket counts them: exact lines the plan's stock
 * can't cover once earlier meals have reserved theirs, then required staples that are out.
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
    val out = entry?.dishes.orEmpty()
        .mapNotNull { it.recipeId }
        .flatMap { snapshot.linesOf(it) }
        .filter { !it.optional && it.ingredient.trackingMode == TrackingMode.LEVEL && it.ingredient.id !in shortIds }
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
