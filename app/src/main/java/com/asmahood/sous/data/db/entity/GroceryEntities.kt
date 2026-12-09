package com.asmahood.sous.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asmahood.sous.engine.model.Level
import java.time.Instant

/*
 * Grocery overlays. Auto items are calculated; only what the user adds, ticks
 * or dismisses is stored. Rows for a deleted ingredient go with it.
 */

/** Either ingredient_id or text is set. */
@Entity(
    tableName = "grocery_manual_item",
    foreignKeys = [
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["ingredient_id"]), Index(value = ["recipe_id"])],
)
data class GroceryManualItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long?,
    val text: String?,
    val amount: Double?,
    val unit: String?,
    val note: String?,
    @ColumnInfo(name = "recipe_id") val recipeId: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
)

/** Either ingredient_id or manual_item_id is set. */
@Entity(
    tableName = "grocery_cart_entry",
    foreignKeys = [
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = GroceryManualItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["manual_item_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["ingredient_id"]), Index(value = ["manual_item_id"])],
)
data class GroceryCartEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long?,
    @ColumnInfo(name = "manual_item_id") val manualItemId: Long?,
    @ColumnInfo(name = "amount_bought") val amountBought: Double?,
    val unit: String?,
    @ColumnInfo(name = "ticked_at") val tickedAt: Instant,
)

/** Either dismissed_shortfall or dismissed_level is set. */
@Entity(
    tableName = "grocery_dismissal",
    foreignKeys = [
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class GroceryDismissalEntity(
    @PrimaryKey @ColumnInfo(name = "ingredient_id") val ingredientId: Long,
    @ColumnInfo(name = "dismissed_shortfall") val dismissedShortfall: Double?,
    @ColumnInfo(name = "dismissed_level") val dismissedLevel: Level?,
    @ColumnInfo(name = "dismissed_at") val dismissedAt: Instant,
)

/**
 * "Buy the original instead" (#25 AC4): buy [ingredientId] for planned meal
 * [mealId] even though a substitute covers it. Goes with its meal or ingredient.
 */
@Entity(
    tableName = "grocery_buy_original",
    primaryKeys = ["meal_id", "ingredient_id"],
    foreignKeys = [
        ForeignKey(
            entity = MealEntity::class,
            parentColumns = ["id"],
            childColumns = ["meal_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = IngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["ingredient_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["ingredient_id"])],
)
data class GroceryBuyOriginalEntity(
    @ColumnInfo(name = "meal_id") val mealId: Long,
    @ColumnInfo(name = "ingredient_id") val ingredientId: Long,
)
