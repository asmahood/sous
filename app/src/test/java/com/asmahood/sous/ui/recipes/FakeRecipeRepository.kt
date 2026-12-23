package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.recipe.DeleteRecipeResult
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeExtras
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * A [RecipeRepository] a test drives by hand: nothing is listed until [summaries] emits, and
 * [createRecipe] records each draft and answers with [nextSaveResult]; [updateRecipe] records
 * each and answers [nextUpdateResult]. [getRecipeDraft] reads [drafts]; [duplicateRecipe],
 * [upcomingPlannedDays] and [deleteRecipe] answer from their `next…` properties, recording calls.
 * [findBySourceUrl] records each url and answers [nextSourceUrlMatch].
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

    /** Recipes in [summaries] that aren't in the library (AI trials, #388); [observeLibrarySummaries] leaves them out. */
    val notInLibrary = MutableStateFlow<Set<Long>>(emptySet())

    /** [summaries] without [notInLibrary]. */
    override fun observeLibrarySummaries(): Flow<List<RecipeSummary>> =
        combine(summaries, notInLibrary) { all, hidden -> all.filter { it.id !in hidden } }

    /** What [observeSuits] emits: the proteins each seasoning suits, by recipe id. */
    val suits = MutableStateFlow<Map<Long, Set<Protein>>>(emptyMap())

    override fun observeSuits(): Flow<Map<Long, Set<Protein>>> = suits

    /** Every [setLibraryStatus] call, in order. */
    val libraryStatusChanges = mutableListOf<Pair<Long, LibraryStatus>>()

    override suspend fun setLibraryStatus(id: Long, status: LibraryStatus): Boolean {
        libraryStatusChanges += id to status
        return true
    }

    override suspend fun createRecipe(draft: RecipeDraft): SaveRecipeResult {
        createdDrafts += draft
        saveGate?.await()
        return nextSaveResult()
    }

    /** The saved recipes [getRecipeDraft] returns, by id. */
    val drafts = mutableMapOf<Long, RecipeDraft>()

    override suspend fun getRecipeDraft(id: Long): RecipeDraft? = drafts[id]

    /** Every url passed to [findBySourceUrl], in order. */
    val sourceUrlLookups = mutableListOf<String>()

    /** What [findBySourceUrl] returns for a url, or throws. */
    var nextSourceUrlMatch: (String) -> RecipeSummary? = { null }

    override suspend fun findBySourceUrl(url: String): RecipeSummary? {
        sourceUrlLookups += url
        return nextSourceUrlMatch(url)
    }

    /** What [observeRecipeExtras] emits, by recipe id; an id not in it is a recipe that doesn't exist. */
    val extras = MutableStateFlow<Map<Long, RecipeExtras>>(emptyMap())

    override fun observeRecipeExtras(id: Long): Flow<RecipeExtras?> = extras.map { it[id] }

    /** Every recipe id and draft passed to [updateRecipe], in order. */
    val updatedDrafts = mutableListOf<Pair<Long, RecipeDraft>>()

    override suspend fun updateRecipe(id: Long, draft: RecipeDraft): SaveRecipeResult? {
        updatedDrafts += id to draft
        return nextUpdateResult(id)
    }

    /** What the next [updateRecipe] of an id returns, or throws. */
    var nextUpdateResult: (Long) -> SaveRecipeResult? = { SaveRecipeResult.Saved(it) }

    /** Every id passed to [duplicateRecipe], [upcomingPlannedDays] and [deleteRecipe], as "call(id)". */
    val calls = mutableListOf<String>()

    /** What the next [duplicateRecipe] returns, or throws. */
    var nextDuplicate: (Long) -> Long? = { null }

    /** What [upcomingPlannedDays] returns, or throws. */
    var plannedDays: (Long) -> List<LocalDate> = { emptyList() }

    /** What the next [deleteRecipe] returns, or throws. */
    var nextDelete: (Long) -> DeleteRecipeResult = { DeleteRecipeResult.Deleted(emptyList()) }

    override suspend fun duplicateRecipe(id: Long): Long? {
        calls += "duplicateRecipe($id)"
        return nextDuplicate(id)
    }

    override suspend fun upcomingPlannedDays(id: Long): List<LocalDate> {
        calls += "upcomingPlannedDays($id)"
        return plannedDays(id)
    }

    override suspend fun deleteRecipe(id: Long): DeleteRecipeResult {
        calls += "deleteRecipe($id)"
        return nextDelete(id)
    }

    /** How many times [deleteOrphanPhotos] has been called. */
    var orphanSweeps = 0

    override suspend fun deleteOrphanPhotos() {
        orphanSweeps++
    }
}
