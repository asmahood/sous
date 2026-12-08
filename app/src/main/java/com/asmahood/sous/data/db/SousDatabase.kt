package com.asmahood.sous.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.asmahood.sous.data.setup.UserDataDao
import com.asmahood.sous.data.db.dao.CategoryDao
import com.asmahood.sous.data.db.dao.CuisineDao
import com.asmahood.sous.data.db.dao.IngredientAliasDao
import com.asmahood.sous.data.db.dao.IngredientDao
import com.asmahood.sous.data.db.dao.IngredientNutritionDao
import com.asmahood.sous.data.db.dao.IngredientSearchDao
import com.asmahood.sous.data.db.dao.IngredientUnitDao
import com.asmahood.sous.data.db.dao.IngredientUsageDao
import com.asmahood.sous.data.db.dao.InventoryEventDao
import com.asmahood.sous.data.db.dao.InventoryItemDao
import com.asmahood.sous.data.db.dao.KitchenStateDao
import com.asmahood.sous.data.db.dao.RecipeDao
import com.asmahood.sous.data.db.dao.TagDao
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryDismissalEntity
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientFtsEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.data.db.entity.TagEntity
import com.asmahood.sous.data.seed.SeedMergeDao

/**
 * The app's database. Holds every table through 1.2 so later releases need no
 * migration for them. Reservations, availability and grocery shortfalls are
 * calculated, never stored.
 */
@Database(
    entities = [
        // Catalog
        CategoryEntity::class,
        IngredientEntity::class,
        IngredientAliasEntity::class,
        IngredientUnitEntity::class,
        IngredientNutritionEntity::class,
        IngredientFtsEntity::class,
        SubstitutionEntity::class,
        SubstitutionPartEntity::class,
        // Recipes
        RecipeEntity::class,
        RecipeIngredientEntity::class,
        RecipeStepEntity::class,
        CuisineEntity::class,
        RecipeCuisineEntity::class,
        TagEntity::class,
        RecipeTagEntity::class,
        RecipeSuitsEntity::class,
        CookNoteEntity::class,
        // Inventory
        InventoryItemEntity::class,
        InventoryEventEntity::class,
        // Grocery
        GroceryManualItemEntity::class,
        GroceryCartEntryEntity::class,
        GroceryDismissalEntity::class,
        // Planning & cooking
        MealEntity::class,
        MealDishEntity::class,
        PlanSlotEntity::class,
        MealSubstitutionEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class SousDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun ingredientDao(): IngredientDao
    abstract fun ingredientAliasDao(): IngredientAliasDao
    abstract fun ingredientUnitDao(): IngredientUnitDao
    abstract fun ingredientNutritionDao(): IngredientNutritionDao
    abstract fun ingredientSearchDao(): IngredientSearchDao
    abstract fun ingredientUsageDao(): IngredientUsageDao
    abstract fun cuisineDao(): CuisineDao
    abstract fun tagDao(): TagDao
    abstract fun recipeDao(): RecipeDao
    abstract fun inventoryItemDao(): InventoryItemDao
    abstract fun inventoryEventDao(): InventoryEventDao
    abstract fun kitchenStateDao(): KitchenStateDao
    abstract fun seedMergeDao(): SeedMergeDao
    abstract fun userDataDao(): UserDataDao

    companion object {
        const val NAME = "sous.db"
    }
}
