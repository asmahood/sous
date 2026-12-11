package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import java.time.LocalDate

/** Every row the engine's kitchen snapshot is built from, read together. */
data class KitchenRows(
    val ingredients: List<IngredientEntity>,
    val ingredientUnits: List<IngredientUnitEntity>,
    val inventory: List<InventoryItemEntity>,
    val recipes: List<RecipeEntity>,
    val recipeIngredients: List<RecipeIngredientEntity>,
    val recipeCuisines: List<RecipeCuisineEntity>,
    /** The proteins each rub or marinade suits. */
    val recipeSuits: List<RecipeSuitsEntity>,
    val meals: List<MealEntity>,
    val mealDishes: List<MealDishEntity>,
    val planSlots: List<PlanSlotEntity>,
    /** Visible substitutions; hidden ones are left out. */
    val substitutions: List<SubstitutionEntity>,
    /** The parts of [substitutions]. */
    val substitutionParts: List<SubstitutionPartEntity>,
    /** The substitution chosen for a recipe line, for the meals in [meals]. */
    val mealSubstitutions: List<MealSubstitutionEntity>,
    /** "Buy the original instead" choices: needs no substitute may cover. */
    val buyOriginal: List<GroceryBuyOriginalEntity>,
    /** Portions overrides of slots from today on that are still empty. */
    val slotPortions: List<PlanSlotPortionsEntity> = emptyList(),
    /** Nutrition per 100 g of the ingredients that have it. */
    val ingredientNutrition: List<IngredientNutritionEntity> = emptyList(),
)

/**
 * Reads for the kitchen state (#151). Meals are every cooked one (the engine
 * derives recipe history from them) plus every planned meal on the plan; plan
 * slots are those from today on plus every cook slot, which dates the cooked
 * meals. Past leftover or skip slots aren't read. A planned meal whose cook
 * slot has passed (a missed meal, #40 AC4) is read so Mark as cooked can find
 * it, but reserves nothing: the engine plans only meals cooked from today on.
 *
 * Substitutions are the visible ones with their parts (hidden ones never cover
 * a line), meal substitutions are those of the meals read, and every "buy the
 * original instead" choice is read so the plan simulation can honour it.
 *
 * Slot portions overrides are those of empty slots from today on: a filled slot's portions are on
 * its plan slot row.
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
        recipeSuits = recipeSuits(),
        meals = meals(),
        mealDishes = mealDishes(),
        planSlots = planSlots(today),
        substitutions = substitutions(),
        substitutionParts = substitutionParts(),
        mealSubstitutions = mealSubstitutions(),
        buyOriginal = buyOriginal(),
        slotPortions = slotPortions(today),
        ingredientNutrition = ingredientNutrition(),
    )

    @Query("SELECT * FROM ingredient ORDER BY id")
    protected abstract suspend fun ingredients(): List<IngredientEntity>

    @Query("SELECT * FROM ingredient_unit ORDER BY id")
    protected abstract suspend fun ingredientUnits(): List<IngredientUnitEntity>

    @Query("SELECT * FROM ingredient_nutrition ORDER BY ingredient_id")
    protected abstract suspend fun ingredientNutrition(): List<IngredientNutritionEntity>

    @Query("SELECT * FROM inventory_item ORDER BY id")
    protected abstract suspend fun inventory(): List<InventoryItemEntity>

    @Query("SELECT * FROM recipe ORDER BY id")
    protected abstract suspend fun recipes(): List<RecipeEntity>

    @Query("SELECT * FROM recipe_ingredient ORDER BY recipe_id, position, id")
    protected abstract suspend fun recipeIngredients(): List<RecipeIngredientEntity>

    @Query("SELECT * FROM recipe_cuisine ORDER BY recipe_id, cuisine_id")
    protected abstract suspend fun recipeCuisines(): List<RecipeCuisineEntity>

    @Query("SELECT * FROM recipe_suits ORDER BY recipe_id, protein")
    protected abstract suspend fun recipeSuits(): List<RecipeSuitsEntity>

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

    @Query("SELECT * FROM substitution WHERE hidden = 0 ORDER BY id")
    protected abstract suspend fun substitutions(): List<SubstitutionEntity>

    @Query(
        "SELECT * FROM substitution_part WHERE substitution_id IN (SELECT id FROM substitution WHERE hidden = 0) ORDER BY id",
    )
    protected abstract suspend fun substitutionParts(): List<SubstitutionPartEntity>

    @Query(
        """
        SELECT * FROM meal_substitution
        WHERE meal_id IN (SELECT id FROM meal WHERE $SNAPSHOT_MEAL)
        ORDER BY meal_id, recipe_ingredient_id
        """,
    )
    protected abstract suspend fun mealSubstitutions(): List<MealSubstitutionEntity>

    @Query("SELECT * FROM grocery_buy_original ORDER BY meal_id, ingredient_id")
    protected abstract suspend fun buyOriginal(): List<GroceryBuyOriginalEntity>

    @Query(
        """
        SELECT * FROM plan_slot_portions
        WHERE date >= :today
          AND NOT EXISTS (
              SELECT 1 FROM plan_slot
              WHERE plan_slot.date = plan_slot_portions.date AND plan_slot.meal_type = plan_slot_portions.meal_type
          )
        ORDER BY date, meal_type
        """,
    )
    protected abstract suspend fun slotPortions(today: LocalDate): List<PlanSlotPortionsEntity>

    companion object {
        /** The tables [load] reads: a write to any of them changes the kitchen state. */
        val TABLES = arrayOf(
            "ingredient",
            "ingredient_unit",
            "ingredient_nutrition",
            "inventory_item",
            "recipe",
            "recipe_ingredient",
            "recipe_cuisine",
            "recipe_suits",
            "meal",
            "meal_dish",
            "plan_slot",
            "substitution",
            "substitution_part",
            "meal_substitution",
            "grocery_buy_original",
            "plan_slot_portions",
        )

        /** A meal the snapshot needs: cooked, or planned with a cook slot (missed ones too). */
        private const val SNAPSHOT_MEAL =
            "status = 'COOKED' OR (status = 'PLANNED' AND id IN (SELECT meal_id FROM plan_slot WHERE kind = 'COOK'))"
    }
}
