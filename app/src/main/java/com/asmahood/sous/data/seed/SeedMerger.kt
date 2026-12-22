package com.asmahood.sous.data.seed

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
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
 *   An always-on-hand seed (Water) also makes the adopted ingredient always on hand
 *   (and drops its keep-stocked level), so a custom Water stops needing stock, and adds
 *   the seed's aliases where free. It adopts a custom ingredient named like it in any
 *   case, or named like (or with an alias like) its name or one of its aliases.
 * - Names stay unique: an unedited ingredient keeps its current name if the
 *   seed renames it to one an ingredient outside the rename holds (custom or
 *   edited). Renames among seeded ingredients, including swaps, all apply.
 * - A new seeded ingredient whose name an edited seeded ingredient holds is
 *   skipped.
 * - Cuisines are inserted by name, skipping any a cuisine already has ignoring case (a
 *   custom one the user added first stays custom).
 * - Seeded ingredients that a later seed drops are left in place.
 * - Search rows are rebuilt for every ingredient the merge wrote.
 * - Substitutions match by `seed_key`. New ones are inserted; unedited ones
 *   (source SEED, not hidden) take the seed's values and parts, keeping their
 *   id so meals that chose them still point at them. Ones the user edited
 *   (source USER) or hid are never touched. One whose ingredient or any part's
 *   ingredient isn't in the database is skipped. Ones a later seed drops are
 *   left in place.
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
        val substitutions = seed.substitutions()
        database.withTransaction {
            val categoryIds = mergeCategories(dao, categories)
            val touched = mergeIngredients(dao, ingredients, categoryIds)
            val cuisineNames = dao.cuisineNames()
            dao.insertCuisines(
                cuisines.filter { name -> cuisineNames.none { it.equals(name, ignoreCase = true) } }
                    .map { CuisineEntity(name = it, isSeeded = true) },
            )
            database.ingredientSearchDao().rebuild(touched)
            mergeSubstitutions(dao, substitutions)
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
        val adopted = mutableListOf<Pair<Long, SeedIngredient>>()
        var customAliases: Map<Long, List<String>>? = null
        for (item in additions) {
            val alwaysOnHand = item.ingredient.trackingMode == TrackingMode.ALWAYS_ON_HAND
            val holder = byName[item.ingredient.name] ?: if (alwaysOnHand) {
                val aliases = customAliases ?: dao.aliases().groupBy({ it.ingredientId }, { it.alias.lowercase() })
                customAliases = aliases
                customHolder(item, byName.values, aliases)
            } else {
                null
            }
            when {
                holder == null -> {
                    val fromSeed = item.ingredient.copy(id = 0, categoryId = categoryIdFor(item, categoryIds))
                    val id = dao.insertIngredient(fromSeed)
                    byName[fromSeed.name] = fromSeed.copy(id = id)
                    written += id to item
                }
                holder.seedKey == null -> {
                    // An always-on-hand seed (Water) brings that with it: a custom Water the user had to
                    // stock is the case it exists for. Everything else of theirs stays; the seed's
                    // aliases are added where free, so "boiling water" links to it.
                    val adoptedHolder = holder.copy(
                        seedKey = item.seedKey,
                        userModified = true,
                        trackingMode = if (alwaysOnHand) TrackingMode.ALWAYS_ON_HAND else holder.trackingMode,
                        keepStockedMin = if (alwaysOnHand) null else holder.keepStockedMin,
                    )
                    dao.updateIngredient(adoptedHolder)
                    byName[holder.name] = adoptedHolder
                    if (alwaysOnHand) adopted += holder.id to item
                }
                // Otherwise an edited seeded ingredient holds the name; leave it be.
            }
        }

        // 3. Children. All seeded aliases go before any come back, so one can move.
        written.forEach { (id, _) -> dao.deleteSeededAliases(id) }
        written.forEach { (id, item) -> writeChildren(dao, id, item) }
        // An adopted always-on-hand ingredient gets the seed's aliases where free (its own stay).
        adopted.forEach { (id, item) ->
            dao.insertAliases(item.aliases.map { IngredientAliasEntity(ingredientId = id, alias = it, isSeeded = true) })
        }
        return written.map { it.first } + adopted.map { it.first }
    }

    /**
     * The custom ingredient an always-on-hand seed [item] (Water) adopts when none has its exact
     * name: one named like it in any case ("water"), else one named like one of its aliases
     * ("Tap water"), else one with its name or one of its aliases as an alias of its own. The
     * lowest id wins within a tier; null if none.
     */
    private fun customHolder(
        item: SeedIngredient,
        ingredients: Collection<IngredientEntity>,
        aliases: Map<Long, List<String>>,
    ): IngredientEntity? {
        val custom = ingredients.filter { it.seedKey == null }.sortedBy { it.id }
        val name = item.ingredient.name.lowercase()
        val names = setOf(name) + item.aliases.map { it.lowercase() }
        return custom.firstOrNull { it.name.lowercase() == name }
            ?: custom.firstOrNull { it.name.lowercase() in names }
            ?: custom.firstOrNull { ingredient -> aliases[ingredient.id].orEmpty().any { it in names } }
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

    /** Runs after the ingredients, so seed_keys map to the merged ingredient ids. */
    private suspend fun mergeSubstitutions(dao: SeedMergeDao, substitutions: List<SeedSubstitution>) {
        val ingredientIds = dao.ingredients().filter { it.seedKey != null }.associate { it.seedKey!! to it.id }
        val existing = dao.seededSubstitutions().associateBy { it.seedKey!! }
        for (item in substitutions) {
            val ingredientId = ingredientIds[item.ingredientSeedKey] ?: continue
            val partIds = item.parts.map { ingredientIds[it.ingredientSeedKey] }
            if (partIds.any { it == null }) continue
            val current = existing[item.seedKey]
            val fromSeed = SubstitutionEntity(
                ingredientId = ingredientId,
                originalAmount = item.originalAmount,
                originalUnit = item.originalUnit,
                twoWay = item.twoWay,
                note = item.note,
                source = SubstitutionSource.SEED,
                seedKey = item.seedKey,
                hidden = false,
            )
            val id = when {
                current == null -> dao.insertSubstitution(fromSeed)
                current.source == SubstitutionSource.SEED && !current.hidden -> {
                    dao.updateSubstitution(fromSeed.copy(id = current.id))
                    dao.deleteSubstitutionParts(current.id)
                    current.id
                }
                else -> continue
            }
            dao.insertSubstitutionParts(
                item.parts.zip(partIds) { part, partId ->
                    SubstitutionPartEntity(
                        substitutionId = id,
                        ingredientId = partId!!,
                        amount = part.amount,
                        unit = part.unit,
                    )
                },
            )
        }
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
