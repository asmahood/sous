package com.asmahood.sous.ui.grocery

import com.asmahood.sous.data.grocery.FreezerSuggestion
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import java.time.LocalDate

/**
 * The Put away screen (#28 AC2-AC6): the In cart rows to store, the plain text items that won't be,
 * and the off-list search while [searching].
 */
data class PutAwayUiState(
    val isLoaded: Boolean = false,
    val today: LocalDate? = null,
    val rows: List<PutAwayRowUi> = emptyList(),
    val textRows: List<PutAwayTextRowUi> = emptyList(),
    val searching: Boolean = false,
    val query: String = "",
    val results: List<IngredientPickerRow> = emptyList(),
    val isSaving: Boolean = false,
    /** Something was edited or added: closing asks first. */
    val hasChanges: Boolean = false,
    /** Confirmed: the screen closes. */
    val done: Boolean = false,
) {
    val isEmpty: Boolean get() = isLoaded && rows.isEmpty() && textRows.isEmpty()

    val canConfirm: Boolean get() = isLoaded && !isSaving && !done && !isEmpty
}

/** How much of a row goes away: an amount typed in a unit, or Full for a level-tracked ingredient. */
sealed interface PutAwayAmountUi {

    /** [text] as typed, in [unit] (null is a plain count), one of [unitChoices]. */
    data class Amount(
        val text: String,
        val unit: String?,
        val unitChoices: List<String?>,
        val baseUnitName: String?,
    ) : PutAwayAmountUi

    data object Full : PutAwayAmountUi
}

/** Why a row can't be put away yet. */
enum class PutAwayRowProblem {
    /** No amount, or one that isn't a positive number. */
    NEEDS_AMOUNT,

    /** The amount's unit doesn't convert for the ingredient: pick another. */
    PICK_UNIT,

    /** Not usually kept at the row's location: set a use-by or pick another location. */
    NEEDS_USE_BY,

    /** The ingredient was deleted. */
    INGREDIENT_GONE,
}

/** A planned meal a freezer row thaws for: the reminder goes off on [on]. */
data class PutAwayThaw(val on: LocalDate, val mealName: String)

/**
 * One ingredient to put away. [useBy] is what the batch gets ([useByChosen] when the user picked
 * it); [neverExpires] rows have none. [needsUseBy] rows aren't usually kept at [location].
 */
data class PutAwayRowUi(
    val key: Int,
    val ingredientId: Long,
    val name: String,
    val amount: PutAwayAmountUi,
    val location: Location,
    val useBy: LocalDate?,
    val useByChosen: Boolean,
    val neverExpires: Boolean,
    val needsUseBy: Boolean,
    val freezerSuggestion: FreezerSuggestion?,
    val thaw: PutAwayThaw?,
    val offList: Boolean,
    val problem: PutAwayRowProblem?,
)

/** A plain text item: cleared from the list, never stored. [amount] as shown ("2 rolls"), if any. */
data class PutAwayTextRowUi(val key: Int, val text: String, val amount: String?)
