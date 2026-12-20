package com.asmahood.sous.data.substitution

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.engine.model.SubstitutionSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** [SubstitutionRepository] backed by the Room database. */
@Singleton
class OfflineSubstitutionRepository @Inject constructor(
    private val db: SousDatabase,
) : SubstitutionRepository {

    private val dao = db.substitutionDao()

    override fun observeFor(ingredientId: Long): Flow<IngredientSubstitutions> =
        dao.observeFor(ingredientId)
            .map { rows -> rows.toIngredientSubstitutions(ingredientId) }
            .distinctUntilChanged()

    override suspend fun create(draft: SubstitutionDraft): Long = insert(draft, SubstitutionSource.USER, oneOff = false)

    override suspend fun createFromAi(draft: SubstitutionDraft, oneOff: Boolean, keep: Set<Long>): Long {
        val clean = draft.validated()
        return db.withTransaction {
            if (oneOff) dao.deleteUnusedOneOffs(keep)
            insert(clean, SubstitutionSource.AI, oneOff)
        }
    }

    private suspend fun insert(draft: SubstitutionDraft, source: SubstitutionSource, oneOff: Boolean): Long {
        val clean = draft.validated()
        return db.withTransaction {
            val id = dao.insert(
                SubstitutionEntity(
                    ingredientId = clean.original.ingredientId,
                    originalAmount = clean.original.amount,
                    originalUnit = clean.original.unit,
                    twoWay = clean.twoWay,
                    note = clean.note,
                    source = source,
                    seedKey = null,
                    hidden = false,
                    oneOff = oneOff,
                ),
            )
            dao.insertParts(clean.partEntities(id))
            id
        }
    }

    override suspend fun update(id: Long, draft: SubstitutionDraft): SaveSubstitutionResult {
        val clean = draft.validated()
        return db.withTransaction {
            val existing = dao.get(id) ?: return@withTransaction SaveSubstitutionResult.NotFound
            dao.update(
                existing.copy(
                    ingredientId = clean.original.ingredientId,
                    originalAmount = clean.original.amount,
                    originalUnit = clean.original.unit,
                    twoWay = clean.twoWay,
                    note = clean.note,
                    source = SubstitutionSource.USER,
                ),
            )
            dao.deleteParts(id)
            dao.insertParts(clean.partEntities(id))
            SaveSubstitutionResult.Saved
        }
    }

    override suspend fun delete(id: Long): DeleteSubstitutionResult = db.withTransaction {
        val existing = dao.get(id) ?: return@withTransaction DeleteSubstitutionResult.NotFound
        if (existing.seedKey != null) {
            dao.setHidden(id, true)
            DeleteSubstitutionResult.Hidden(id)
        } else {
            val parts = dao.getParts(id)
            // Planned meals that picked it go back to the in-stock default, not to the original.
            db.mealSubstitutionDao().deletePlannedFor(id)
            dao.delete(id)
            DeleteSubstitutionResult.Deleted(existing, parts)
        }
    }

    override suspend fun undoDelete(deleted: DeleteSubstitutionResult): Boolean = when (deleted) {
        is DeleteSubstitutionResult.Hidden -> dao.setHidden(deleted.id, false) > 0
        is DeleteSubstitutionResult.Deleted -> try {
            db.withTransaction {
                dao.insert(deleted.substitution)
                dao.insertParts(deleted.parts)
            }
            true
        } catch (gone: SQLiteConstraintException) {
            // An ingredient it uses was deleted, or the id was somehow reused; nothing was written.
            false
        }
        DeleteSubstitutionResult.NotFound -> false
    }

    override suspend fun restoreHidden(ingredientId: Long): Int = dao.restoreHidden(ingredientId)

    private fun SubstitutionDraft.validated(): SubstitutionDraft {
        val problems = problems()
        require(problems.isEmpty()) { "invalid substitution: $problems" }
        return copy(
            original = original.copy(unit = original.unit.trim()),
            parts = parts.map { it.copy(unit = it.unit.trim()) },
            note = note?.trim()?.ifEmpty { null },
        )
    }

    private fun SubstitutionDraft.partEntities(substitutionId: Long) = parts.map {
        SubstitutionPartEntity(
            substitutionId = substitutionId,
            ingredientId = it.ingredientId,
            amount = it.amount,
            unit = it.unit,
        )
    }
}

/** Groups the DAO's part rows into what shows on [ingredientId]'s screen. */
internal fun List<SubstitutionPartRow>.toIngredientSubstitutions(ingredientId: Long): IngredientSubstitutions {
    val bySubstitution = groupBy { it.substitution.id }.values
    val hiddenSeeded = bySubstitution.count { rows ->
        rows.first().substitution.let { it.hidden && it.seedKey != null }
    }
    val shown = bySubstitution
        .filterNot { it.first().substitution.hidden }
        .map { it.toIngredientSubstitution(ingredientId) }
        .sortedWith(
            compareBy<IngredientSubstitution> { it.reversed }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.parts.first().name }
                .thenBy { it.id },
        )
    return IngredientSubstitutions(shown, hiddenSeeded)
}

private fun List<SubstitutionPartRow>.toIngredientSubstitution(ingredientId: Long): IngredientSubstitution {
    val s = first().substitution
    val original = NamedAmount(s.ingredientId, first().originalName, s.originalAmount, s.originalUnit)
    val parts = map { NamedAmount(it.partIngredientId, it.partName, it.partAmount, it.partUnit) }
    // A substitution never lists its original as a part, so it shows from its original's side unless
    // it's a two-way one found through its only part.
    val reversed = s.ingredientId != ingredientId
    return IngredientSubstitution(
        id = s.id,
        original = if (reversed) parts.single() else original,
        parts = if (reversed) listOf(original) else parts,
        note = s.note,
        twoWay = s.twoWay,
        source = s.source,
        seeded = s.seedKey != null,
        reversed = reversed,
    )
}
