package com.asmahood.sous.data.catalog

import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientAlias
import com.asmahood.sous.engine.model.IngredientUnit
import kotlinx.coroutines.flow.Flow

/** A category and its ingredients, sorted by name. */
data class CategoryWithIngredients(
    val category: Category,
    val ingredients: List<Ingredient>,
)

/** An ingredient with its category, aliases (sorted) and units (sorted). */
data class IngredientDetail(
    val ingredient: Ingredient,
    val category: Category,
    val aliases: List<IngredientAlias>,
    val units: List<IngredientUnit>,
)

/**
 * The single entry point for catalog reads and writes. Writes keep the
 * ingredient search index in step with ingredients and aliases.
 */
interface CatalogRepository {

    /** Every category in store-section order, each with its ingredients. */
    fun observeCatalog(): Flow<List<CategoryWithIngredients>>

    /**
     * Ingredients whose name or an alias matches [query] by word prefix,
     * ignoring case, accents and singular/plural ("cor" finds Cilantro via
     * "coriander", "tomatoes" finds Tomato). Name matches come first, then
     * alias-only matches, each by name. A blank query matches nothing.
     */
    fun search(query: String): Flow<List<Ingredient>>

    /** The ingredient with [id] and its category, aliases and units; null if there is none. */
    fun observeIngredient(id: Long): Flow<IngredientDetail?>

    /**
     * Saves a new ingredient ([Ingredient.id] is ignored) with [aliases].
     * Aliases are stored lowercase with single spaces; blank ones are skipped.
     *
     * @return the new ingredient's id
     * @throws android.database.sqlite.SQLiteConstraintException if the name or an alias is already taken
     */
    suspend fun addIngredient(ingredient: Ingredient, aliases: List<String> = emptyList()): Long

    /** @throws android.database.sqlite.SQLiteConstraintException if the new name is already taken */
    suspend fun updateIngredient(ingredient: Ingredient)

    /**
     * Deletes the ingredient with [id] with its aliases, units and nutrition. Does nothing if there is none.
     *
     * @throws android.database.sqlite.SQLiteConstraintException if the ingredient is in stock or used by a recipe
     */
    suspend fun deleteIngredient(id: Long)

    /**
     * Adds [alias] to the ingredient with [ingredientId], stored lowercase with single spaces.
     *
     * @return the new alias's id
     * @throws IllegalArgumentException if [alias] is blank
     * @throws android.database.sqlite.SQLiteConstraintException if the alias is already taken
     */
    suspend fun addAlias(ingredientId: Long, alias: String): Long

    /** Removes the alias with [aliasId]. Does nothing if there is none. */
    suspend fun removeAlias(aliasId: Long)
}
