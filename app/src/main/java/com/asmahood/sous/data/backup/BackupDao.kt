package com.asmahood.sous.data.backup

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryDismissalEntity
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.data.db.entity.TagEntity

/**
 * Whole tables for an export, each in primary key order so the same data always writes the same
 * file. Every table but `ingredient_fts` (rebuilt on import). Read them inside one transaction for
 * a consistent snapshot. The inserts and deletes are for an import, which replaces every table.
 */
@Dao
interface BackupDao {
    @Query("SELECT * FROM category ORDER BY id")
    suspend fun category(): List<CategoryEntity>

    @Query("SELECT * FROM ingredient ORDER BY id")
    suspend fun ingredient(): List<IngredientEntity>

    @Query("SELECT * FROM ingredient_alias ORDER BY id")
    suspend fun ingredientAlias(): List<IngredientAliasEntity>

    @Query("SELECT * FROM ingredient_unit ORDER BY id")
    suspend fun ingredientUnit(): List<IngredientUnitEntity>

    @Query("SELECT * FROM ingredient_nutrition ORDER BY ingredient_id")
    suspend fun ingredientNutrition(): List<IngredientNutritionEntity>

    @Query("SELECT * FROM substitution ORDER BY id")
    suspend fun substitution(): List<SubstitutionEntity>

    @Query("SELECT * FROM substitution_part ORDER BY id")
    suspend fun substitutionPart(): List<SubstitutionPartEntity>

    @Query("SELECT * FROM recipe ORDER BY id")
    suspend fun recipe(): List<RecipeEntity>

    @Query("SELECT * FROM recipe_ingredient ORDER BY id")
    suspend fun recipeIngredient(): List<RecipeIngredientEntity>

    @Query("SELECT * FROM recipe_step ORDER BY id")
    suspend fun recipeStep(): List<RecipeStepEntity>

    @Query("SELECT * FROM cuisine ORDER BY id")
    suspend fun cuisine(): List<CuisineEntity>

    @Query("SELECT * FROM recipe_cuisine ORDER BY recipe_id, cuisine_id")
    suspend fun recipeCuisine(): List<RecipeCuisineEntity>

    @Query("SELECT * FROM tag ORDER BY id")
    suspend fun tag(): List<TagEntity>

    @Query("SELECT * FROM recipe_tag ORDER BY recipe_id, tag_id")
    suspend fun recipeTag(): List<RecipeTagEntity>

    @Query("SELECT * FROM recipe_suits ORDER BY recipe_id, protein")
    suspend fun recipeSuits(): List<RecipeSuitsEntity>

    @Query("SELECT * FROM cook_note ORDER BY id")
    suspend fun cookNote(): List<CookNoteEntity>

    @Query("SELECT * FROM inventory_item ORDER BY id")
    suspend fun inventoryItem(): List<InventoryItemEntity>

    @Query("SELECT * FROM inventory_event ORDER BY id")
    suspend fun inventoryEvent(): List<InventoryEventEntity>

    @Query("SELECT * FROM grocery_manual_item ORDER BY id")
    suspend fun groceryManualItem(): List<GroceryManualItemEntity>

    @Query("SELECT * FROM grocery_cart_entry ORDER BY id")
    suspend fun groceryCartEntry(): List<GroceryCartEntryEntity>

    @Query("SELECT * FROM grocery_dismissal ORDER BY ingredient_id")
    suspend fun groceryDismissal(): List<GroceryDismissalEntity>

    @Query("SELECT * FROM grocery_buy_original ORDER BY meal_id, ingredient_id")
    suspend fun groceryBuyOriginal(): List<GroceryBuyOriginalEntity>

    @Query("SELECT * FROM meal ORDER BY id")
    suspend fun meal(): List<MealEntity>

    @Query("SELECT * FROM meal_dish ORDER BY id")
    suspend fun mealDish(): List<MealDishEntity>

    @Query("SELECT * FROM plan_slot ORDER BY date, meal_type")
    suspend fun planSlot(): List<PlanSlotEntity>

    @Query("SELECT * FROM plan_slot_portions ORDER BY date, meal_type")
    suspend fun planSlotPortions(): List<PlanSlotPortionsEntity>

    @Query("SELECT * FROM meal_substitution ORDER BY meal_id, recipe_ingredient_id")
    suspend fun mealSubstitution(): List<MealSubstitutionEntity>

    // Import: replace every table (see RoomImporter). Run these inside one transaction.

    @Insert
    suspend fun insertCategory(rows: List<CategoryEntity>)

    @Insert
    suspend fun insertIngredient(rows: List<IngredientEntity>)

    @Insert
    suspend fun insertIngredientAlias(rows: List<IngredientAliasEntity>)

    @Insert
    suspend fun insertIngredientUnit(rows: List<IngredientUnitEntity>)

    @Insert
    suspend fun insertIngredientNutrition(rows: List<IngredientNutritionEntity>)

    @Insert
    suspend fun insertSubstitution(rows: List<SubstitutionEntity>)

    @Insert
    suspend fun insertSubstitutionPart(rows: List<SubstitutionPartEntity>)

    @Insert
    suspend fun insertRecipe(rows: List<RecipeEntity>)

    @Insert
    suspend fun insertRecipeIngredient(rows: List<RecipeIngredientEntity>)

    @Insert
    suspend fun insertRecipeStep(rows: List<RecipeStepEntity>)

    @Insert
    suspend fun insertCuisine(rows: List<CuisineEntity>)

    @Insert
    suspend fun insertRecipeCuisine(rows: List<RecipeCuisineEntity>)

    @Insert
    suspend fun insertTag(rows: List<TagEntity>)

    @Insert
    suspend fun insertRecipeTag(rows: List<RecipeTagEntity>)

    @Insert
    suspend fun insertRecipeSuits(rows: List<RecipeSuitsEntity>)

    @Insert
    suspend fun insertCookNote(rows: List<CookNoteEntity>)

    @Insert
    suspend fun insertInventoryItem(rows: List<InventoryItemEntity>)

    @Insert
    suspend fun insertInventoryEvent(rows: List<InventoryEventEntity>)

    @Insert
    suspend fun insertGroceryManualItem(rows: List<GroceryManualItemEntity>)

    @Insert
    suspend fun insertGroceryCartEntry(rows: List<GroceryCartEntryEntity>)

    @Insert
    suspend fun insertGroceryDismissal(rows: List<GroceryDismissalEntity>)

    @Insert
    suspend fun insertGroceryBuyOriginal(rows: List<GroceryBuyOriginalEntity>)

    @Insert
    suspend fun insertMeal(rows: List<MealEntity>)

    @Insert
    suspend fun insertMealDish(rows: List<MealDishEntity>)

    @Insert
    suspend fun insertPlanSlot(rows: List<PlanSlotEntity>)

    @Insert
    suspend fun insertPlanSlotPortions(rows: List<PlanSlotPortionsEntity>)

    @Insert
    suspend fun insertMealSubstitution(rows: List<MealSubstitutionEntity>)

    @Query("DELETE FROM category")
    suspend fun deleteCategory()

    @Query("DELETE FROM ingredient")
    suspend fun deleteIngredient()

    @Query("DELETE FROM ingredient_alias")
    suspend fun deleteIngredientAlias()

    @Query("DELETE FROM ingredient_unit")
    suspend fun deleteIngredientUnit()

    @Query("DELETE FROM ingredient_nutrition")
    suspend fun deleteIngredientNutrition()

    @Query("DELETE FROM substitution")
    suspend fun deleteSubstitution()

    @Query("DELETE FROM substitution_part")
    suspend fun deleteSubstitutionPart()

    @Query("DELETE FROM recipe")
    suspend fun deleteRecipe()

    @Query("DELETE FROM recipe_ingredient")
    suspend fun deleteRecipeIngredient()

    @Query("DELETE FROM recipe_step")
    suspend fun deleteRecipeStep()

    @Query("DELETE FROM cuisine")
    suspend fun deleteCuisine()

    @Query("DELETE FROM recipe_cuisine")
    suspend fun deleteRecipeCuisine()

    @Query("DELETE FROM tag")
    suspend fun deleteTag()

    @Query("DELETE FROM recipe_tag")
    suspend fun deleteRecipeTag()

    @Query("DELETE FROM recipe_suits")
    suspend fun deleteRecipeSuits()

    @Query("DELETE FROM cook_note")
    suspend fun deleteCookNote()

    @Query("DELETE FROM inventory_item")
    suspend fun deleteInventoryItem()

    @Query("DELETE FROM inventory_event")
    suspend fun deleteInventoryEvent()

    @Query("DELETE FROM grocery_manual_item")
    suspend fun deleteGroceryManualItem()

    @Query("DELETE FROM grocery_cart_entry")
    suspend fun deleteGroceryCartEntry()

    @Query("DELETE FROM grocery_dismissal")
    suspend fun deleteGroceryDismissal()

    @Query("DELETE FROM grocery_buy_original")
    suspend fun deleteGroceryBuyOriginal()

    @Query("DELETE FROM meal")
    suspend fun deleteMeal()

    @Query("DELETE FROM meal_dish")
    suspend fun deleteMealDish()

    @Query("DELETE FROM plan_slot")
    suspend fun deletePlanSlot()

    @Query("DELETE FROM plan_slot_portions")
    suspend fun deletePlanSlotPortions()

    @Query("DELETE FROM meal_substitution")
    suspend fun deleteMealSubstitution()
}
