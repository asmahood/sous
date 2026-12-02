package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.asmahood.sous.data.catalog.RecipeRef
import com.asmahood.sous.engine.model.Location

/** Where an ingredient is referenced, to decide whether it can be deleted. */
@Dao
interface IngredientUsageDao {

    /** Recipes with a line using the ingredient, by name. */
    @Query(
        """
        SELECT DISTINCT r.id, r.name FROM recipe r
        JOIN recipe_ingredient ri ON ri.recipe_id = r.id
        WHERE ri.ingredient_id = :ingredientId
        ORDER BY r.name COLLATE NOCASE, r.id
        """,
    )
    suspend fun recipesUsing(ingredientId: Long): List<RecipeRef>

    /** Locations holding stock of the ingredient, one row per inventory item. */
    @Query("SELECT location FROM inventory_item WHERE ingredient_id = :ingredientId")
    suspend fun inventoryLocations(ingredientId: Long): List<Location>

    /** Grocery list rows naming the ingredient: items the user added plus items in the cart. */
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM grocery_manual_item WHERE ingredient_id = :ingredientId)
             + (SELECT COUNT(*) FROM grocery_cart_entry WHERE ingredient_id = :ingredientId)
        """,
    )
    suspend fun groceryItemCount(ingredientId: Long): Int

    /** Substitutions that use the ingredient in their replacement, however many parts it is in. */
    @Query("SELECT COUNT(DISTINCT substitution_id) FROM substitution_part WHERE ingredient_id = :ingredientId")
    suspend fun substitutionCount(ingredientId: Long): Int
}
