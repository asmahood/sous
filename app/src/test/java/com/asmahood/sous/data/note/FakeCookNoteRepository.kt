package com.asmahood.sous.data.note

import android.database.sqlite.SQLiteException

/** A [CookNoteRepository] that records the notes added, or throws while [failing]. */
class FakeCookNoteRepository : CookNoteRepository {

    /** A note added: its recipe, text and linked meal. */
    data class Added(val recipeId: Long, val text: String, val mealId: Long?)

    val added = mutableListOf<Added>()
    var failing = false

    override suspend fun add(recipeId: Long, text: String, mealId: Long?): NoteResult {
        if (failing) throw SQLiteException("disk I/O error")
        added += Added(recipeId, text, mealId)
        return NoteResult.Saved(added.size.toLong())
    }

    override suspend fun update(id: Long, text: String): NoteResult {
        if (failing) throw SQLiteException("disk I/O error")
        return NoteResult.Saved(id)
    }

    override suspend fun delete(id: Long) {
        if (failing) throw SQLiteException("disk I/O error")
    }
}
