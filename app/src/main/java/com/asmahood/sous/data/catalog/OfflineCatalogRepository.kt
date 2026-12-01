package com.asmahood.sous.data.catalog

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.mapper.toEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.Ingredient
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

    override suspend fun addIngredient(ingredient: Ingredient, aliases: List<String>): Long =
        db.withTransaction {
            val id = ingredientDao.insert(ingredient.toEntity().copy(id = 0))
            val normalised = aliases.map(::normaliseAlias).filter { it.isNotEmpty() }.distinct()
            aliasDao.insertAll(normalised.map { IngredientAliasEntity(ingredientId = id, alias = it, isSeeded = false) })
            searchDao.rebuild(listOf(id))
            id
        }

    override suspend fun updateIngredient(ingredient: Ingredient) = db.withTransaction {
        ingredientDao.update(ingredient.toEntity())
        searchDao.rebuild(listOf(ingredient.id))
    }

    override suspend fun deleteIngredient(id: Long) = db.withTransaction {
        ingredientDao.deleteById(id)
        searchDao.rebuild(listOf(id))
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
