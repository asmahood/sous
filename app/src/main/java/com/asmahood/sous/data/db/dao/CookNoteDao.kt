package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asmahood.sous.data.db.entity.CookNoteEntity

/** Adding, editing and deleting a recipe's cook notes (#247). Notes are read with the recipe. */
@Dao
interface CookNoteDao {
    @Insert
    suspend fun insert(note: CookNoteEntity): Long

    @Update
    suspend fun update(note: CookNoteEntity)

    @Query("DELETE FROM cook_note WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("SELECT * FROM cook_note WHERE id = :id")
    suspend fun getById(id: Long): CookNoteEntity?

    @Query("SELECT EXISTS (SELECT 1 FROM recipe WHERE id = :recipeId)")
    suspend fun recipeExists(recipeId: Long): Boolean

    @Query("SELECT EXISTS (SELECT 1 FROM meal WHERE id = :mealId)")
    suspend fun mealExists(mealId: Long): Boolean

    @Query("SELECT EXISTS (SELECT 1 FROM meal_dish WHERE meal_id = :mealId AND recipe_id = :recipeId)")
    suspend fun mealHasRecipe(mealId: Long, recipeId: Long): Boolean
}
