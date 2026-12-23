package com.asmahood.sous.data.db.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.relation.RecipeExtrasRow
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.SlotKind
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** A catalog ingredient's id and name, as a recipe line links it. */
data class LinkedIngredient(val id: Long, val name: String)

/** A recipe's dish in a planned meal. */
data class PlannedDish(
    @ColumnInfo(name = "dish_id") val dishId: Long,
    @ColumnInfo(name = "meal_id") val mealId: Long,
    val role: DishRole,
)

@Dao
interface RecipeDao {
    /** The ingredients among [ids] that exist. */
    @Query("SELECT id, name FROM ingredient WHERE id IN (:ids)")
    suspend fun getLinkedIngredients(ids: Collection<Long>): List<LinkedIngredient>

    /** Every recipe, by name ignoring case; equal names in the order they were created. */
    @Query("SELECT id, name, type FROM recipe ORDER BY name COLLATE NOCASE, id")
    fun observeSummaries(): Flow<List<RecipeSummary>>

    /** The recipes with [status], by name ignoring case; equal names in the order they were created (#387). */
    @Query("SELECT id, name, type FROM recipe WHERE library_status = :status ORDER BY name COLLATE NOCASE, id")
    fun observeSummariesWithStatus(status: LibraryStatus): Flow<List<RecipeSummary>>

    /**
     * The AI trials (#390) with nothing to keep: saved before [cutoff], never used by a cooked meal,
     * and not used by a meal that isn't cooked made since [cutoff] or planned on [cutoffDate] or later.
     */
    @Query(
        """
        SELECT r.id FROM recipe r
        WHERE r.library_status = 'TRIAL' AND r.created_at < :cutoff
        AND NOT EXISTS (
            SELECT 1 FROM meal_dish d JOIN meal m ON m.id = d.meal_id
            WHERE d.recipe_id = r.id AND (
                m.status = 'COOKED' OR m.created_at >= :cutoff
                OR EXISTS (SELECT 1 FROM plan_slot s WHERE s.meal_id = m.id AND s.date >= :cutoffDate)
            )
        )
        ORDER BY r.id
        """,
    )
    suspend fun getStaleTrialIds(cutoff: Instant, cutoffDate: LocalDate): List<Long>

    /** Moves recipe [id] to [status]; the number of rows changed (0 or 1). */
    @Query("UPDATE recipe SET library_status = :status, updated_at = :now WHERE id = :id")
    suspend fun setLibraryStatus(id: Long, status: LibraryStatus, now: Instant): Int

    /** Every photo path a recipe stores. */
    /** The oldest recipe whose stored source URL is exactly [url]; the caller normalises it. */
    @Query("SELECT id, name, type FROM recipe WHERE source_url = :url ORDER BY id LIMIT 1")
    suspend fun findBySourceUrl(url: String): RecipeSummary?

    @Query("SELECT photo_path FROM recipe WHERE photo_path IS NOT NULL")
    suspend fun getPhotoPaths(): List<String>

    @Query("SELECT * FROM recipe WHERE id = :id")
    suspend fun getById(id: Long): RecipeEntity?

    @Query("SELECT * FROM recipe_ingredient WHERE recipe_id = :recipeId ORDER BY position")
    suspend fun getIngredients(recipeId: Long): List<RecipeIngredientEntity>

    @Query("SELECT * FROM recipe_step WHERE recipe_id = :recipeId ORDER BY position")
    suspend fun getSteps(recipeId: Long): List<RecipeStepEntity>

    @Query("SELECT * FROM recipe_suits WHERE recipe_id = :recipeId")
    suspend fun getSuits(recipeId: Long): List<RecipeSuitsEntity>

    /** Every recipe's suits (#388); re-emits whenever they change. */
    @Query("SELECT * FROM recipe_suits")
    fun observeAllSuits(): Flow<List<RecipeSuitsEntity>>

    /** Recipe [id] with its steps, suits and cook notes; null while it doesn't exist. */
    @Transaction
    @Query("SELECT * FROM recipe WHERE id = :id")
    fun observeExtras(id: Long): Flow<RecipeExtrasRow?>

    @Insert
    suspend fun insert(recipe: RecipeEntity): Long

    @Insert
    suspend fun insertIngredients(lines: List<RecipeIngredientEntity>): List<Long>

    @Insert
    suspend fun insertSteps(steps: List<RecipeStepEntity>): List<Long>

    @Insert
    suspend fun insertSuits(suits: List<RecipeSuitsEntity>)

    @Update
    suspend fun update(recipe: RecipeEntity)

    @Update
    suspend fun updateIngredients(lines: List<RecipeIngredientEntity>)

    /** Deletes the recipe's lines except [keep]. */
    @Query("DELETE FROM recipe_ingredient WHERE recipe_id = :recipeId AND id NOT IN (:keep)")
    suspend fun deleteIngredientsExcept(recipeId: Long, keep: Collection<Long>)

    @Query("DELETE FROM recipe_step WHERE recipe_id = :recipeId")
    suspend fun deleteSteps(recipeId: Long)

    @Query("DELETE FROM recipe_suits WHERE recipe_id = :recipeId")
    suspend fun deleteSuits(recipeId: Long)

    /** Deletes the recipe; its lines, steps and links cascade and its dishes keep their name. */
    @Query("DELETE FROM recipe WHERE id = :id")
    suspend fun delete(id: Long): Int

    /**
     * The recipe's dishes in meals still [planned] whose [cook] slot is on or after [today].
     * Callers pass [MealStatus.PLANNED] and [SlotKind.COOK].
     */
    @Query(
        """
        SELECT md.id AS dish_id, md.meal_id AS meal_id, md.role AS role
        FROM meal_dish md JOIN meal m ON m.id = md.meal_id
        WHERE md.recipe_id = :recipeId AND m.status = :planned
          AND EXISTS (
            SELECT 1 FROM plan_slot ps
            WHERE ps.meal_id = m.id AND ps.kind = :cook AND ps.date >= :today
          )
        """,
    )
    suspend fun getUpcomingDishes(
        recipeId: Long,
        today: LocalDate,
        planned: MealStatus,
        cook: SlotKind,
    ): List<PlannedDish>

    /** The days on or after [today] that have a slot for one of [mealIds]. */
    @Query("SELECT DISTINCT date FROM plan_slot WHERE meal_id IN (:mealIds) AND date >= :today ORDER BY date")
    suspend fun getSlotDays(mealIds: Collection<Long>, today: LocalDate): List<LocalDate>

    /** Deletes meals; their dishes and plan slots cascade. */
    @Query("DELETE FROM meal WHERE id IN (:ids)")
    suspend fun deleteMeals(ids: Collection<Long>)

    @Query("DELETE FROM meal_dish WHERE id IN (:ids)")
    suspend fun deleteDishes(ids: Collection<Long>)

    /** Deletes those of [ids] that have no dishes left. */
    @Query("DELETE FROM meal WHERE id IN (:ids) AND NOT EXISTS (SELECT 1 FROM meal_dish WHERE meal_id = meal.id)")
    suspend fun deleteMealsWithoutDishes(ids: Collection<Long>)

    /** Copies [name] onto the recipe's dishes in meals still [planned]; cooked meals keep theirs. */
    @Query(
        """
        UPDATE meal_dish SET recipe_name = :name
        WHERE recipe_id = :recipeId AND meal_id IN (SELECT id FROM meal WHERE status = :planned)
        """,
    )
    suspend fun renamePlannedDishes(recipeId: Long, name: String, planned: MealStatus)
}
