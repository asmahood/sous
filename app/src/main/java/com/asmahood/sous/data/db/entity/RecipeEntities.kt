package com.asmahood.sous.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import java.time.Instant

/**
 * [seasoning], [marinateMinHours] and [marinateMaxHours] are used from release 1.1. From version 7
 * (#387) the hours are the marinated main's, [defaultSeasoningId] is what the main or side comes
 * with (cleared when that recipe is deleted) and [libraryStatus] marks AI trials.
 */
@Entity(
    tableName = "recipe",
    foreignKeys = [
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["default_seasoning_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["default_seasoning_id"])],
)
data class RecipeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: RecipeType,
    /** > 0, enforced by the domain model. */
    val servings: Int,
    @ColumnInfo(name = "prep_minutes") val prepMinutes: Int?,
    @ColumnInfo(name = "cook_minutes") val cookMinutes: Int?,
    @ColumnInfo(name = "photo_path") val photoPath: String?,
    @ColumnInfo(name = "main_protein") val mainProtein: Protein?,
    @ColumnInfo(name = "leftovers_keep_days") val leftoversKeepDays: Int?,
    @ColumnInfo(name = "freezes_well") val freezesWell: Boolean,
    val seasoning: Seasoning,
    @ColumnInfo(name = "marinate_min_hours") val marinateMinHours: Double?,
    @ColumnInfo(name = "marinate_max_hours") val marinateMaxHours: Double?,
    @ColumnInfo(name = "default_seasoning_id") val defaultSeasoningId: Long? = null,
    @ColumnInfo(name = "library_status", defaultValue = "LIBRARY") val libraryStatus: LibraryStatus = LibraryStatus.LIBRARY,
    val source: RecipeSource,
    @ColumnInfo(name = "source_url") val sourceUrl: String?,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/** Deleting an ingredient a recipe uses is blocked; the line can't exist without it. */
@Entity(
    tableName = "recipe_ingredient",
    foreignKeys = [
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index(value = ["recipe_id"]), Index(value = ["ingredient_id"])],
)
data class RecipeIngredientEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "recipe_id") val recipeId: Long,
    val position: Int,
    @ColumnInfo(name = "original_text") val originalText: String,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long,
    /** Null means "to taste". */
    val amount: Double?,
    val unit: String?,
    @ColumnInfo(name = "prep_note") val prepNote: String?,
    val optional: Boolean,
)

@Entity(
    tableName = "recipe_step",
    foreignKeys = [
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["recipe_id"])],
)
data class RecipeStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "recipe_id") val recipeId: Long,
    val position: Int,
    val text: String,
)

/** Catalog table; must match tools/seed_schema.sql. */
@Entity(tableName = "cuisine", indices = [Index(value = ["name"], unique = true)])
data class CuisineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "is_seeded") val isSeeded: Boolean,
)

@Entity(
    tableName = "recipe_cuisine",
    primaryKeys = ["recipe_id", "cuisine_id"],
    foreignKeys = [
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CuisineEntity::class,
            parentColumns = ["id"],
            childColumns = ["cuisine_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["cuisine_id"])],
)
data class RecipeCuisineEntity(
    @ColumnInfo(name = "recipe_id") val recipeId: Long,
    @ColumnInfo(name = "cuisine_id") val cuisineId: Long,
)

@Entity(tableName = "tag", indices = [Index(value = ["name"], unique = true)])
data class TagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
)

@Entity(
    tableName = "recipe_tag",
    primaryKeys = ["recipe_id", "tag_id"],
    foreignKeys = [
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tag_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["tag_id"])],
)
data class RecipeTagEntity(
    @ColumnInfo(name = "recipe_id") val recipeId: Long,
    @ColumnInfo(name = "tag_id") val tagId: Long,
)

/** A protein, or Vegetables, a spice rub or marinade suits; the pairing engine uses it from 1.1. */
@Entity(
    tableName = "recipe_suits",
    primaryKeys = ["recipe_id", "protein"],
    foreignKeys = [
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class RecipeSuitsEntity(
    @ColumnInfo(name = "recipe_id") val recipeId: Long,
    val protein: Protein,
)

/** Used from release 1.1; created now so 1.1 needs no migration. */
@Entity(
    tableName = "cook_note",
    foreignKeys = [
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = MealEntity::class,
            parentColumns = ["id"],
            childColumns = ["meal_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["recipe_id"]), Index(value = ["meal_id"])],
)
data class CookNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "recipe_id") val recipeId: Long,
    @ColumnInfo(name = "meal_id") val mealId: Long?,
    val text: String,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)
