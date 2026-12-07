package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.recipe.DeleteRecipeResult
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.data.recipe.SaveRecipeResult
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * A [RecipeRepository] a test drives by hand: nothing is listed until [summaries] emits, and
 * [createRecipe] records each draft and answers with [nextSaveResult]; [updateRecipe] records
 * each and answers Saved.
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

    override suspend fun getRecipeDraft(id: Long): RecipeDraft? = error("not used by these tests")

    /** Every recipe id and draft passed to [updateRecipe], in order. */
    val updatedDrafts = mutableListOf<Pair<Long, RecipeDraft>>()

    override suspend fun updateRecipe(id: Long, draft: RecipeDraft): SaveRecipeResult? {
        updatedDrafts += id to draft
        return SaveRecipeResult.Saved(id)
    }

    override suspend fun duplicateRecipe(id: Long): Long? = error("not used by these tests")

    override suspend fun upcomingPlannedDays(id: Long): List<LocalDate> = error("not used by these tests")

    override suspend fun deleteRecipe(id: Long): DeleteRecipeResult = error("not used by these tests")

    /** How many times [deleteOrphanPhotos] has been called. */
    var orphanSweeps = 0

    override suspend fun deleteOrphanPhotos() {
        orphanSweeps++
    }
}
