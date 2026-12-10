package com.asmahood.sous.data.note

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.CookNoteEntity
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/** [CookNoteRepository] backed by the Room database. */
@Singleton
class OfflineCookNoteRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
) : CookNoteRepository {

    private val dao = db.cookNoteDao()

    override suspend fun add(recipeId: Long, text: String, mealId: Long?): NoteResult {
        val trimmed = checkedText(text)
        return db.withTransaction {
            if (!dao.recipeExists(recipeId)) return@withTransaction NoteResult.RecipeNotFound
            val linked = mealId?.takeIf { dao.mealExists(it) }
            if (linked != null) {
                require(dao.mealHasRecipe(linked, recipeId)) { "meal $linked has no dish of recipe $recipeId" }
            }
            val now = clock.instant()
            val id = dao.insert(
                CookNoteEntity(recipeId = recipeId, mealId = linked, text = trimmed, createdAt = now, updatedAt = now),
            )
            NoteResult.Saved(id)
        }
    }

    override suspend fun update(id: Long, text: String): NoteResult {
        val trimmed = checkedText(text)
        return db.withTransaction {
            val note = dao.getById(id) ?: return@withTransaction NoteResult.NoteNotFound
            if (note.text != trimmed) dao.update(note.copy(text = trimmed, updatedAt = clock.instant()))
            NoteResult.Saved(id)
        }
    }

    override suspend fun delete(id: Long) {
        dao.delete(id)
    }

    private fun checkedText(text: String): String =
        text.trim().also { require(it.isNotEmpty()) { "a note can't be blank" } }
}
