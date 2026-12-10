package com.asmahood.sous.data.note

sealed interface NoteResult {
    /** Saved (or nothing needed saving); [id] is the note's. */
    data class Saved(val id: Long) : NoteResult

    /** The recipe no longer exists. Nothing was saved. */
    data object RecipeNotFound : NoteResult

    /** The note no longer exists. Nothing was saved. */
    data object NoteNotFound : NoteResult
}

/**
 * A recipe's cook notes (#45): adding a note at any time, optionally linked to a cook, and
 * editing or deleting it. Notes are read with the recipe (`RecipeRepository.observeRecipeExtras`,
 * newest first), which re-emits on every change made here.
 *
 * Notes aren't inventory actions: they write no events and have no undo.
 */
interface CookNoteRepository {

    /**
     * Adds a note with [text] (trimmed) to [recipeId], created and updated now. A [mealId] links
     * it to that cook, whose cooked-at is the note's cook date. If the meal no longer exists (the
     * cook was undone meanwhile) the note is saved unlinked rather than lost; deleting the cook
     * later unlinks it too.
     *
     * @throws IllegalArgumentException if [text] is blank, or [mealId]'s meal exists but has no
     *   dish of [recipeId]
     */
    suspend fun add(recipeId: Long, text: String, mealId: Long? = null): NoteResult

    /**
     * Sets note [id]'s text to [text] (trimmed) with updated-at now. Its recipe, cook and
     * created-at are kept, so it keeps its place in the list. The same text again changes nothing.
     *
     * @throws IllegalArgumentException if [text] is blank
     */
    suspend fun update(id: Long, text: String): NoteResult

    /** Deletes note [id]; a note that's already gone is ignored. */
    suspend fun delete(id: Long)
}
