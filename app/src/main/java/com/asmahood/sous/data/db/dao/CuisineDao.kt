package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CuisineDao {
    @Query("SELECT * FROM cuisine ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<CuisineEntity>>

    @Query("SELECT * FROM cuisine")
    suspend fun getAll(): List<CuisineEntity>

    @Query("SELECT * FROM cuisine WHERE id = :id")
    suspend fun getById(id: Long): CuisineEntity?

    @Insert
    suspend fun insert(cuisine: CuisineEntity): Long

    @Insert
    suspend fun insertAll(cuisines: List<CuisineEntity>): List<Long>

    @Query("UPDATE cuisine SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    /** Also removes it from every recipe (the link cascades). */
    @Query("DELETE FROM cuisine WHERE id = :id")
    suspend fun delete(id: Long)

    @Query(
        """
        SELECT c.* FROM cuisine c JOIN recipe_cuisine rc ON rc.cuisine_id = c.id
        WHERE rc.recipe_id = :recipeId
        ORDER BY c.name COLLATE NOCASE
        """,
    )
    fun observeForRecipe(recipeId: Long): Flow<List<CuisineEntity>>

    @Query("SELECT COUNT(*) FROM recipe_cuisine WHERE cuisine_id = :cuisineId")
    suspend fun countRecipes(cuisineId: Long): Int

    @Query("DELETE FROM recipe_cuisine WHERE recipe_id = :recipeId")
    suspend fun clearRecipe(recipeId: Long)

    @Insert
    suspend fun insertRecipeLinks(links: List<RecipeCuisineEntity>)

    /** Gives every recipe with cuisine [fromId] cuisine [intoId] too; recipes that have both keep one link. */
    @Query(
        """
        INSERT OR IGNORE INTO recipe_cuisine (recipe_id, cuisine_id)
        SELECT recipe_id, :intoId FROM recipe_cuisine WHERE cuisine_id = :fromId
        """,
    )
    suspend fun copyRecipeLinks(fromId: Long, intoId: Long)
}
