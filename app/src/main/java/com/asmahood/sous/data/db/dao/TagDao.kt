package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.TagEntity
import kotlinx.coroutines.flow.Flow

/** A tag and how many recipes have it. */
data class TagUse(@Embedded val tag: TagEntity, val uses: Int)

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

    /** Tags in use, each with how many recipes have it. */
    @Query("SELECT t.*, COUNT(*) AS uses FROM tag t JOIN recipe_tag rt ON rt.tag_id = t.id GROUP BY t.id")
    fun observeUses(): Flow<List<TagUse>>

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

    /** Every recipe-to-tag link. */
    @Query("SELECT * FROM recipe_tag")
    fun observeRecipeLinks(): Flow<List<RecipeTagEntity>>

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
