package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteException
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.substitution.DeleteSubstitutionResult
import com.asmahood.sous.data.substitution.IngredientSubstitutions
import com.asmahood.sous.data.substitution.SaveSubstitutionResult
import com.asmahood.sous.data.substitution.SubstitutionDraft
import com.asmahood.sous.data.substitution.SubstitutionRepository
import com.asmahood.sous.engine.model.SubstitutionSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** In-memory [SubstitutionRepository]: [lists] is what [observeFor] emits per ingredient. */
class FakeSubstitutionRepository : SubstitutionRepository {
    val lists = MutableStateFlow<Map<Long, IngredientSubstitutions>>(emptyMap())

    /** Ids [delete] treats as seeded (hidden rather than deleted). */
    val seededIds = mutableSetOf<Long>()
    val deleted = mutableListOf<Long>()
    val undone = mutableListOf<DeleteSubstitutionResult>()
    val restored = mutableListOf<Long>()
    var undoSucceeds = true
    var restoreCount = 0
    var failDelete = false

    override fun observeFor(ingredientId: Long): Flow<IngredientSubstitutions> =
        lists.map { it[ingredientId] ?: IngredientSubstitutions(emptyList(), 0) }

    val created = mutableListOf<SubstitutionDraft>()
    val updated = mutableListOf<Pair<Long, SubstitutionDraft>>()

    /** What [update] returns. */
    var updateResult: SaveSubstitutionResult = SaveSubstitutionResult.Saved

    /** Thrown by [create] and [update] when set. */
    var saveFailure: Exception? = null

    override suspend fun create(draft: SubstitutionDraft): Long {
        saveFailure?.let { throw it }
        created += draft
        return 100L + created.size
    }

    /** [createFromAi]'s drafts, with whether each was a one-off. */
    val createdFromAi = mutableListOf<Pair<SubstitutionDraft, Boolean>>()

    override suspend fun createFromAi(draft: SubstitutionDraft, oneOff: Boolean, keep: Set<Long>): Long {
        saveFailure?.let { throw it }
        createdFromAi += draft to oneOff
        return 200L + createdFromAi.size
    }

    override suspend fun update(id: Long, draft: SubstitutionDraft): SaveSubstitutionResult {
        saveFailure?.let { throw it }
        updated += id to draft
        return updateResult
    }

    override suspend fun delete(id: Long): DeleteSubstitutionResult {
        if (failDelete) throw SQLiteException("disk full")
        deleted += id
        if (id in seededIds) return DeleteSubstitutionResult.Hidden(id)
        val entity = SubstitutionEntity(
            id = id,
            ingredientId = 1,
            originalAmount = 1.0,
            originalUnit = "cup",
            twoWay = false,
            note = null,
            source = SubstitutionSource.USER,
            seedKey = null,
            hidden = false,
        )
        return DeleteSubstitutionResult.Deleted(entity, emptyList())
    }

    override suspend fun undoDelete(deleted: DeleteSubstitutionResult): Boolean {
        undone += deleted
        return undoSucceeds
    }

    override suspend fun restoreHidden(ingredientId: Long): Int {
        restored += ingredientId
        return restoreCount
    }
}
