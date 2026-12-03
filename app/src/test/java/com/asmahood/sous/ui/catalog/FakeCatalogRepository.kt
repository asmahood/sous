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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

/**
 * In-memory [CatalogRepository] for ViewModel tests. [search] matches names or aliases by
 * case-insensitive prefix of any word, names before aliases. [observeIngredient] and
 * [observeStock] read [details] and [stock]; [updateIngredient] and [resetIngredient] are
 * recorded, and do what [onUpdate] and [onReset] say. Other writes are not supported.
 */
class FakeCatalogRepository : CatalogRepository {

    val catalog = MutableStateFlow<List<CategoryWithIngredients>>(emptyList())
    val aliases = MutableStateFlow<Map<Long, List<String>>>(emptyMap())

    /** Queries passed to [search], in order. */
    val searches = mutableListOf<String>()

    /** What [observeIngredient] returns, by ingredient id. */
    val details = MutableStateFlow<Map<Long, IngredientDetail>>(emptyMap())

    /** What [observeStock] returns, by ingredient id; null holds back the first emission. */
    val stock = MutableStateFlow<Map<Long, List<InventoryItem>>?>(emptyMap())

    /** What [findDuplicate] returns, by the exact name asked for. */
    val duplicates = mutableMapOf<String, DuplicateIngredient>()

    data class Update(
        val ingredient: Ingredient,
        val aliases: List<String>?,
        val units: List<UnitEdit>?,
        val stock: Map<Long, StockCount>,
    )

    /** Calls to [updateIngredient], in order. */
    val updates = mutableListOf<Update>()

    /** Runs on each [updateIngredient] after it's recorded; throw from it to fail the save. */
    var onUpdate: (Update) -> Unit = {}

    /** Calls to [resetIngredient] as (id, stock), in order. */
    val resets = mutableListOf<Pair<Long, Map<Long, StockCount>>>()

    /** The result of each [resetIngredient]; may change [details] like a real reset. */
    var onReset: (Long, Map<Long, StockCount>) -> ResetIngredientResult = { _, _ -> throw UnsupportedOperationException() }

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

    override fun observeIngredient(id: Long): Flow<IngredientDetail?> = details.map { it[id] }

    override suspend fun findDuplicate(name: String): DuplicateIngredient? = duplicates[name]

    override suspend fun addIngredient(ingredient: Ingredient, aliases: List<String>): AddIngredientResult =
        throw UnsupportedOperationException()

    override fun observeStock(ingredientId: Long): Flow<List<InventoryItem>> = stock.filterNotNull().map { it[ingredientId].orEmpty() }

    override suspend fun updateIngredient(
        ingredient: Ingredient,
        aliases: List<String>?,
        units: List<UnitEdit>?,
        stock: Map<Long, StockCount>,
    ) {
        val update = Update(ingredient, aliases, units, stock)
        updates += update
        onUpdate(update)
    }

    override suspend fun resetIngredient(id: Long, stock: Map<Long, StockCount>): ResetIngredientResult {
        resets += id to stock
        return onReset(id, stock)
    }

    override suspend fun getUsage(id: Long): IngredientUsage = throw UnsupportedOperationException()

    override suspend fun deleteIngredient(id: Long): DeleteIngredientResult = throw UnsupportedOperationException()

    override suspend fun addAlias(ingredientId: Long, alias: String): Long = throw UnsupportedOperationException()

    override suspend fun removeAlias(aliasId: Long) = throw UnsupportedOperationException()
}
