package com.asmahood.sous.engine.digest

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import java.time.LocalDate
import java.time.LocalDateTime

/*
 * The content of the daily digest (#52), built by [DigestBuilder]. Structured,
 * not worded: the app writes the notification text and the digest screen lists
 * the items, with their ids for quick actions.
 */

/**
 * What the digest on [date] reports, in the order it says it: [tonight]'s dinner
 * first (AC5), then what to [useSoon] (AC2), then what to [thaw] for tomorrow
 * (AC4), then the [marinades] to start before the next digest (AC3, #15 AC4).
 * At least one of them is set; nothing to report is no digest.
 */
data class Digest(
    val date: LocalDate,
    val tonight: DigestMeal?,
    /** Every item in the use-soon window, soonest use-by first; the text names the first few. */
    val useSoon: List<DigestUseSoonItem>,
    /** Freezer items tomorrow's planned meals need, in tomorrow's meal order. */
    val thaw: List<DigestThaw>,
    /** Marinades to start before the next digest, soonest start first. */
    val marinades: List<DigestMarinade> = emptyList(),
) {
    val useSoonCount: Int get() = useSoon.size
}

/**
 * A meal on the plan: the [kind] of slot ([SlotKind.COOK] or [SlotKind.LEFTOVERS]) on [date] for
 * [mealType], the meal [mealId] and its [dishes] in dish order, which name it.
 */
data class DigestMeal(
    val date: LocalDate,
    val mealType: MealType,
    val kind: SlotKind,
    val mealId: Long,
    val dishes: List<MealDish>,
)

/**
 * Inventory item [itemId] in the use-soon window: an ingredient batch ([ingredientId]), a leftover
 * (from meal [mealId], null once it's deleted) or a prepared item. [name] is the ingredient's, or
 * the leftover's or prepared item's label.
 */
data class DigestUseSoonItem(
    val itemId: Long,
    val kind: InventoryKind,
    val ingredientId: Long?,
    val mealId: Long?,
    val name: String,
    val location: Location,
    val useBy: LocalDate,
)

/** Freezer item [itemId] that [forMeal], planned tomorrow, needs: move it to the fridge. */
sealed interface DigestThaw {
    val itemId: Long
    val name: String
    val forMeal: DigestMeal

    /** [amount] of ingredient batch [itemId], in the ingredient's [baseUnit]. */
    data class Ingredient(
        override val itemId: Long,
        override val name: String,
        override val forMeal: DigestMeal,
        val ingredientId: Long,
        val amount: Double,
        val baseUnit: BaseUnit,
    ) : DigestThaw

    /** [portions] of leftover [itemId], from meal [sourceMealId] (null once it's deleted). */
    data class Leftover(
        override val itemId: Long,
        override val name: String,
        override val forMeal: DigestMeal,
        val sourceMealId: Long?,
        val portions: Double,
    ) : DigestThaw

    /** Made-ahead batch [itemId] of rub or marinade [recipeId], standing in for its spices (#253). */
    data class Prepared(
        override val itemId: Long,
        override val name: String,
        override val forMeal: DigestMeal,
        val recipeId: Long,
    ) : DigestThaw
}

/**
 * Start marinade [name] (recipe [recipeId], the dish's name as planned) at [startAt], local time,
 * for [forMeal]: [marinateMinHours] before the meal, at most [marinateMaxHours] when set. [late]
 * when [startAt] has already passed but the meal hasn't: start it now, or it gets less than the
 * minimum.
 */
data class DigestMarinade(
    val forMeal: DigestMeal,
    val recipeId: Long,
    val name: String,
    val startAt: LocalDateTime,
    val marinateMinHours: Double,
    val marinateMaxHours: Double?,
    val late: Boolean,
)
