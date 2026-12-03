package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.data.recipe.SaveRecipeResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * A [RecipeRepository] a test drives by hand: nothing is listed until [summaries] emits, and
 * [createRecipe] records each draft and answers with [nextSaveResult].
 */
class FakeRecipeRepository : RecipeRepository {

    val summaries = MutableSharedFlow<List<RecipeSummary>>(replay = 1)

    /** Every draft passed to [createRecipe], in order. */
    val createdDrafts = mutableListOf<RecipeDraft>()

    /** What the next [createRecipe] returns, or throws. */
    var nextSaveResult: () -> SaveRecipeResult = { SaveRecipeResult.Saved(createdDrafts.size.toLong()) }

    /** When set, [createRecipe] waits for it before answering, so a test can look mid-save. */
    var saveGate: CompletableDeferred<Unit>? = null

    override fun observeRecipeSummaries(): Flow<List<RecipeSummary>> = summaries

    override suspend fun createRecipe(draft: RecipeDraft): SaveRecipeResult {
        createdDrafts += draft
        saveGate?.await()
        return nextSaveResult()
    }
}
