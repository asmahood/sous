package com.asmahood.sous.ui.catalog

import com.asmahood.sous.data.catalog.AddIngredientResult
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.data.catalog.DeleteIngredientResult
import com.asmahood.sous.data.catalog.DuplicateIngredient
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.catalog.IngredientUsage
import com.asmahood.sous.data.catalog.LearnAliasResult
import com.asmahood.sous.data.catalog.LearnUnitResult
import com.asmahood.sous.data.catalog.MatchSuggestion
import com.asmahood.sous.data.catalog.ResetIngredientResult
import com.asmahood.sous.data.catalog.StockCount
import com.asmahood.sous.data.catalog.UnitEdit
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.search.CatalogEntry
import com.asmahood.sous.engine.search.IngredientMatcher
import com.asmahood.sous.engine.search.IngredientName
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

/**
 * In-memory [CatalogRepository] for ViewModel tests. [search] matches names or aliases by
 * case-insensitive prefix of any word, names before aliases. [observeIngredient] and
 * [observeStock] read [details] and [stock]; [updateIngredient] and [resetIngredient] are
 * recorded, and do what [onUpdate] and [onReset] say. [findDuplicate] returns the entry in
 * [duplicates], else an ingredient in [catalog] or [aliases] with the same name; [addIngredient]
 * adds to [catalog] unless the name is a duplicate. [getUsage] reads [usage]; [deleteIngredient]
 * removes from [details]. [suggestMatch] runs the real matcher over [catalog] and [aliases].
 * [learnAlias] is recorded in [learned]; [learnUnit] in [learnedUnits], and the unit is added to
 * the ingredient's [details]. Other writes are not supported.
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

    override suspend fun suggestMatch(ingredientText: String): MatchSuggestion {
        val all = catalog.value.flatMap { it.ingredients }
        val entries = all.map { CatalogEntry(it.id, it.name, isAlias = false) } +
            aliases.value.flatMap { (id, list) -> list.map { CatalogEntry(id, it, isAlias = true) } }
        val match = IngredientMatcher.match(ingredientText, entries)
        val candidates = match.rankedIds.map { id -> all.first { it.id == id } }
        val best = candidates.firstOrNull { it.id == match.bestId }
        return MatchSuggestion(best, candidates, confident = best != null && match.confident)
    }

    /** Names passed to [findDuplicate], in order. */
    val duplicateChecks = mutableListOf<String>()

    /** Ingredients saved by [addIngredient], with their new ids. */
    val added = mutableListOf<Ingredient>()

    override suspend fun findDuplicate(name: String): DuplicateIngredient? {
        duplicateChecks += name
        return duplicates[name] ?: duplicateOf(name)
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

    /** Thrown by [addIngredient] instead of saving, when set. */
    var addFailure: Exception? = null

    override suspend fun addIngredient(ingredient: Ingredient, aliases: List<String>): AddIngredientResult {
        addFailure?.let { throw it }
        if (ingredient.baseUnit == BaseUnit.EACH) {
            require(!ingredient.eachUnitName.isNullOrBlank()) { "an each-unit ingredient needs its unit name" }
        }
        duplicateOf(ingredient.name)?.let { return AddIngredientResult.Duplicate(it) }
        val id = (catalog.value.flatMap { it.ingredients }.maxOfOrNull { it.id } ?: 0) + 1
        val saved = ingredient.copy(id = id, name = ingredient.name.trim())
        added += saved
        catalog.value = catalog.value.map { group ->
            if (group.category.id == saved.categoryId) group.copy(ingredients = group.ingredients + saved) else group
        }
        return AddIngredientResult.Added(id)
    }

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

    /** What [getUsage] and [deleteIngredient] see, by ingredient id; absent means unused. */
    val usage = mutableMapOf<Long, IngredientUsage>()

    /** Ids passed to [deleteIngredient], in order. */
    val deletes = mutableListOf<Long>()

    /** Runs on each [deleteIngredient] after it's recorded; throw from it to fail the delete, or return a result to use. */
    var onDelete: (Long) -> DeleteIngredientResult? = { null }

    override suspend fun getUsage(id: Long): IngredientUsage = usage[id] ?: IngredientUsage()

    /** Refuses seeded and used ingredients like the real one; otherwise removes it from [details]. */
    override suspend fun deleteIngredient(id: Long): DeleteIngredientResult {
        deletes += id
        onDelete(id)?.let { return it }
        val detail = details.value[id] ?: return DeleteIngredientResult.NotFound
        if (detail.ingredient.isSeeded) return DeleteIngredientResult.Seeded
        val used = getUsage(id)
        if (!used.isUnused) return DeleteIngredientResult.InUse(used)
        details.value = details.value - id
        return DeleteIngredientResult.Deleted
    }

    override suspend fun addAlias(ingredientId: Long, alias: String): Long = throw UnsupportedOperationException()

    /** Calls to [learnAlias] as (ingredient id, text), in order. */
    val learned = mutableListOf<Pair<Long, String>>()

    /** Thrown by [learnAlias] after it's recorded, when set. */
    var learnFailure: Exception? = null

    override suspend fun learnAlias(ingredientId: Long, text: String): LearnAliasResult {
        learned += ingredientId to text
        learnFailure?.let { throw it }
        return LearnAliasResult.Learned(learned.size.toLong())
    }

    data class LearnedUnit(val ingredientId: Long, val unit: String, val factor: Double)

    /** Calls to [learnUnit], in order. */
    val learnedUnits = mutableListOf<LearnedUnit>()

    /** Thrown by [learnUnit] after it's recorded, when set. */
    var learnUnitFailure: Exception? = null

    override suspend fun learnUnit(ingredientId: Long, unit: String, factor: Double): LearnUnitResult {
        learnedUnits += LearnedUnit(ingredientId, unit, factor)
        learnUnitFailure?.let { throw it }
        val detail = details.value[ingredientId] ?: return LearnUnitResult.NotFound
        val added = IngredientUnit(id = learnedUnits.size.toLong(), ingredientId = ingredientId, unit = unit, factor = factor)
        details.value += ingredientId to detail.copy(units = detail.units + added)
        return LearnUnitResult.Learned(added.id)
    }

    override suspend fun removeAlias(aliasId: Long) = throw UnsupportedOperationException()
}
