package com.asmahood.sous.ui.catalog

import com.asmahood.sous.data.catalog.AddIngredientResult
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.DeleteIngredientResult
import com.asmahood.sous.data.catalog.DuplicateIngredient
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.catalog.IngredientUsage
import com.asmahood.sous.data.catalog.ResetIngredientResult
import com.asmahood.sous.data.catalog.StockCount
import com.asmahood.sous.data.catalog.UnitEdit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/**
 * In-memory [CatalogRepository] for ViewModel tests. [search] matches names or aliases by
 * case-insensitive prefix of any word, names before aliases; writes are not supported.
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

    override suspend fun findDuplicate(name: String): DuplicateIngredient? = throw UnsupportedOperationException()

    override suspend fun addIngredient(ingredient: Ingredient, aliases: List<String>): AddIngredientResult =
        throw UnsupportedOperationException()

    override fun observeStock(ingredientId: Long): Flow<List<InventoryItem>> = flowOf(emptyList())

    override suspend fun updateIngredient(
        ingredient: Ingredient,
        aliases: List<String>?,
        units: List<UnitEdit>?,
        stock: Map<Long, StockCount>,
    ) = throw UnsupportedOperationException()

    override suspend fun resetIngredient(id: Long, stock: Map<Long, StockCount>): ResetIngredientResult =
        throw UnsupportedOperationException()

    override suspend fun getUsage(id: Long): IngredientUsage = throw UnsupportedOperationException()

    override suspend fun deleteIngredient(id: Long): DeleteIngredientResult = throw UnsupportedOperationException()

    override suspend fun addAlias(ingredientId: Long, alias: String): Long = throw UnsupportedOperationException()

    override suspend fun removeAlias(aliasId: Long) = throw UnsupportedOperationException()
}
