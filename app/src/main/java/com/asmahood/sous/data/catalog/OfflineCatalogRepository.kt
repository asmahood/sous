package com.asmahood.sous.data.catalog

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.mapper.toEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.search.IngredientName
import com.asmahood.sous.engine.search.IngredientQuery
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** [CatalogRepository] backed by the Room database. */
@Singleton
class OfflineCatalogRepository @Inject constructor(
    private val db: SousDatabase,
) : CatalogRepository {

    private val categoryDao = db.categoryDao()
    private val ingredientDao = db.ingredientDao()
    private val aliasDao = db.ingredientAliasDao()
    private val searchDao = db.ingredientSearchDao()
    private val usageDao = db.ingredientUsageDao()

    override fun observeCatalog(): Flow<List<CategoryWithIngredients>> =
        categoryDao.observeAllWithIngredients().map { rows ->
            rows.map { row ->
                CategoryWithIngredients(
                    category = row.category.toModel(),
                    ingredients = row.ingredients.map { it.toModel() }.sortedWith(BY_NAME),
                )
            }
        }

    override fun search(query: String): Flow<List<Ingredient>> {
        val parsed = IngredientQuery.parse(query)
        if (parsed.isEmpty) return flowOf(emptyList())
        return searchDao.observeMatches(parsed.matchExpressions()).map { rows ->
            rows.map { it.toModel() }
                .sortedWith(compareBy<Ingredient> { parsed.nameRank(it.name) }.then(BY_NAME))
        }
    }

    override fun observeAliases(): Flow<Map<Long, List<String>>> =
        aliasDao.observeAll().map { rows ->
            rows.groupBy(keySelector = { it.ingredientId }, valueTransform = { it.alias })
        }

    override fun observeIngredient(id: Long): Flow<IngredientDetail?> =
        ingredientDao.observeDetailById(id).map { row ->
            row?.let {
                IngredientDetail(
                    ingredient = it.ingredient.toModel(),
                    category = it.category.toModel(),
                    aliases = it.aliases.map { a -> a.toModel() }.sortedBy { a -> a.alias },
                    units = it.units.map { u -> u.toModel() }.sortedBy { u -> u.unit },
                )
            }
        }

    override suspend fun findDuplicate(name: String): DuplicateIngredient? =
        db.withTransaction { findDuplicates(listOf(name)) }

    override suspend fun addIngredient(ingredient: Ingredient, aliases: List<String>): AddIngredientResult {
        val name = ingredient.name.trim()
        require(name.isNotEmpty()) { "name is blank" }
        val normalised = aliases.map(::normaliseAlias).filter { it.isNotEmpty() }.distinct()
        return db.withTransaction {
            findDuplicates(listOf(name) + normalised)?.let { return@withTransaction AddIngredientResult.Duplicate(it) }
            val custom = ingredient.copy(id = 0, name = name, seedKey = null, userModified = false)
            val id = ingredientDao.insert(custom.toEntity())
            aliasDao.insertAll(normalised.map { IngredientAliasEntity(ingredientId = id, alias = it, isSeeded = false) })
            searchDao.rebuild(listOf(id))
            AddIngredientResult.Added(id)
        }
    }

    /** The first existing ingredient whose name or alias is the same as one of [candidates], tried in order. */
    private suspend fun findDuplicates(candidates: List<String>): DuplicateIngredient? {
        val wanted = candidates.filter { it.isNotBlank() }
        if (wanted.isEmpty()) return null
        val ingredients = ingredientDao.getAll().sortedBy { it.id }
        val aliases = aliasDao.getAll().sortedBy { it.id }
        for (entered in wanted) {
            ingredients.firstOrNull { IngredientName.same(entered, it.name) }?.let {
                return DuplicateIngredient(it.toModel(), entered, matchedAlias = null)
            }
            aliases.firstOrNull { IngredientName.same(entered, it.alias) }?.let { alias ->
                val owner = ingredients.first { it.id == alias.ingredientId }
                return DuplicateIngredient(owner.toModel(), entered, matchedAlias = alias.alias)
            }
        }
        return null
    }

    override suspend fun updateIngredient(ingredient: Ingredient) = db.withTransaction {
        ingredientDao.update(ingredient.toEntity())
        searchDao.rebuild(listOf(ingredient.id))
    }

    override suspend fun getUsage(id: Long): IngredientUsage = db.withTransaction { usage(id) }

    private suspend fun usage(id: Long) = IngredientUsage(
        recipes = usageDao.recipesUsing(id),
        inventoryItems = usageDao.inventoryLocations(id).groupingBy { it }.eachCount().toSortedMap(),
        groceryItems = usageDao.groceryItemCount(id),
        substitutions = usageDao.substitutionCount(id),
    )

    override suspend fun deleteIngredient(id: Long): DeleteIngredientResult = db.withTransaction {
        val ingredient = ingredientDao.getById(id) ?: return@withTransaction DeleteIngredientResult.NotFound
        if (ingredient.seedKey != null) return@withTransaction DeleteIngredientResult.Seeded
        val usage = usage(id)
        if (!usage.isUnused) return@withTransaction DeleteIngredientResult.InUse(usage)
        ingredientDao.deleteById(id)
        searchDao.rebuild(listOf(id))
        DeleteIngredientResult.Deleted
    }

    override suspend fun addAlias(ingredientId: Long, alias: String): Long {
        val normalised = normaliseAlias(alias)
        require(normalised.isNotEmpty()) { "alias is blank" }
        return db.withTransaction {
            val id = aliasDao.insert(IngredientAliasEntity(ingredientId = ingredientId, alias = normalised, isSeeded = false))
            searchDao.rebuild(listOf(ingredientId))
            id
        }
    }

    override suspend fun removeAlias(aliasId: Long) = db.withTransaction {
        val alias = aliasDao.getById(aliasId) ?: return@withTransaction
        aliasDao.delete(alias)
        searchDao.rebuild(listOf(alias.ingredientId))
    }

    private companion object {
        val BY_NAME: Comparator<Ingredient> = compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }

        /** Same rule as the seed build: lowercase, single spaces. */
        fun normaliseAlias(alias: String): String = alias.trim().split(Regex("\\s+")).joinToString(" ").lowercase()
    }
}
