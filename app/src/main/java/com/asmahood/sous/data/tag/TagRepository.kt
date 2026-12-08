package com.asmahood.sous.data.tag

import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Tag
import kotlinx.coroutines.flow.Flow

sealed interface RenameResult<out T> {
    data object Renamed : RenameResult<Nothing>

    /** Another one already has the name (ignoring case); nothing changed. Merge into [existing] if the user agrees. */
    data class NameTaken<T>(val existing: T) : RenameResult<T>

    data object NotFound : RenameResult<Nothing>

    /** Seeded cuisines can't be renamed. Never returned for tags. */
    data object Seeded : RenameResult<Nothing>
}

sealed interface MergeResult {
    data object Merged : MergeResult

    /** One of the two doesn't exist; nothing changed. */
    data object NotFound : MergeResult

    /** The cuisine to merge away is seeded; nothing changed. Never returned for tags. */
    data object Seeded : MergeResult
}

sealed interface DeleteResult {
    data object Deleted : DeleteResult

    data object NotFound : DeleteResult

    /** Seeded cuisines can't be deleted. Never returned for tags. */
    data object Seeded : DeleteResult
}

/**
 * Cuisines (a seeded list plus the user's own) and free-form tags, and which recipes have them.
 *
 * Names are trimmed and runs of whitespace become one space; a blank name throws
 * [IllegalArgumentException]. Two cuisines, or two tags, never have the same name ignoring case:
 * adding or assigning a name that exists reuses the existing one, keeping its spelling.
 */
interface TagRepository {

    /** Every cuisine, seeded and custom, by name. */
    fun observeCuisines(): Flow<List<Cuisine>>

    /** Returns the id of the cuisine named [name] ignoring case, adding a custom one if there's none. */
    suspend fun addCuisine(name: String): Long

    /** Renames a custom cuisine; the change shows on every recipe that has it. */
    suspend fun renameCuisine(id: Long, name: String): RenameResult<Cuisine>

    /**
     * Moves every recipe with custom cuisine [fromId] to cuisine [intoId] (seeded or custom), then
     * deletes [fromId]. Throws [IllegalArgumentException] if the two ids are the same.
     */
    suspend fun mergeCuisine(fromId: Long, intoId: Long): MergeResult

    /** Deletes a custom cuisine and removes it from every recipe; the recipes stay. */
    suspend fun deleteCuisine(id: Long): DeleteResult

    /** How many recipes have the cuisine. */
    suspend fun countRecipesWithCuisine(id: Long): Int

    /** The recipe's cuisines, by name. */
    fun observeRecipeCuisines(recipeId: Long): Flow<List<Cuisine>>

    /**
     * Replaces the recipe's cuisines with [cuisineIds] (empty clears them). An unknown recipe or
     * cuisine id throws the database's foreign-key constraint exception and changes nothing.
     */
    suspend fun setRecipeCuisines(recipeId: Long, cuisineIds: Set<Long>)

    /** Tags at least one recipe uses, by name. */
    fun observeTags(): Flow<List<Tag>>

    /**
     * Autocomplete: up to [limit] tags in use whose name contains [query] ignoring case. Names that
     * start with it come first, then the tags more recipes use, then by name. A blank query gives
     * the most used tags.
     */
    fun suggestTags(query: String, limit: Int = 10): Flow<List<Tag>>

    /** Every recipe that has tags, by id, with the ids of its tags. */
    fun observeRecipeTagIds(): Flow<Map<Long, Set<Long>>>

    /** The recipe's tags, by name. */
    fun observeRecipeTags(recipeId: Long): Flow<List<Tag>>

    /**
     * Replaces the recipe's tags with [names] (empty clears them). Blank names are dropped and
     * repeats (ignoring case) kept once; each name reuses the tag that has it or creates one. Tags
     * no recipe uses any more are deleted. An unknown recipe id throws the database's foreign-key
     * constraint exception and changes nothing.
     */
    suspend fun setRecipeTags(recipeId: Long, names: List<String>)

    /** Renames a tag; the change shows on every recipe that has it. */
    suspend fun renameTag(id: Long, name: String): RenameResult<Tag>

    /**
     * Moves every recipe with tag [fromId] to tag [intoId], then deletes [fromId]. Throws
     * [IllegalArgumentException] if the two ids are the same.
     */
    suspend fun mergeTag(fromId: Long, intoId: Long): MergeResult

    /** Deletes a tag and removes it from every recipe; the recipes stay. */
    suspend fun deleteTag(id: Long): DeleteResult

    /** How many recipes have the tag. */
    suspend fun countRecipesWithTag(id: Long): Int
}
