package com.asmahood.sous.ui.tags

import com.asmahood.sous.data.tag.DeleteResult
import com.asmahood.sous.data.tag.MergeResult
import com.asmahood.sous.data.tag.RenameResult
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Tag
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * A [TagRepository] a test drives by hand: nothing is listed until [cuisines] and [tags] emit.
 * Renames, merges and deletes are recorded and answered with the `next…` results; counts come from
 * [recipeCounts]. Recipe-editing calls aren't used by the screen and throw.
 */
class FakeTagRepository : TagRepository {

    val cuisines = MutableSharedFlow<List<Cuisine>>(replay = 1)
    val tags = MutableSharedFlow<List<Tag>>(replay = 1)

    /** Recipe counts by id, for both cuisines and tags (ids don't overlap in tests). */
    val recipeCounts = mutableMapOf<Long, Int>()

    var nextCuisineRename: () -> RenameResult<Cuisine> = { RenameResult.Renamed }
    var nextTagRename: () -> RenameResult<Tag> = { RenameResult.Renamed }
    var nextMerge: () -> MergeResult = { MergeResult.Merged }
    var nextDelete: () -> DeleteResult = { DeleteResult.Deleted }

    /** When set, renames wait for it before answering, so a test can act mid-save. */
    var renameGate: CompletableDeferred<Unit>? = null

    /** When set, counts wait for it before answering. */
    var countGate: CompletableDeferred<Unit>? = null

    val calls = mutableListOf<String>()

    override fun observeCuisines(): Flow<List<Cuisine>> = cuisines

    override suspend fun renameCuisine(id: Long, name: String): RenameResult<Cuisine> {
        calls += "renameCuisine($id, $name)"
        renameGate?.await()
        return nextCuisineRename()
    }

    override suspend fun mergeCuisine(fromId: Long, intoId: Long): MergeResult {
        calls += "mergeCuisine($fromId, $intoId)"
        return nextMerge()
    }

    override suspend fun deleteCuisine(id: Long): DeleteResult {
        calls += "deleteCuisine($id)"
        return nextDelete()
    }

    override suspend fun countRecipesWithCuisine(id: Long): Int = count(id)

    override fun observeTags(): Flow<List<Tag>> = tags

    override suspend fun renameTag(id: Long, name: String): RenameResult<Tag> {
        calls += "renameTag($id, $name)"
        renameGate?.await()
        return nextTagRename()
    }

    override suspend fun mergeTag(fromId: Long, intoId: Long): MergeResult {
        calls += "mergeTag($fromId, $intoId)"
        return nextMerge()
    }

    override suspend fun deleteTag(id: Long): DeleteResult {
        calls += "deleteTag($id)"
        return nextDelete()
    }

    override suspend fun countRecipesWithTag(id: Long): Int = count(id)

    override suspend fun addCuisine(name: String): Long = unused()
    override fun observeRecipeCuisines(recipeId: Long): Flow<List<Cuisine>> = unused()
    override suspend fun setRecipeCuisines(recipeId: Long, cuisineIds: Set<Long>) = unused()
    override fun suggestTags(query: String, limit: Int): Flow<List<Tag>> = unused()
    override fun observeRecipeTags(recipeId: Long): Flow<List<Tag>> = unused()
    override suspend fun setRecipeTags(recipeId: Long, names: List<String>) = unused()

    private suspend fun count(id: Long): Int {
        countGate?.await()
        return recipeCounts.getValue(id)
    }

    private fun unused(): Nothing = throw UnsupportedOperationException("not used by the screen")
}
