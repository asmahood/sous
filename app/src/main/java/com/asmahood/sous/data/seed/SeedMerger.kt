package com.asmahood.sous.data.seed

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.NutritionSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Copies the bundled seed into the user database. The first run is a merge
 * from applied version 0; later app updates with a newer `seed_version` go
 * through the same path.
 *
 * Merge rules:
 * - Categories match by name and take the seed's values (they aren't user-editable).
 * - Ingredients match by `seed_key`. New ones are inserted; unedited ones
 *   (`user_modified = false`) take the seed's values, seeded aliases and units,
 *   and nutrition, keeping their id, the user's keep-stocked level, and any
 *   aliases or units the user added. Edited ones are never touched.
 * - A new seeded ingredient whose name a custom ingredient already uses adopts
 *   that ingredient instead: it gets the `seed_key` but keeps the user's values
 *   (and counts as edited, so "Reset to default" can bring in the seed's).
 * - Names stay unique: an unedited ingredient keeps its current name if the
 *   seed renames it to one another ingredient holds.
 * - Cuisines are inserted by name.
 * - Seeded ingredients that a later seed drops are left in place.
 * - Search rows are rebuilt for every ingredient the merge wrote.
 */
@Singleton
class SeedMerger @Inject constructor(
    private val database: SousDatabase,
    private val seed: SeedDatabase,
    private val settings: SettingsRepository,
) {
    private val mutex = Mutex()

    /**
     * Merges the seed if it's newer than the applied version, or if the
     * database has no seeded ingredients (e.g. it was recreated). Safe to call
     * repeatedly. Returns true if it merged.
     */
    suspend fun mergeIfNeeded(): Boolean = mutex.withLock {
        val dao = database.seedMergeDao()
        val seedVersion = seed.version()
        val applied = settings.settings.first().appliedSeedVersion
        if (seedVersion <= applied && dao.countSeededIngredients() > 0) return false

        val categories = seed.categories()
        val ingredients = seed.ingredients()
        val cuisines = seed.cuisines()
        database.withTransaction {
            val categoryIds = mergeCategories(dao, categories)
            val touched = mergeIngredients(dao, ingredients, categoryIds)
            dao.insertCuisines(cuisines.map { CuisineEntity(name = it, isSeeded = true) })
            dao.rebuildSearchRows(touched)
        }
        // Not in the transaction, but re-running the merge is harmless.
        settings.setAppliedSeedVersion(seedVersion)
        true
    }

    /** Returns the user-database category id for each category name. */
    private suspend fun mergeCategories(
        dao: SeedMergeDao,
        categories: List<CategoryEntity>,
    ): Map<String, Long> {
        val existing = dao.categories().associateBy { it.name }
        return categories.associate { category ->
            val match = existing[category.name]
            val id = if (match == null) {
                dao.insertCategory(category.copy(id = 0))
            } else {
                dao.updateCategory(category.copy(id = match.id))
                match.id
            }
            category.name to id
        }
    }

    /** Returns the ids of the ingredients it inserted or updated. */
    private suspend fun mergeIngredients(
        dao: SeedMergeDao,
        ingredients: List<SeedIngredient>,
        categoryIds: Map<String, Long>,
    ): List<Long> {
        val all = dao.ingredients()
        val bySeedKey = all.filter { it.seedKey != null }.associateBy { it.seedKey!! }
        val byName = all.associateByTo(mutableMapOf()) { it.name }
        val touched = mutableListOf<Long>()

        for (item in ingredients) {
            val categoryId = checkNotNull(categoryIds[item.categoryName]) {
                "seed ingredient ${item.seedKey} has unknown category ${item.categoryName}"
            }
            val fromSeed = item.ingredient.copy(categoryId = categoryId)
            val existing = bySeedKey[item.seedKey]
            when {
                existing == null -> {
                    val holder = byName[fromSeed.name]
                    if (holder != null && holder.seedKey == null) {
                        val adopted = holder.copy(seedKey = item.seedKey, userModified = true)
                        dao.updateIngredient(adopted)
                        byName[holder.name] = adopted
                    } else if (holder != null) {
                        // Another seeded ingredient still holds the name; skip until it moves.
                        continue
                    } else {
                        val id = dao.insertIngredient(fromSeed.copy(id = 0))
                        byName[fromSeed.name] = fromSeed.copy(id = id)
                        writeChildren(dao, id, item)
                        touched += id
                    }
                }
                existing.userModified -> Unit
                else -> {
                    // Keep the current name if another ingredient already holds the seed's.
                    val holder = byName[fromSeed.name]
                    val name = if (holder != null && holder.id != existing.id) existing.name else fromSeed.name
                    val updated = fromSeed.copy(id = existing.id, name = name, keepStockedMin = existing.keepStockedMin)
                    dao.updateIngredient(updated)
                    byName.remove(existing.name)
                    byName[name] = updated
                    writeChildren(dao, existing.id, item)
                    touched += existing.id
                }
            }
        }
        return touched
    }

    /** Replaces the ingredient's seeded aliases, units and nutrition with the seed's. */
    private suspend fun writeChildren(dao: SeedMergeDao, ingredientId: Long, item: SeedIngredient) {
        dao.deleteSeededAliases(ingredientId)
        dao.insertAliases(
            item.aliases.map { IngredientAliasEntity(ingredientId = ingredientId, alias = it, isSeeded = true) },
        )
        dao.deleteSeededUnits(ingredientId)
        dao.insertUnits(
            item.units.map {
                IngredientUnitEntity(ingredientId = ingredientId, unit = it.unit, factor = it.factor, isSeeded = true)
            },
        )
        val current = dao.nutrition(ingredientId)
        if (current?.source == NutritionSource.USER) return
        when (val nutrition = item.nutrition) {
            null -> if (current != null) dao.deleteNutrition(ingredientId)
            else -> dao.upsertNutrition(nutrition.copy(ingredientId = ingredientId))
        }
    }
}
