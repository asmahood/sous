package com.asmahood.sous.data.grocery

import android.database.sqlite.SQLiteException

/**
 * Records what was added and undone. Each add inserts one item per need (or per ingredient) with
 * ids counting up; an ingredient in [onList] is already on the list. With [failing] every call
 * throws like a full disk.
 */
class FakeGroceryAdds : GroceryAdds {

    data class RecipeAdd(val recipeId: Long, val note: String, val needs: List<GroceryNeed>)

    val recipeAdds = mutableListOf<RecipeAdd>()
    val ingredientAdds = mutableListOf<Long>()
    val undone = mutableListOf<GroceryAdd>()
    val onList = mutableSetOf<Long>()
    var failing = false
    private var nextId = 1L

    override suspend fun addForRecipe(recipeId: Long, note: String, needs: List<GroceryNeed>): GroceryAdd {
        if (failing) throw SQLiteException("disk full")
        recipeAdds += RecipeAdd(recipeId, note, needs)
        return GroceryAdd(needs.map { nextId++ }, emptyList())
    }

    override suspend fun addIngredient(ingredientId: Long): GroceryAdd {
        if (failing) throw SQLiteException("disk full")
        ingredientAdds += ingredientId
        if (ingredientId in onList) return GroceryAdd(emptyList(), emptyList(), alreadyOnList = 1)
        onList += ingredientId
        return GroceryAdd(listOf(nextId++), emptyList())
    }

    override suspend fun undo(add: GroceryAdd) {
        if (failing) throw SQLiteException("disk full")
        undone += add
    }
}
