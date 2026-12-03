package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.TagEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TagDao {
    /** Tags at least one recipe uses. */
    @Query(
        """
        SELECT * FROM tag WHERE EXISTS (SELECT 1 FROM recipe_tag WHERE tag_id = tag.id)
        ORDER BY name COLLATE NOCASE
        """,
    )
    fun observeInUse(): Flow<List<TagEntity>>

    /**
     * Tags in use whose name matches [pattern] (a LIKE pattern escaped with `\`): those matching
     * [prefixPattern] first, then the most used, then by name.
     */
    @Query(
        """
        SELECT t.* FROM tag t JOIN recipe_tag rt ON rt.tag_id = t.id
        WHERE t.name LIKE :pattern ESCAPE '\'
        GROUP BY t.id
        ORDER BY (t.name LIKE :prefixPattern ESCAPE '\') DESC, COUNT(*) DESC, t.name COLLATE NOCASE
        LIMIT :limit
        """,
    )
    fun search(pattern: String, prefixPattern: String, limit: Int): Flow<List<TagEntity>>

    @Query("SELECT * FROM tag")
    suspend fun getAll(): List<TagEntity>

    @Query("SELECT * FROM tag WHERE id = :id")
    suspend fun getById(id: Long): TagEntity?

    @Insert
    suspend fun insert(tag: TagEntity): Long

    @Query("UPDATE tag SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    /** Also removes it from every recipe (the link cascades). Returns the rows deleted. */
    @Query("DELETE FROM tag WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("DELETE FROM tag WHERE NOT EXISTS (SELECT 1 FROM recipe_tag WHERE tag_id = tag.id)")
    suspend fun deleteUnused()

    @Query(
        """
        SELECT t.* FROM tag t JOIN recipe_tag rt ON rt.tag_id = t.id
        WHERE rt.recipe_id = :recipeId
        ORDER BY t.name COLLATE NOCASE
        """,
    )
    fun observeForRecipe(recipeId: Long): Flow<List<TagEntity>>

    @Query("SELECT COUNT(*) FROM recipe_tag WHERE tag_id = :tagId")
    suspend fun countRecipes(tagId: Long): Int

    @Query("DELETE FROM recipe_tag WHERE recipe_id = :recipeId")
    suspend fun clearRecipe(recipeId: Long)

    @Insert
    suspend fun insertRecipeLinks(links: List<RecipeTagEntity>)

    /** Gives every recipe with tag [fromId] tag [intoId] too; recipes that have both keep one link. */
    @Query(
        """
        INSERT OR IGNORE INTO recipe_tag (recipe_id, tag_id)
        SELECT recipe_id, :intoId FROM recipe_tag WHERE tag_id = :fromId
        """,
    )
    suspend fun copyRecipeLinks(fromId: Long, intoId: Long)
}
