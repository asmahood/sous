package com.asmahood.sous.ui.ingredient

import com.asmahood.sous.data.substitution.SubstitutionAmount
import com.asmahood.sous.data.substitution.SubstitutionDraft
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.ui.kitchen.parseAmount

/**
 * One amount on the substitution form: [amount] of an ingredient as typed, in [unit] (null is a
 * plain count), chosen from [units].
 *
 * @property key tells part rows apart while they're added and removed; 0 for the original
 */
data class SubstitutionAmountField(
    val key: Long,
    val ingredientId: Long,
    val name: String,
    val amount: String,
    val unit: String?,
    val units: List<String?>,
) {
    /** The amount as a number above zero, or null if it isn't one. */
    val parsedAmount: Double? get() = parseAmount(amount)

    fun toAmount(): SubstitutionAmount? = parsedAmount?.let {
        SubstitutionAmount(ingredientId, it, unit?.trim()?.ifEmpty { null } ?: UnitConverter.PLAIN_COUNT_UNIT)
    }
}

/** The substitution form as entered: [original] can be replaced by all of [parts] together. */
data class SubstitutionFormFields(
    val original: SubstitutionAmountField,
    val parts: List<SubstitutionAmountField> = emptyList(),
    val note: String = "",
    /** Only offered, and only saved, with a single part. */
    val twoWay: Boolean = false,
) {
    val twoWayAvailable: Boolean get() = parts.size == 1

    /** What stops the form being saved, field by field. */
    val errors: SubstitutionFormErrors
        get() = SubstitutionFormErrors(
            originalAmount = original.parsedAmount == null,
            partAmounts = parts.filter { it.parsedAmount == null }.map { it.key }.toSet(),
            noParts = parts.isEmpty(),
        )

    /** The draft to save, or null while an amount isn't a number above zero. */
    fun toDraft(): SubstitutionDraft? {
        val original = original.toAmount() ?: return null
        val parts = parts.map { it.toAmount() ?: return null }
        return SubstitutionDraft(
            original = original,
            parts = parts,
            note = note.trim().ifEmpty { null },
            twoWay = twoWay && twoWayAvailable,
        )
    }
}

/** The form's errors; [partAmounts] holds the keys of the parts whose amount is wrong. */
data class SubstitutionFormErrors(
    val originalAmount: Boolean = false,
    val partAmounts: Set<Long> = emptySet(),
    val noParts: Boolean = false,
) {
    val any: Boolean get() = originalAmount || partAmounts.isNotEmpty() || noParts
}

/** The ingredient picker for adding a part: search text and matches (the original and listed parts left out). */
data class PartPickerState(
    val query: String = "",
    val rows: List<IngredientPickerRow> = emptyList(),
)

/** What the Add / Edit substitution screen shows. */
sealed interface SubstitutionFormUiState {
    data object Loading : SubstitutionFormUiState

    /** The substitution, or the ingredient it's for, no longer exists; the screen closes. */
    data object Gone : SubstitutionFormUiState

    data class Loaded(
        val fields: SubstitutionFormFields,
        /** Editing an existing substitution rather than adding one. */
        val isEdit: Boolean = false,
        /** Editing a built-in substitution not yet changed: saving makes it the user's. */
        val showSeedWarning: Boolean = false,
        /** Set by the first Save with problems; errors then show and update as the form changes. */
        val showErrors: Boolean = false,
        /** True once anything differs from how the form opened; closing then asks to discard. */
        val isDirty: Boolean = false,
        val isSaving: Boolean = false,
        /** Open while a part is being picked. */
        val picker: PartPickerState? = null,
        /** Set once saved; the screen then closes. */
        val saved: Boolean = false,
    ) : SubstitutionFormUiState {
        val errors: SubstitutionFormErrors get() = if (showErrors) fields.errors else SubstitutionFormErrors()

        val canSave: Boolean get() = !isSaving && !saved
    }
}

/** One-off messages the screen shows as a snackbar. */
sealed interface SubstitutionFormMessage {
    /** The database refused the save (e.g. an ingredient was deleted meanwhile); the form stays. */
    data object SaveFailed : SubstitutionFormMessage
}
