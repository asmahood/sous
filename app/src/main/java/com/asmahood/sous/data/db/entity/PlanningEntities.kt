package com.asmahood.sous.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.SlotKind
import java.time.Instant
import java.time.LocalDate

@Entity(tableName = "meal")
data class MealEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val status: MealStatus,
    /** > 0, enforced by the domain model. */
    val portions: Int,
    @ColumnInfo(name = "leftover_portions") val leftoverPortions: Int?,
    @ColumnInfo(name = "cooked_at") val cookedAt: Instant?,
    @ColumnInfo(name = "rating_dismissed") val ratingDismissed: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
)

/** recipe_name is a snapshot so history survives the recipe's deletion. */
@Entity(
    tableName = "meal_dish",
    foreignKeys = [
        ForeignKey(
            entity = MealEntity::class,
            parentColumns = ["id"],
            childColumns = ["meal_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["meal_id"]), Index(value = ["recipe_id"])],
)
data class MealDishEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "meal_id") val mealId: Long,
    @ColumnInfo(name = "recipe_id") val recipeId: Long?,
    @ColumnInfo(name = "recipe_name") val recipeName: String,
    val role: DishRole,
    val rating: Rating?,
    @ColumnInfo(name = "rated_at") val ratedAt: Instant?,
    /**
     * A SEASONING dish's base: the id of the dish of the same meal it goes with (version 6, #364).
     * Null means the main, or the first side without one (every row saved before version 6).
     */
    @ColumnInfo(name = "for_dish_id") val forDishId: Long? = null,
)

/** No row = empty slot. A slot goes with its meal. */
@Entity(
    tableName = "plan_slot",
    primaryKeys = ["date", "meal_type"],
    foreignKeys = [
        ForeignKey(
            entity = MealEntity::class,
            parentColumns = ["id"],
            childColumns = ["meal_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["meal_id"])],
)
data class PlanSlotEntity(
    val date: LocalDate,
    @ColumnInfo(name = "meal_type") val mealType: MealType,
    val kind: SlotKind,
    @ColumnInfo(name = "meal_id") val mealId: Long?,
    val portions: Int?,
    @ColumnInfo(name = "consumed_at") val consumedAt: Instant?,
)

/**
 * The portions an empty slot eats when someone overrides them (#39): guests, or someone away. A
 * filled slot keeps its portions on its [PlanSlotEntity] instead; filling the slot moves this
 * value onto the new row and emptying it moves the row's value back here. No foreign key: an
 * empty slot has no row to point at.
 */
@Entity(tableName = "plan_slot_portions", primaryKeys = ["date", "meal_type"])
data class PlanSlotPortionsEntity(
    val date: LocalDate,
    @ColumnInfo(name = "meal_type") val mealType: MealType,
    /** > 0. */
    val portions: Int,
)

/** Used from release 1.1; created now so 1.1 needs no migration. */
@Entity(
    tableName = "meal_substitution",
    primaryKeys = ["meal_id", "recipe_ingredient_id"],
    foreignKeys = [
        ForeignKey(
            entity = MealEntity::class,
            parentColumns = ["id"],
            childColumns = ["meal_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RecipeIngredientEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipe_ingredient_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = SubstitutionEntity::class,
            parentColumns = ["id"],
            childColumns = ["substitution_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["recipe_ingredient_id"]), Index(value = ["substitution_id"])],
)
data class MealSubstitutionEntity(
    @ColumnInfo(name = "meal_id") val mealId: Long,
    @ColumnInfo(name = "recipe_ingredient_id") val recipeIngredientId: Long,
    @ColumnInfo(name = "substitution_id") val substitutionId: Long?,
)
