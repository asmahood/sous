package com.asmahood.sous.data.recipe

import com.asmahood.sous.engine.model.RecipeType
import kotlinx.coroutines.flow.Flow

/**
 * A recipe as the New-recipe form holds it. Nothing is checked until it is saved;
 * see [RecipeRepository.createRecipe].
 */
data class RecipeDraft(
    val name: String = "",
    /** Main by default; null means the user cleared it. */
    val type: RecipeType? = RecipeType.MAIN,
    val servings: Int? = null,
    val prepMinutes: Int? = null,
    val cookMinutes: Int? = null,
    val photoPath: String? = null,
    /** Main and Side only; null uses [RecipeDefaults.leftoversKeepDays]. */
    val leftoversKeepDays: Int? = null,
    /** Main and Side only. */
    val freezesWell: Boolean = false,
    /** The form's ingredient rows, in order. */
    val lines: List<IngredientLineDraft> = emptyList(),
    /** The method steps, in order. Optional. */
    val steps: List<String> = emptyList(),
)

/** One ingredient row of a [RecipeDraft]. */
data class IngredientLineDraft(
    /** The line as typed ("2 cloves garlic, minced"); blank saves the linked ingredient's name. */
    val originalText: String,
    /** The linked catalog ingredient; null until the line is linked. */
    val ingredientId: Long? = null,
    /** Null means "to taste": the line then has no unit. */
    val amount: Double? = null,
    val unit: String? = null,
    val prepNote: String? = null,
    val optional: Boolean = false,
) {
    /** A row the user left empty: no text and no ingredient. Skipped on save. */
    val isEmpty: Boolean
        get() = originalText.isBlank() && ingredientId == null
}

/** A saved recipe as the recipe list shows it. */
data class RecipeSummary(val id: Long, val name: String, val type: RecipeType)

/** A required field of a recipe. */
enum class RecipeField { NAME, TYPE, SERVINGS, INGREDIENTS }

sealed interface SaveRecipeResult {
    data class Saved(val id: Long) : SaveRecipeResult

    /**
     * Nothing was saved.
     *
     * @property missing the required fields that are empty
     * @property unlinkedLines indexes into [RecipeDraft.lines] of rows with text but no linked
     *   ingredient, or linked to one that no longer exists
     */
    data class Invalid(
        val missing: Set<RecipeField> = emptySet(),
        val unlinkedLines: List<Int> = emptyList(),
    ) : SaveRecipeResult
}

/** Defaults for new recipes. */
object RecipeDefaults {
    /**
     * Days cooked leftovers keep in the fridge: the lower bound of Health Canada's safe food
     * storage chart (3–4 days for cooked meat, poultry, fish, stews, egg and vegetable dishes).
     */
    const val LEFTOVERS_KEEP_DAYS = 3

    /** Whether recipes of [type] have leftovers: mains and sides do, rubs and marinades don't. */
    fun hasLeftovers(type: RecipeType): Boolean = type == RecipeType.MAIN || type == RecipeType.SIDE

    /** The default leftovers-keep days for [type]; null for types without leftovers. */
    fun leftoversKeepDays(type: RecipeType): Int? = if (hasLeftovers(type)) LEFTOVERS_KEEP_DAYS else null
}

/** The single entry point for recipe reads and writes. */
interface RecipeRepository {

    /** Every saved recipe, by name ignoring case; re-emits whenever recipes change. */
    fun observeRecipeSummaries(): Flow<List<RecipeSummary>>

    /**
     * Saves [draft] as a new, manually entered recipe, with its ingredient lines and steps, in
     * one transaction.
     *
     * Nothing is saved, and the result is [SaveRecipeResult.Invalid], when the name is blank,
     * the type is null, servings are missing or not positive, no ingredient row has anything in
     * it, or a row has text but no linked ingredient or one that no longer exists.
     *
     * - The name is trimmed. Empty ingredient rows ([IngredientLineDraft.isEmpty]) and blank
     *   steps are skipped; the rest keep their order, numbered from 0.
     * - Line text is kept as typed, or is the ingredient's name when blank; unit and prep note
     *   are trimmed, blank ones stored as null.
     * - Mains and sides without [RecipeDraft.leftoversKeepDays] get
     *   [RecipeDefaults.LEFTOVERS_KEEP_DAYS]. Rubs and marinades store no leftovers days and
     *   don't freeze well.
     *
     * @throws IllegalArgumentException for values the form never sends: negative prep or cook
     *   minutes, leftovers days that aren't positive, a line amount that isn't positive, or a
     *   unit on a "to taste" line
     */
    suspend fun createRecipe(draft: RecipeDraft): SaveRecipeResult
}
