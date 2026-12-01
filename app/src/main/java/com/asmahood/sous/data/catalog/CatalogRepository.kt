package com.asmahood.sous.data.catalog

import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientAlias
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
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
 * An existing ingredient that a new name or alias would duplicate.
 *
 * @property ingredient the existing ingredient to offer instead
 * @property entered the text that collided: the new name or one of the new aliases
 * @property matchedAlias the existing alias it matched, or null if it matched the name
 */
data class DuplicateIngredient(
    val ingredient: Ingredient,
    val entered: String,
    val matchedAlias: String?,
)

sealed interface AddIngredientResult {
    data class Added(val id: Long) : AddIngredientResult

    /** Nothing was saved: the name or an alias names an existing ingredient. */
    data class Duplicate(val duplicate: DuplicateIngredient) : AddIngredientResult
}

/** A recipe, by id and name, for showing where an ingredient is used. */
data class RecipeRef(val id: Long, val name: String)

/** Everything that refers to an ingredient and so keeps it from being deleted. */
data class IngredientUsage(
    /** Recipes with a line using it, by name. */
    val recipes: List<RecipeRef> = emptyList(),
    /** Number of inventory items of it, per location; locations without stock are absent. */
    val inventoryItems: Map<Location, Int> = emptyMap(),
    /** Number of grocery list rows naming it (added by the user or in the cart). */
    val groceryItems: Int = 0,
    /** Number of substitutions that use it in their replacement (a substitution using it twice counts once). */
    val substitutions: Int = 0,
) {
    val isUnused: Boolean
        get() = recipes.isEmpty() && inventoryItems.isEmpty() && groceryItems == 0 && substitutions == 0
}

sealed interface DeleteIngredientResult {
    data object Deleted : DeleteIngredientResult

    /** There is no ingredient with that id. */
    data object NotFound : DeleteIngredientResult

    /** Seeded ingredients can't be deleted, only custom ones. */
    data object Seeded : DeleteIngredientResult

    /** Nothing was deleted: the ingredient is still used. */
    data class InUse(val usage: IngredientUsage) : DeleteIngredientResult
}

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

    /** Every ingredient's aliases by ingredient id, each list sorted; ingredients without aliases are absent. */
    fun observeAliases(): Flow<Map<Long, List<String>>>

    /** The ingredient with [id] and its category, aliases and units; null if there is none. */
    fun observeIngredient(id: Long): Flow<IngredientDetail?>

    /**
     * The existing ingredient that [name] would duplicate: one whose name or an
     * alias is the same ignoring case, accents and singular/plural ("tomatoes"
     * duplicates Tomato, "Scallion" duplicates Green onion through its alias).
     * Null if there is none or [name] is blank.
     */
    suspend fun findDuplicate(name: String): DuplicateIngredient?

    /**
     * Saves a new custom ingredient with [aliases], unless its name or one of
     * the aliases duplicates an existing ingredient (see [findDuplicate]), in
     * which case nothing is saved and the existing ingredient is returned.
     * Start from [com.asmahood.sous.engine.catalog.newIngredient] to get the
     * category's defaults.
     *
     * The name is trimmed. [Ingredient.id], [Ingredient.seedKey] and
     * [Ingredient.userModified] are ignored: the result is always custom.
     * Aliases are stored lowercase with single spaces; blank ones are skipped.
     *
     * @throws IllegalArgumentException if the name is blank
     */
    suspend fun addIngredient(ingredient: Ingredient, aliases: List<String> = emptyList()): AddIngredientResult

    /** @throws android.database.sqlite.SQLiteConstraintException if the new name is already taken */
    suspend fun updateIngredient(ingredient: Ingredient)

    /** Everything that uses the ingredient with [id]; [IngredientUsage.isUnused] if nothing does. */
    suspend fun getUsage(id: Long): IngredientUsage

    /**
     * Deletes the custom ingredient with [id] with its aliases, units and
     * nutrition, provided no recipe, inventory item, grocery item or
     * substitution uses it. Otherwise nothing changes and the result says why.
     *
     * Substitutions *for* the ingredient (replacing it) are deleted with it,
     * user-made ones included: with no recipe left using the ingredient they
     * can never apply. Only substitutions that use it as a replacement block
     * the delete.
     */
    suspend fun deleteIngredient(id: Long): DeleteIngredientResult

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
