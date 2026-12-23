package com.asmahood.sous.ui.importer

import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.DraftField
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.UnsureField
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.model.RecipeSource

/**
 * Turns a recipe AI read from photos (#17) into an [ImportedRecipeEntry] for the recipe form, with
 * the fields and lines it rated below [UNSURE_BELOW] flagged for review (AC3).
 */
internal object PhotoDraftMapping {

    /** A confidence below this marks a field or line as unsure. */
    const val UNSURE_BELOW = 0.7

    /**
     * The entry for [draft] read from [pages]: source AI, its type and proteins suited, and the
     * catalog cuisine among [cuisines] that matches AI's (ignoring case), if any. A field AI didn't
     * rate isn't flagged; a line AI didn't rate goes by the rating of the ingredients as a whole.
     */
    fun toEntry(draft: AiRecipeDraft, pages: List<ByteArray>, cuisines: List<String>): ImportedRecipeEntry {
        val kept = draft.ingredientLines.indices.filter { draft.ingredientLines[it].isNotBlank() }
        val wholeIngredients = draft.confidence[DraftField.INGREDIENTS]
        val unsureLines = kept.indices.filterTo(mutableSetOf()) { index ->
            val rating = draft.lineConfidence.getOrNull(kept[index]) ?: wholeIngredients
            rating.isUnsure()
        }
        val unsure = FIELDS.filterValues { draft.confidence[it].isUnsure() }.keys
        val recipe = ImportedRecipe(
            name = draft.name.trim(),
            servings = draft.portions?.takeIf { it > 0 },
            prepMinutes = draft.prepMinutes?.takeIf { it > 0 },
            cookMinutes = draft.cookMinutes?.takeIf { it > 0 },
            totalMinutes = draft.minutes?.takeIf { it > 0 },
            ingredientLines = kept.map { draft.ingredientLines[it].trim() },
            steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
            imageUrl = null,
            sourceUrl = "",
            component = draft.component,
        )
        val cuisine = draft.cuisine?.trim()?.let { name -> cuisines.firstOrNull { it.equals(name, ignoreCase = true) } }
        return ImportedRecipeEntry(
            recipe = recipe,
            photoPath = null,
            type = draft.type,
            suits = draft.suits,
            cuisine = cuisine,
            source = RecipeSource.AI,
            pages = pages,
            unsure = unsure,
            unsureLines = unsureLines,
        )
    }

    /** An empty form with [pages] to look at, for entering the recipe by hand (AC5); saved as typed in. */
    fun manualEntry(pages: List<ByteArray>): ImportedRecipeEntry = ImportedRecipeEntry(
        recipe = ImportedRecipe(
            name = "",
            servings = null,
            prepMinutes = null,
            cookMinutes = null,
            totalMinutes = null,
            ingredientLines = emptyList(),
            steps = emptyList(),
            imageUrl = null,
            sourceUrl = "",
        ),
        photoPath = null,
        pages = pages,
    )

    private fun Double?.isUnsure(): Boolean = this != null && this < UNSURE_BELOW

    /** Each form field and the draft field AI rates for it. */
    private val FIELDS: Map<UnsureField, DraftField> = mapOf(
        UnsureField.NAME to DraftField.NAME,
        UnsureField.SERVINGS to DraftField.PORTIONS,
        UnsureField.TIMES to DraftField.MINUTES,
        UnsureField.STEPS to DraftField.STEPS,
    )
}
