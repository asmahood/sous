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
 *   seed renames it to one an ingredient outside the rename holds (custom or
 *   edited). Renames among seeded ingredients, including swaps, all apply.
 * - A new seeded ingredient whose name an edited seeded ingredient holds is
 *   skipped.
 * - Cuisines are inserted by name, skipping any a cuisine already has ignoring case (a
 *   custom one the user added first stays custom).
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
            val cuisineNames = dao.cuisineNames()
            dao.insertCuisines(
                cuisines.filter { name -> cuisineNames.none { it.equals(name, ignoreCase = true) } }
                    .map { CuisineEntity(name = it, isSeeded = true) },
            )
            database.ingredientSearchDao().rebuild(touched)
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

    /**
     * Returns the ids of the ingredients it inserted or updated. Works in
     * phases so the result doesn't depend on `seed_key` order: renames first
     * (so names they free are available), then inserts, then children (every
     * seeded alias is removed before any is added, so aliases can move).
     */
    private suspend fun mergeIngredients(
        dao: SeedMergeDao,
        ingredients: List<SeedIngredient>,
        categoryIds: Map<String, Long>,
    ): List<Long> {
        val all = dao.ingredients()
        val bySeedKey = all.filter { it.seedKey != null }.associateBy { it.seedKey!! }
        val updates = mutableListOf<Pair<SeedIngredient, IngredientEntity>>()
        val additions = mutableListOf<SeedIngredient>()
        for (item in ingredients) {
            val existing = bySeedKey[item.seedKey]
            when {
                existing == null -> additions += item
                !existing.userModified -> updates += item to existing
            }
        }

        // 1. Update unedited ingredients, renaming through placeholders so swaps work.
        val names = resolveNames(all, updates.map { (item, existing) -> existing to item.ingredient.name })
        val renamed = updates.map { it.second }.filter { names.getValue(it.id) != it.name }
        renamed.forEach { dao.updateIngredient(it.copy(name = "$RENAME_PLACEHOLDER${it.id}")) }
        val byName = all.associateByTo(mutableMapOf()) { it.name }
        renamed.forEach { byName.remove(it.name) }
        val written = mutableListOf<Pair<Long, SeedIngredient>>()
        for ((item, existing) in updates) {
            val updated = item.ingredient.copy(
                id = existing.id,
                name = names.getValue(existing.id),
                categoryId = categoryIdFor(item, categoryIds),
                keepStockedMin = existing.keepStockedMin,
            )
            dao.updateIngredient(updated)
            byName[updated.name] = updated
            written += existing.id to item
        }

        // 2. Insert new ingredients, now that renames have freed their names.
        for (item in additions) {
            val holder = byName[item.ingredient.name]
            when {
                holder == null -> {
                    val fromSeed = item.ingredient.copy(id = 0, categoryId = categoryIdFor(item, categoryIds))
                    val id = dao.insertIngredient(fromSeed)
                    byName[fromSeed.name] = fromSeed.copy(id = id)
                    written += id to item
                }
                holder.seedKey == null -> {
                    val adopted = holder.copy(seedKey = item.seedKey, userModified = true)
                    dao.updateIngredient(adopted)
                    byName[holder.name] = adopted
                }
                // Otherwise an edited seeded ingredient holds the name; leave it be.
            }
        }

        // 3. Children. All seeded aliases go before any come back, so one can move.
        written.forEach { (id, _) -> dao.deleteSeededAliases(id) }
        written.forEach { (id, item) -> writeChildren(dao, id, item) }
        return written.map { it.first }
    }

    /**
     * The name each renamed ingredient ends up with: the seed's, unless an
     * ingredient that isn't being renamed holds it, in which case it keeps its
     * current name. Keeping a name can block another rename, so this repeats
     * until nothing changes. Names stay unique because the seed's are unique
     * and so are the current ones.
     */
    private fun resolveNames(
        all: List<IngredientEntity>,
        wanted: List<Pair<IngredientEntity, String>>,
    ): Map<Long, String> {
        val moving = wanted.filter { (existing, name) -> existing.name != name }.toMutableList()
        val fixed = all.map { it.name }.toMutableSet()
        moving.forEach { (existing, _) -> fixed.remove(existing.name) }
        do {
            val blocked = moving.filter { (_, name) -> name in fixed }
            blocked.forEach { (existing, _) -> fixed += existing.name }
            moving -= blocked.toSet()
        } while (blocked.isNotEmpty())
        val result = wanted.associate { (existing, _) -> existing.id to existing.name }.toMutableMap()
        moving.forEach { (existing, name) -> result[existing.id] = name }
        return result
    }

    private fun categoryIdFor(item: SeedIngredient, categoryIds: Map<String, Long>): Long =
        checkNotNull(categoryIds[item.categoryName]) {
            "seed ingredient ${item.seedKey} has unknown category ${item.categoryName}"
        }

    /**
     * Adds the seed's aliases (the caller has already removed the old seeded
     * ones) and replaces the seeded units and nutrition.
     */
    private suspend fun writeChildren(dao: SeedMergeDao, ingredientId: Long, item: SeedIngredient) {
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

    private companion object {
        /** Temporary name while renames are applied; can't clash with a real name. */
        const val RENAME_PLACEHOLDER = "\u0001seed-rename-"
    }
}
