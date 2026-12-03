package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity

/** A catalog ingredient's id and name, as a recipe line links it. */
data class LinkedIngredient(val id: Long, val name: String)

@Dao
interface RecipeDao {
    /** The ingredients among [ids] that exist. */
    @Query("SELECT id, name FROM ingredient WHERE id IN (:ids)")
    suspend fun getLinkedIngredients(ids: Collection<Long>): List<LinkedIngredient>

    @Query("SELECT * FROM recipe WHERE id = :id")
    suspend fun getById(id: Long): RecipeEntity?

    @Query("SELECT * FROM recipe_ingredient WHERE recipe_id = :recipeId ORDER BY position")
    suspend fun getIngredients(recipeId: Long): List<RecipeIngredientEntity>

    @Query("SELECT * FROM recipe_step WHERE recipe_id = :recipeId ORDER BY position")
    suspend fun getSteps(recipeId: Long): List<RecipeStepEntity>

    @Insert
    suspend fun insert(recipe: RecipeEntity): Long

    @Insert
    suspend fun insertIngredients(lines: List<RecipeIngredientEntity>): List<Long>

    @Insert
    suspend fun insertSteps(steps: List<RecipeStepEntity>): List<Long>
}
