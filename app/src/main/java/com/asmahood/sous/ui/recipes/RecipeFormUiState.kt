package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.engine.model.RecipeType

/**
 * The New recipe form as entered. Number fields hold their text as typed (digits only, see
 * [digitsOnly]); blank means not set.
 */
data class RecipeFormFields(
    val name: String = "",
    val type: RecipeType = RecipeType.MAIN,
    val servings: String = "",
    val prepMinutes: String = "",
    val cookMinutes: String = "",
    /** Main and Side only; kept while another type is picked so switching back restores it. */
    val leftoversKeepDays: String = RecipeDefaults.LEFTOVERS_KEEP_DAYS.toString(),
    /** Main and Side only; kept like [leftoversKeepDays]. */
    val freezesWell: Boolean = false,
) {
    /** Whether the leftovers row shows: Main and Side have leftovers, rubs and marinades don't. */
    val hasLeftovers: Boolean get() = RecipeDefaults.hasLeftovers(type)

    /** The draft to save. Blank leftovers days fall back to the repository's default. */
    fun toDraft(): RecipeDraft = RecipeDraft(
        name = name,
        type = type,
        servings = servings.toIntOrNull(),
        prepMinutes = prepMinutes.toIntOrNull(),
        cookMinutes = cookMinutes.toIntOrNull(),
        leftoversKeepDays = leftoversKeepDays.toIntOrNull(),
        freezesWell = freezesWell,
    )

    companion object {
        /** Longest number a number field takes. */
        const val MAX_DIGITS = 3

        /**
         * [text] reduced to what a number field holds: digits only, without leading zeros, at most
         * [MAX_DIGITS] long. "0" becomes blank, so a field is never zero.
         */
        fun digitsOnly(text: String): String = text.filter { it in '0'..'9' }.trimStart('0').take(MAX_DIGITS)
    }
}

/** What the New recipe screen shows. */
data class RecipeFormUiState(
    val form: RecipeFormFields = RecipeFormFields(),
    /** True once anything differs from how the form opened; closing then asks to discard. */
    val isDirty: Boolean = false,
    /** Required fields the last Save found empty; each clears once that field is edited. */
    val missing: Set<RecipeField> = emptySet(),
    /** Ingredient rows the last Save found unlinked; shown by the ingredient lines section. */
    val unlinkedLines: List<Int> = emptyList(),
    val isSaving: Boolean = false,
    /** The saved recipe's id; set once, after which the screen closes. */
    val savedId: Long? = null,
)
