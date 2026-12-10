package com.asmahood.sous.ui.grocery

import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import java.time.LocalDate

/**
 * The Grocery tab: what's still to buy by category in store order, then what's in the cart.
 * [today] dates the meals each row is for; null until loaded.
 */
data class GroceryUiState(
    val isLoaded: Boolean = false,
    val today: LocalDate? = null,
    val sections: List<GrocerySection> = emptyList(),
    val inCart: List<GroceryRow> = emptyList(),
) {
    /** Loaded with nothing to buy and nothing in the cart. */
    val isEmpty: Boolean get() = isLoaded && sections.isEmpty() && inCart.isEmpty()
}

/** One store section; [title] is null for the trailing group without a category (shown as Other). */
data class GrocerySection(
    val key: String,
    val title: String?,
    val rows: List<GroceryRow>,
)

/** What a row ticks and removes: an ingredient's whole row, or one plain text item. */
sealed interface GroceryTarget {
    data class Ingredient(val ingredientId: Long) : GroceryTarget
    data class Text(val manualItemId: Long) : GroceryTarget
}

/** Why a staple or keep-stocked ingredient is on the list (#25 AC3). */
sealed interface GroceryRowState {
    /** A level-tracked staple at [level] (Low or Out). */
    data class Staple(val level: Level) : GroceryRowState

    /** A keep-stocked ingredient with [have] left, below its [min] ("2 left, keep 6"). */
    data class KeepStocked(val have: String, val min: String) : GroceryRowState
}

/**
 * A planned meal a row is for (#25 AC2); [amount] is what it's short, null when not known.
 * [instead] names the substitute (in sentence case) the user chose to buy this instead of (#25 AC4).
 */
data class GroceryMealLine(
    val mealId: Long,
    val date: LocalDate,
    val mealType: MealType,
    val name: String,
    val amount: String?,
    val instead: String? = null,
)

/** A planned meal whose need for a row's ingredient [use] (in sentence case) covers, so it's not bought for it (#25 AC4). */
data class GroceryCoveredLine(
    val mealId: Long,
    val date: LocalDate,
    val mealType: MealType,
    val name: String,
    val use: String,
)

/** What removing a row does: dismiss its auto item, remove the user's items, or both. */
enum class GroceryRemoval { DISMISS, REMOVE, BOTH, NONE }

/**
 * One row of the list.
 *
 * [amount] is what to buy, combined ("1.2 kg + 2 cups"); [bought] what was entered as bought,
 * for rows in the cart. [notes] and [recipes] come from the items the user added. [unitChoices]
 * are the units the amount bought can be entered in (null for a plain text item: any unit),
 * [defaultUnit] the one picked first.
 */
data class GroceryRow(
    val key: String,
    val target: GroceryTarget,
    val name: String,
    val amount: String?,
    val state: GroceryRowState?,
    val meals: List<GroceryMealLine>,
    val notes: List<String>,
    val recipes: List<String>,
    val inCart: Boolean,
    val bought: String?,
    val expanded: Boolean,
    val removal: GroceryRemoval,
    val unitChoices: List<String?>?,
    val defaultUnit: String?,
    /** The items the user added to this row, which Edit changes (#26 AC3); empty for an auto-only row. */
    val editable: List<EditableItem> = emptyList(),
    /** Planned meals a substitute covers this ingredient for, offering to buy it instead. */
    val covered: List<GroceryCoveredLine> = emptyList(),
)

/**
 * One item the user added, as the Edit dialog shows it: [text] for a plain text item (null for an
 * ingredient), its [amount] in [unit] and [note], and the [recipe] it was added for. [unitChoices]
 * are the units it can be in (null for a text item: any unit).
 */
data class EditableItem(
    val manualItemId: Long,
    val text: String?,
    val amount: Double?,
    val unit: String?,
    val note: String?,
    val recipe: String?,
    val unitChoices: List<String?>?,
)

/** What Edit saves for manual item [manualItemId]; [text] only for a text item. */
data class ManualItemEdit(
    val manualItemId: Long,
    val text: String?,
    val amount: Double?,
    val unit: String?,
    val note: String?,
)
