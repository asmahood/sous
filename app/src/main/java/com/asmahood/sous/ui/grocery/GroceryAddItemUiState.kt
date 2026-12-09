package com.asmahood.sous.ui.grocery

import com.asmahood.sous.engine.search.IngredientName
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.kitchen.parseAmount

/** What the grocery Add item screen is adding: a catalog ingredient, or the search text as a plain text item. */
sealed interface GroceryAddPick {

    /**
     * Catalog [ingredient] in [categoryName], with the [units] an amount can be entered in (base
     * unit first). [ownItemId] is the user's own item for it already on the list (not one added
     * for a recipe); saving updates that item instead of adding another.
     */
    data class Ingredient(
        val ingredient: com.asmahood.sous.engine.model.Ingredient,
        val categoryName: String,
        val units: List<String?>,
        val ownItemId: Long? = null,
    ) : GroceryAddPick

    /** A plain text item (paper towels) that never touches inventory. */
    data object Text : GroceryAddPick
}

/**
 * The grocery Add item screen (#26 AC1-AC2). While [searching] (always, until something is
 * picked) it shows the search; otherwise the details for [picked]: [text] for a text item, an
 * optional [amount] in [unit], and an optional [note].
 */
data class GroceryAddItemUiState(
    val query: String = "",
    val results: List<IngredientPickerRow> = emptyList(),
    val searching: Boolean = true,
    val picked: GroceryAddPick? = null,
    /** A text item's name. */
    val text: String = "",
    /** The amount as typed; blank is no amount. */
    val amount: String = "",
    /** The amount's unit; null is a plain count. Typed for a text item, picked for an ingredient. */
    val unit: String? = null,
    val note: String = "",
    val isSaving: Boolean = false,
) {
    /** The amount is blank or a positive number. */
    val amountValid: Boolean get() = amount.isBlank() || parseAmount(amount) != null

    val canSave: Boolean
        get() {
            val picked = picked ?: return false
            if (searching || isSaving || !amountValid) return false
            return picked !is GroceryAddPick.Text || text.isNotBlank()
        }

    /** Leaving now would lose what was picked. */
    val isDirty: Boolean get() = picked != null

    /**
     * Whether to offer adding the search text as a text item: it isn't blank, and no match's name
     * or alias is the same as it (then the match is what's meant).
     */
    val offersTextItem: Boolean
        get() = query.isNotBlank() && results.none { r -> (listOf(r.name) + r.aliases).any { IngredientName.same(query.trim(), it) } }

    /** The text item option comes first when nothing in the catalog matches (#26 AC2), else last. */
    val textItemFirst: Boolean get() = results.isEmpty()
}

/** One-off messages the screen shows as a snackbar. */
sealed interface GroceryAddItemMessage {
    /** [name] was put on the list; the screen is ready for the next item. */
    data class Added(val name: String) : GroceryAddItemMessage

    /** [name] was already on the list as the user's own item, which was updated. */
    data class Updated(val name: String) : GroceryAddItemMessage

    /** The database refused the save; the form stays. */
    data object SaveFailed : GroceryAddItemMessage

    /** The picked ingredient was deleted; pick another. */
    data object IngredientGone : GroceryAddItemMessage
}

/** Unit [choices] with [unit] added after the base unit if they don't have it (a unit added elsewhere, "pack"). */
internal fun unitChoicesWith(choices: List<String?>, unit: String?): List<String?> {
    if (unit == null || choices.any { UnitNames.normalise(it) == UnitNames.normalise(unit) }) return choices
    return choices.take(1) + unit + choices.drop(1)
}

/** An amount as a field shows it: 2.0 → "2", 1.5 → "1.5". */
internal fun amountFieldText(amount: Double?): String =
    amount?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty()
