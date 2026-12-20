package com.asmahood.sous.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode

/*
 * Catalog tables. category, ingredient, ingredient_alias, ingredient_unit,
 * ingredient_nutrition, cuisine (in RecipeEntities) and ingredient_fts must
 * match tools/seed_schema.sql exactly; tools/tests/test_room_schema.py checks
 * the exported schema against it. Change both together.
 */

@Entity(
    tableName = "category",
    indices = [Index(value = ["name"], unique = true)],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "default_tracking_mode") val defaultTrackingMode: TrackingMode,
    @ColumnInfo(name = "default_base_unit") val defaultBaseUnit: BaseUnit,
    @ColumnInfo(name = "default_location") val defaultLocation: Location,
    @ColumnInfo(name = "default_pantry_days") val defaultPantryDays: Int?,
    @ColumnInfo(name = "default_fridge_days") val defaultFridgeDays: Int?,
    @ColumnInfo(name = "default_freezer_days") val defaultFreezerDays: Int?,
)

@Entity(
    tableName = "ingredient",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"]),
    ],
    indices = [
        Index(value = ["name"], unique = true),
        Index(value = ["category_id"]),
        Index(value = ["seed_key"], unique = true),
    ],
)
data class IngredientEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(name = "tracking_mode") val trackingMode: TrackingMode,
    @ColumnInfo(name = "base_unit") val baseUnit: BaseUnit,
    @ColumnInfo(name = "each_unit_name") val eachUnitName: String?,
    @ColumnInfo(name = "usual_location") val usualLocation: Location,
    @ColumnInfo(name = "pantry_days") val pantryDays: Int?,
    @ColumnInfo(name = "fridge_days") val fridgeDays: Int?,
    @ColumnInfo(name = "freezer_days") val freezerDays: Int?,
    @ColumnInfo(name = "opened_days") val openedDays: Int?,
    @ColumnInfo(name = "opened_location") val openedLocation: Location?,
    @ColumnInfo(name = "never_expires") val neverExpires: Boolean,
    @ColumnInfo(name = "shelf_life_source") val shelfLifeSource: ShelfLifeSource,
    val protein: Protein?,
    /** Base units; null when not kept stocked. */
    @ColumnInfo(name = "keep_stocked_min") val keepStockedMin: Double?,
    /** Null for custom ingredients. */
    @ColumnInfo(name = "seed_key") val seedKey: String?,
    @ColumnInfo(name = "user_modified") val userModified: Boolean,
)

@Entity(
    tableName = "ingredient_alias",
    foreignKeys = [
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["alias"], unique = true), Index(value = ["ingredient_id"])],
)
data class IngredientAliasEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long,
    /** Normalised lowercase singular. */
    val alias: String,
    @ColumnInfo(name = "is_seeded") val isSeeded: Boolean,
)

@Entity(
    tableName = "ingredient_unit",
    foreignKeys = [
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["ingredient_id", "unit"], unique = true)],
)
data class IngredientUnitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long,
    val unit: String,
    /** Base units per one [unit]; > 0, enforced by the domain model. */
    val factor: Double,
    @ColumnInfo(name = "is_seeded") val isSeeded: Boolean,
)

@Entity(
    tableName = "ingredient_nutrition",
    foreignKeys = [
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class IngredientNutritionEntity(
    @PrimaryKey @ColumnInfo(name = "ingredient_id") val ingredientId: Long,
    @ColumnInfo(name = "cnf_food_code") val cnfFoodCode: Int?,
    @ColumnInfo(name = "cnf_food_name") val cnfFoodName: String?,
    @ColumnInfo(name = "serving_grams") val servingGrams: Double?,
    @ColumnInfo(name = "calories_kcal") val caloriesKcal: Double?,
    @ColumnInfo(name = "fat_g") val fatG: Double?,
    @ColumnInfo(name = "sat_trans_fat_g") val satTransFatG: Double?,
    @ColumnInfo(name = "cholesterol_mg") val cholesterolMg: Double?,
    @ColumnInfo(name = "sodium_mg") val sodiumMg: Double?,
    @ColumnInfo(name = "carbohydrate_g") val carbohydrateG: Double?,
    @ColumnInfo(name = "fibre_g") val fibreG: Double?,
    @ColumnInfo(name = "sugars_g") val sugarsG: Double?,
    @ColumnInfo(name = "protein_g") val proteinG: Double?,
    @ColumnInfo(name = "potassium_mg") val potassiumMg: Double?,
    @ColumnInfo(name = "calcium_mg") val calciumMg: Double?,
    @ColumnInfo(name = "iron_mg") val ironMg: Double?,
    val source: NutritionSource,
)

/**
 * Ingredient search: one row per ingredient with rowid = ingredient id and the
 * ingredient's aliases joined with ", ". Not copied from the seed; the app
 * rebuilds it from its own rows.
 */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "ingredient_fts")
data class IngredientFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val ingredientId: Long,
    val name: String,
    val aliases: String,
)

/** Used from release 1.1; created now so 1.1 needs no migration. */
@Entity(
    tableName = "substitution",
    foreignKeys = [
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["ingredient_id"]), Index(value = ["seed_key"], unique = true)],
)
data class SubstitutionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long,
    @ColumnInfo(name = "original_amount") val originalAmount: Double,
    @ColumnInfo(name = "original_unit") val originalUnit: String,
    @ColumnInfo(name = "two_way") val twoWay: Boolean,
    val note: String?,
    val source: SubstitutionSource,
    @ColumnInfo(name = "seed_key") val seedKey: String?,
    val hidden: Boolean,
    /** An AI suggestion used once, where it was picked (#50 AC3); since version 5. */
    @ColumnInfo(name = "one_off", defaultValue = "0") val oneOff: Boolean = false,
)

/**
 * Used from release 1.1; created now so 1.1 needs no migration. Deleting an
 * ingredient used as a replacement part is blocked: dropping the part would
 * silently change what the substitution means.
 */
@Entity(
    tableName = "substitution_part",
    foreignKeys = [
        ForeignKey(
            entity = SubstitutionEntity::class,
            parentColumns = ["id"],
            childColumns = ["substitution_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index(value = ["substitution_id"]), Index(value = ["ingredient_id"])],
)
data class SubstitutionPartEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "substitution_id") val substitutionId: Long,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long,
    val amount: Double,
    val unit: String,
)
