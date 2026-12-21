package com.asmahood.sous.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.room.TypeConverters
import com.asmahood.sous.data.backup.BackupDao
import com.asmahood.sous.data.setup.UserDataDao
import com.asmahood.sous.data.db.dao.CategoryDao
import com.asmahood.sous.data.db.dao.CookDao
import com.asmahood.sous.data.db.dao.CookNoteDao
import com.asmahood.sous.data.db.dao.CuisineDao
import com.asmahood.sous.data.db.dao.GroceryDao
import com.asmahood.sous.data.db.dao.IngredientAliasDao
import com.asmahood.sous.data.db.dao.IngredientDao
import com.asmahood.sous.data.db.dao.IngredientNutritionDao
import com.asmahood.sous.data.db.dao.IngredientSearchDao
import com.asmahood.sous.data.db.dao.IngredientUnitDao
import com.asmahood.sous.data.db.dao.IngredientUsageDao
import com.asmahood.sous.data.db.dao.InventoryEventDao
import com.asmahood.sous.data.db.dao.InventoryItemDao
import com.asmahood.sous.data.db.dao.KitchenStateDao
import com.asmahood.sous.data.db.dao.MealSubstitutionDao
import com.asmahood.sous.data.db.dao.PlanDao
import com.asmahood.sous.data.db.dao.RatingDao
import com.asmahood.sous.data.db.dao.RecipeDao
import com.asmahood.sous.data.db.dao.StatsDao
import com.asmahood.sous.data.db.dao.TagDao
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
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
import com.asmahood.sous.data.db.migration.ALL_MIGRATIONS
import com.asmahood.sous.data.seed.SeedMergeDao
import com.asmahood.sous.data.substitution.SubstitutionDao

/**
 * The app's database. Holds every table through 1.2 so later releases need no
 * migration for them. Reservations, availability and grocery shortfalls are
 * calculated, never stored.
 *
 * ## Changing the schema
 *
 * The app runs on a real phone with real data, so a schema change must never lose it. Room has no
 * destructive fallback here: opening a database whose version has no migration path (up or down)
 * throws `IllegalStateException` and leaves the file untouched. For every change to an entity:
 *
 * 1. Bump [VERSION] below by exactly one, to N+1.
 * 2. Write `MIGRATION_N_N+1` in `migration/Migrations.kt` and append it to `ALL_MIGRATIONS`.
 * 3. Commit the exported `app/schemas/com.asmahood.sous.data.db.SousDatabase/N+1.json` (Room writes
 *    it on build; the migration tests read it from the debug assets).
 * 4. Add a case to `MigrationTest` that fills version N with data and checks it survives.
 *    `MigrationCoverageTest` already fails if a step is missing or doesn't produce the exported
 *    schema.
 *
 * Never add `fallbackToDestructiveMigration*` (not even on downgrade: an older debug build
 * installed over a newer one would wipe the data), and never edit a migration or schema JSON that
 * has shipped. Fix mistakes with a new version instead. Always open the database through [build].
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
        GroceryBuyOriginalEntity::class,
        // Planning & cooking
        MealEntity::class,
        MealDishEntity::class,
        PlanSlotEntity::class,
        PlanSlotPortionsEntity::class,
        MealSubstitutionEntity::class,
    ],
    version = SousDatabase.VERSION,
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
    abstract fun groceryDao(): GroceryDao
    abstract fun cookDao(): CookDao
    abstract fun planDao(): PlanDao
    abstract fun ratingDao(): RatingDao
    abstract fun cookNoteDao(): CookNoteDao
    abstract fun seedMergeDao(): SeedMergeDao
    abstract fun userDataDao(): UserDataDao
    abstract fun substitutionDao(): SubstitutionDao
    abstract fun mealSubstitutionDao(): MealSubstitutionDao
    abstract fun statsDao(): StatsDao
    abstract fun backupDao(): BackupDao

    companion object {
        const val NAME = "sous.db"

        /** The schema version; see "Changing the schema" above. */
        const val VERSION = 6

        /**
         * The app's database, as the app opens it: [migrations] and no destructive fallback, so a
         * missing migration fails loudly instead of wiping data. Tests pass their own [name] or
         * [migrations].
         */
        fun build(
            context: Context,
            name: String = NAME,
            migrations: Array<Migration> = ALL_MIGRATIONS,
        ): SousDatabase =
            Room.databaseBuilder(context, SousDatabase::class.java, name)
                .addMigrations(*migrations)
                .build()
    }
}
