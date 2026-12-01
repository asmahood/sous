package com.asmahood.sous.data.db.relation

import androidx.room.Embedded
import androidx.room.Relation
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity

/** A category and its ingredients, in no particular order. */
data class CategoryWithIngredientsRow(
    @Embedded val category: CategoryEntity,
    @Relation(parentColumn = "id", entityColumn = "category_id")
    val ingredients: List<IngredientEntity>,
)

/** An ingredient with its category, aliases and units, in no particular order. */
data class IngredientDetailRow(
    @Embedded val ingredient: IngredientEntity,
    @Relation(parentColumn = "category_id", entityColumn = "id")
    val category: CategoryEntity,
    @Relation(parentColumn = "id", entityColumn = "ingredient_id")
    val aliases: List<IngredientAliasEntity>,
    @Relation(parentColumn = "id", entityColumn = "ingredient_id")
    val units: List<IngredientUnitEntity>,
)
