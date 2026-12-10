package com.asmahood.sous.ui.digest

import com.asmahood.sous.data.inventory.Refreeze
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.notifications.digest.MarinadeStart
import com.asmahood.sous.notifications.digest.MealDay
import com.asmahood.sous.ui.kitchen.AdjustDone
import com.asmahood.sous.ui.kitchen.UndoProblem
import com.asmahood.sous.ui.kitchen.UseByDisplay
import java.time.LocalDate

/** What the digest screen shows (#52 AC6). */
sealed interface DigestUiState {

    data object Loading : DigestUiState

    /** Today's digest as the kitchen is now, in the digest's order: tonight, use soon, thaw, marinades. */
    data class Loaded(
        val today: LocalDate,
        val tonight: DigestTonightRow? = null,
        val useSoon: List<DigestUseSoonRow> = emptyList(),
        val thaw: List<DigestThawRow> = emptyList(),
        val marinades: List<DigestMarinadeRow> = emptyList(),
        /** A change is being saved; the actions wait. */
        val busy: Boolean = false,
        /** The open use-by picker, for a move to a place with no shelf life for the item. */
        val useByPicker: DigestUseByRequest? = null,
    ) : DigestUiState {
        /** Nothing to report. */
        val isEmpty: Boolean get() = tonight == null && useSoon.isEmpty() && thaw.isEmpty() && marinades.isEmpty()
    }
}

/**
 * Tonight's dinner, meal [mealId]: its [dishes] (main first, seasonings left out), [leftovers]
 * when it's a leftovers night. [recipeId] is the main dish's recipe, which the row opens; null
 * when that recipe is gone.
 */
data class DigestTonightRow(
    val mealId: Long,
    val dishes: List<String>,
    val leftovers: Boolean,
    val recipeId: Long?,
)

/** An item to use soon. */
data class DigestUseSoonRow(
    val itemId: Long,
    val name: String,
    val isLeftover: Boolean,
    val isPrepared: Boolean,
    val location: Location,
    val useBy: UseByDisplay,
    /** The catalog ingredient, for Recipes using this; null for leftovers and prepared items. */
    val ingredientId: Long?,
    /** Whether it came out of the freezer, and may go back in (#216). */
    val refreeze: Refreeze = Refreeze.OK,
) {
    /** Move to freezer is offered unless it is already there, or is thawed raw meat, poultry or seafood. */
    val canFreeze: Boolean get() = location != Location.FREEZER && refreeze != Refreeze.NOT_ADVISED
}

/**
 * Freezer item [itemId] that tomorrow's meals need, to move to the fridge.
 *
 * Thawed moves [moveAmount] of it in [moveUnit] (a part of an ingredient batch in its base unit, or
 * leftover portions with a null unit), or the whole item when [moveAmount] is null: when the meals
 * need all of it, or it's a level or prepared item, which only move whole.
 */
data class DigestThawRow(
    val itemId: Long,
    val name: String,
    /** How much the meals need, as it reads ("500 g", "2 eggs"); null for leftovers and level items. */
    val amount: String?,
    /** A leftover's portions needed, as they read ("2", "1½"); null for ingredient items. */
    val portions: String?,
    /** The meals it's for, in tomorrow's meal order. */
    val forMeals: List<DigestThawMeal>,
    val moveAmount: Double?,
    val moveUnit: String?,
    /** Whether [amount] already names the item ("2 eggs" of Eggs), so the message doesn't name it twice. */
    val amountNamesItem: Boolean = false,
    /** A made-ahead rub or marinade (#253), which shows its badge. */
    val isPrepared: Boolean = false,
) {
    val isLeftover: Boolean get() = portions != null

    /** Whether [portions] reads as one portion. */
    val singlePortion: Boolean get() = portions == "1"
}

/** A meal tomorrow a thaw item is for: its [mealType] and its [name] (the main dish). */
data class DigestThawMeal(val mealType: MealType, val name: String)

/**
 * Marinade [name] (recipe [recipeId], which the row opens) to [start] for meal [mealId] on
 * [mealDay]: its [mealType] and main [dish] (null when it has no named dish). It marinates at least
 * [minHours] hours, at most [maxHours] when set ("4", "2.5"); [notBefore] is the earliest start
 * that keeps within the maximum, while it's still ahead.
 */
data class DigestMarinadeRow(
    val recipeId: Long,
    val mealId: Long,
    val name: String,
    val start: MarinadeStart,
    val notBefore: java.time.LocalTime?,
    val minHours: String,
    val maxHours: String?,
    val mealDay: MealDay,
    val mealType: MealType,
    val dish: String?,
)

/** A use-by to pick for item [itemId], moving it [to] a place with no shelf life for it. */
data class DigestUseByRequest(val itemId: Long, val to: Location, val initial: LocalDate)

/** One-off messages for the snackbar. */
sealed interface DigestMessage {
    /** A saved move, for the screen to word and offer for undo. */
    data class Done(val done: AdjustDone) : DigestMessage

    /** The item was deleted before the change could be saved. */
    data object ItemGone : DigestMessage

    /** The change couldn't be saved. */
    data object SaveFailed : DigestMessage

    data class UndoFailed(val problem: UndoProblem) : DigestMessage
}
