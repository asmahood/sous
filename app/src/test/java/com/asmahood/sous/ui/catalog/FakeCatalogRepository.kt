package com.asmahood.sous.ui.catalog

import com.asmahood.sous.data.catalog.AddIngredientResult
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.DeleteIngredientResult
import com.asmahood.sous.data.catalog.DuplicateIngredient
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.catalog.IngredientUsage
import com.asmahood.sous.data.catalog.StockCount
import com.asmahood.sous.data.catalog.UnitEdit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.search.IngredientName
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/**
 * In-memory [CatalogRepository] for ViewModel tests. [search] matches names or aliases by
 * case-insensitive prefix of any word, names before aliases. [findDuplicate] and [addIngredient]
 * work against [catalog] and [aliases]; other writes are not supported.
 */
class FakeCatalogRepository : CatalogRepository {

    val catalog = MutableStateFlow<List<CategoryWithIngredients>>(emptyList())
    val aliases = MutableStateFlow<Map<Long, List<String>>>(emptyMap())

    /** Queries passed to [search], in order. */
    val searches = mutableListOf<String>()

    override fun observeCatalog(): Flow<List<CategoryWithIngredients>> = catalog

    override fun observeAliases(): Flow<Map<Long, List<String>>> = aliases

    override fun search(query: String): Flow<List<Ingredient>> {
        searches += query
        val q = query.lowercase()
        fun String.matches() = lowercase().split(" ").any { it.startsWith(q) }
        return combine(catalog, aliases) { groups, aliasMap ->
            val all = groups.flatMap { it.ingredients }
            val byName = all.filter { it.name.matches() }
            val byAlias = all.filter { it !in byName && aliasMap[it.id].orEmpty().any { a -> a.matches() } }
            byName + byAlias
        }
    }

    override fun observeIngredient(id: Long): Flow<IngredientDetail?> = flowOf(null)

    /** Names passed to [findDuplicate], in order. */
    val duplicateChecks = mutableListOf<String>()

    /** Ingredients saved by [addIngredient], with their new ids. */
    val added = mutableListOf<Ingredient>()

    override suspend fun findDuplicate(name: String): DuplicateIngredient? {
        duplicateChecks += name
        return duplicateOf(name)
    }

    private fun duplicateOf(name: String): DuplicateIngredient? {
        val all = catalog.value.flatMap { it.ingredients }
        all.firstOrNull { IngredientName.same(name, it.name) }?.let { return DuplicateIngredient(it, name, null) }
        aliases.value.forEach { (id, list) ->
            list.firstOrNull { IngredientName.same(name, it) }?.let { alias ->
                return DuplicateIngredient(all.first { it.id == id }, name, alias)
            }
        }
        return null
    }

    override suspend fun addIngredient(ingredient: Ingredient, aliases: List<String>): AddIngredientResult {
        duplicateOf(ingredient.name)?.let { return AddIngredientResult.Duplicate(it) }
        val id = (catalog.value.flatMap { it.ingredients }.maxOfOrNull { it.id } ?: 0) + 1
        val saved = ingredient.copy(id = id, name = ingredient.name.trim())
        added += saved
        catalog.value = catalog.value.map { group ->
            if (group.category.id == saved.categoryId) group.copy(ingredients = group.ingredients + saved) else group
        }
        return AddIngredientResult.Added(id)
    }

    override fun observeStock(ingredientId: Long): Flow<List<InventoryItem>> = flowOf(emptyList())

    override suspend fun updateIngredient(
        ingredient: Ingredient,
        aliases: List<String>?,
        units: List<UnitEdit>?,
        stock: Map<Long, StockCount>,
    ) = throw UnsupportedOperationException()

    override suspend fun getUsage(id: Long): IngredientUsage = throw UnsupportedOperationException()

    override suspend fun deleteIngredient(id: Long): DeleteIngredientResult = throw UnsupportedOperationException()

    override suspend fun addAlias(ingredientId: Long, alias: String): Long = throw UnsupportedOperationException()

    override suspend fun removeAlias(aliasId: Long) = throw UnsupportedOperationException()
}
