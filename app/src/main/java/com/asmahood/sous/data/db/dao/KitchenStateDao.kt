package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import java.time.LocalDate

/** Every row the engine's kitchen snapshot is built from, read together. */
data class KitchenRows(
    val ingredients: List<IngredientEntity>,
    val ingredientUnits: List<IngredientUnitEntity>,
    val inventory: List<InventoryItemEntity>,
    val recipes: List<RecipeEntity>,
    val recipeIngredients: List<RecipeIngredientEntity>,
    val recipeCuisines: List<RecipeCuisineEntity>,
    val meals: List<MealEntity>,
    val mealDishes: List<MealDishEntity>,
    val planSlots: List<PlanSlotEntity>,
)

/**
 * Reads for the kitchen state (#151). Meals are every cooked one (the engine
 * derives recipe history from them) plus every planned meal on the plan; plan
 * slots are those from today on plus every cook slot, which dates the cooked
 * meals. Past leftover or skip slots aren't read. A planned meal whose cook
 * slot has passed (a missed meal, #40 AC4) is read so Mark as cooked can find
 * it, but reserves nothing: the engine plans only meals cooked from today on.
 */
@Dao
abstract class KitchenStateDao {

    /** All of [KitchenRows] in one transaction, so no table is read mid-write of another. */
    @Transaction
    open suspend fun load(today: LocalDate): KitchenRows = KitchenRows(
        ingredients = ingredients(),
        ingredientUnits = ingredientUnits(),
        inventory = inventory(),
        recipes = recipes(),
        recipeIngredients = recipeIngredients(),
        recipeCuisines = recipeCuisines(),
        meals = meals(),
        mealDishes = mealDishes(),
        planSlots = planSlots(today),
    )

    @Query("SELECT * FROM ingredient ORDER BY id")
    protected abstract suspend fun ingredients(): List<IngredientEntity>

    @Query("SELECT * FROM ingredient_unit ORDER BY id")
    protected abstract suspend fun ingredientUnits(): List<IngredientUnitEntity>

    @Query("SELECT * FROM inventory_item ORDER BY id")
    protected abstract suspend fun inventory(): List<InventoryItemEntity>

    @Query("SELECT * FROM recipe ORDER BY id")
    protected abstract suspend fun recipes(): List<RecipeEntity>

    @Query("SELECT * FROM recipe_ingredient ORDER BY recipe_id, position, id")
    protected abstract suspend fun recipeIngredients(): List<RecipeIngredientEntity>

    @Query("SELECT * FROM recipe_cuisine ORDER BY recipe_id, cuisine_id")
    protected abstract suspend fun recipeCuisines(): List<RecipeCuisineEntity>

    @Query("SELECT * FROM meal WHERE $SNAPSHOT_MEAL ORDER BY id")
    protected abstract suspend fun meals(): List<MealEntity>

    @Query("SELECT * FROM meal_dish WHERE meal_id IN (SELECT id FROM meal WHERE $SNAPSHOT_MEAL) ORDER BY id")
    protected abstract suspend fun mealDishes(): List<MealDishEntity>

    @Query(
        """
        SELECT * FROM plan_slot
        WHERE date >= :today
           OR kind = 'COOK'
        ORDER BY date, meal_type
        """,
    )
    protected abstract suspend fun planSlots(today: LocalDate): List<PlanSlotEntity>

    companion object {
        /** The tables [load] reads: a write to any of them changes the kitchen state. */
        val TABLES = arrayOf(
            "ingredient",
            "ingredient_unit",
            "inventory_item",
            "recipe",
            "recipe_ingredient",
            "recipe_cuisine",
            "meal",
            "meal_dish",
            "plan_slot",
        )

        /** A meal the snapshot needs: cooked, or planned with a cook slot (missed ones too). */
        private const val SNAPSHOT_MEAL =
            "status = 'COOKED' OR (status = 'PLANNED' AND id IN (SELECT meal_id FROM plan_slot WHERE kind = 'COOK'))"
    }
}
