package com.asmahood.sous.data.catalog

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.mapper.toEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.seed.SeedDatabase
import com.asmahood.sous.data.seed.SeedIngredient
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.search.CatalogEntry
import com.asmahood.sous.engine.search.IngredientMatcher
import com.asmahood.sous.engine.search.IngredientName
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.search.IngredientQuery
import com.asmahood.sous.engine.units.UnitNames
import java.time.Clock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** [CatalogRepository] backed by the Room database. */
@Singleton
class OfflineCatalogRepository @Inject constructor(
    private val db: SousDatabase,
    private val seed: SeedDatabase,
    private val clock: Clock,
) : CatalogRepository {

    private val categoryDao = db.categoryDao()
    private val ingredientDao = db.ingredientDao()
    private val aliasDao = db.ingredientAliasDao()
    private val unitDao = db.ingredientUnitDao()
    private val inventoryItemDao = db.inventoryItemDao()
    private val inventoryEventDao = db.inventoryEventDao()
    private val searchDao = db.ingredientSearchDao()
    private val usageDao = db.ingredientUsageDao()
    private val seedMergeDao = db.seedMergeDao()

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

    override suspend fun suggestMatch(ingredientText: String): MatchSuggestion {
        if (ingredientText.isBlank()) return MatchSuggestion(null, emptyList())
        val (ingredients, aliases) = db.withTransaction { ingredientDao.getAll() to aliasDao.getAll() }
        val entries = ingredients.map { CatalogEntry(it.id, it.name, isAlias = false) } +
            aliases.map { CatalogEntry(it.ingredientId, it.alias, isAlias = true) }
        val match = IngredientMatcher.match(ingredientText, entries)
        val byId = ingredients.associateBy { it.id }
        val candidates = match.rankedIds.mapNotNull { byId[it]?.toModel() }
        val best = candidates.firstOrNull { it.id == match.bestId }
        return MatchSuggestion(best = best, candidates = candidates, confident = best != null && match.confident)
    }

    override suspend fun findDuplicate(name: String): DuplicateIngredient? =
        db.withTransaction { findDuplicates(listOf(name)) }

    override suspend fun addIngredient(ingredient: Ingredient, aliases: List<String>): AddIngredientResult {
        val name = ingredient.name.trim()
        require(name.isNotEmpty()) { "name is blank" }
        validate(ingredient)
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
        val catalog = NameIndex(ingredientDao.getAll(), aliasDao.getAll())
        return wanted.firstNotNullOfOrNull { catalog.duplicateOf(it) }
    }

    /**
     * Ingredient names and aliases to check new ones against with [IngredientName.same]: names
     * first, then aliases, each in id order.
     */
    private class NameIndex(ingredients: List<IngredientEntity>, aliases: List<IngredientAliasEntity>) {
        private val ingredients = ingredients.sortedBy { it.id }
        private val byId = ingredients.associateBy { it.id }
        private val aliases = aliases.filter { it.ingredientId in byId }.sortedBy { it.id }

        /** The ingredient whose name or alias is the same as [entered], or null if none is. */
        fun duplicateOf(entered: String): DuplicateIngredient? {
            ingredients.firstOrNull { IngredientName.same(entered, it.name) }?.let {
                return DuplicateIngredient(it.toModel(), entered, matchedAlias = null)
            }
            return aliases.firstOrNull { IngredientName.same(entered, it.alias) }?.let {
                DuplicateIngredient(byId.getValue(it.ingredientId).toModel(), entered, matchedAlias = it.alias)
            }
        }
    }

    override fun observeStock(ingredientId: Long): Flow<List<InventoryItem>> =
        inventoryItemDao.observeForIngredient(ingredientId).map { rows -> rows.map { it.toModel() } }

    override suspend fun updateIngredient(
        ingredient: Ingredient,
        aliases: List<String>?,
        units: List<UnitEdit>?,
        stock: Map<Long, StockCount>,
    ) = db.withTransaction {
        val stored = ingredientDao.getById(ingredient.id) ?: return@withTransaction
        validate(ingredient)
        val baseUnitChanged = ingredient.baseUnit != stored.baseUnit
        require(!baseUnitChanged || units != null) { "a base-unit change needs the units in the new base unit" }

        val edited = ingredient.toEntity().let {
            it.copy(
                seedKey = stored.seedKey,
                userModified = stored.userModified,
                shelfLifeSource = if (it.shelfLife() == stored.shelfLife()) stored.shelfLifeSource else ShelfLifeSource.CUSTOM,
            )
        }
        convertStock(stored, edited, stock)
        val aliasesChanged = aliases != null && replaceAliases(stored.id, aliases)
        val unitsChanged = units != null && replaceUnits(stored.id, units)
        val fieldsChanged = edited.copy(keepStockedMin = stored.keepStockedMin) != stored
        val modified = stored.userModified ||
            (stored.seedKey != null && (fieldsChanged || aliasesChanged || unitsChanged))
        ingredientDao.update(edited.copy(userModified = modified))
        searchDao.rebuild(listOf(stored.id))
    }

    /**
     * Converts the in-stock batches when the tracking mode, or an exact-tracked base unit,
     * changes. Each converted batch gets an adjust event with its old state, under one action id.
     */
    private suspend fun convertStock(stored: IngredientEntity, edited: IngredientEntity, stock: Map<Long, StockCount>) {
        val items = batchesToConvert(stored, edited)
        if (items.isEmpty()) return
        val toExact = edited.trackingMode == TrackingMode.EXACT
        val toLevel = !toExact

        val converted = items.map { item ->
            when (val count = stock[item.id]) {
                is StockCount.Amount -> {
                    require(toExact) { "batch ${item.id} needs a level, not an amount" }
                    item.copy(amount = count.amount, level = null)
                }
                is StockCount.AtLevel -> {
                    require(toLevel) { "batch ${item.id} needs an amount, not a level" }
                    item.copy(amount = null, level = count.level)
                }
                null -> throw IllegalArgumentException("batch ${item.id} needs its current ${if (toExact) "amount" else "level"}")
            }
        }
        val now = clock.instant()
        val actionId = UUID.randomUUID().toString()
        converted.forEach { inventoryItemDao.update(it) }
        inventoryEventDao.insertAll(
            items.zip(converted) { before, after ->
                // The old state was a level or an amount in another base unit, which isn't
                // comparable: the change is the whole new amount.
                InventoryEventEntity(
                    occurredAt = now,
                    type = EventType.ADJUST,
                    inventoryItemId = before.id,
                    ingredientId = stored.id,
                    mealId = null,
                    amountDelta = after.amount,
                    levelAfter = after.level,
                    locationFrom = null,
                    locationTo = null,
                    discardReason = null,
                    wasUseSoon = false,
                    itemSnapshot = before.toModel(),
                    actionId = actionId,
                )
            },
        )
    }

    /**
     * The in-stock batches that need a new count when [stored] becomes [edited]: all of them when
     * the tracking mode changes, or the base unit of an exact-tracked ingredient; otherwise none.
     * Always on hand leaves batches as they are, so turning it on needs none, and turning it off
     * needs only the batches whose amount or level doesn't fit the new mode (or all, for an exact
     * one in a new base unit).
     */
    private suspend fun batchesToConvert(stored: IngredientEntity, edited: IngredientEntity): List<InventoryItemEntity> {
        if (edited.trackingMode == TrackingMode.ALWAYS_ON_HAND) return emptyList()
        if (stored.trackingMode == TrackingMode.ALWAYS_ON_HAND) {
            val batches = inventoryItemDao.getForIngredient(stored.id)
            return batches.filter { !fitsAfterAlwaysOnHand(it.amount, it.level, edited.trackingMode, stored.baseUnit == edited.baseUnit) }
        }
        val toExact = edited.trackingMode == TrackingMode.EXACT &&
            (stored.trackingMode != TrackingMode.EXACT || stored.baseUnit != edited.baseUnit)
        val toLevel = edited.trackingMode == TrackingMode.LEVEL && stored.trackingMode != TrackingMode.LEVEL
        if (!toExact && !toLevel) return emptyList()
        return inventoryItemDao.getForIngredient(stored.id)
    }

    override suspend fun resetIngredient(id: Long, stock: Map<Long, StockCount>): ResetIngredientResult {
        val seedKey = when (val current = ingredientDao.getById(id)) {
            null -> return ResetIngredientResult.NotFound
            else -> if (current.toModel().canResetToDefault) current.seedKey!! else return ResetIngredientResult.NotResettable
        }
        // File IO, so outside the transaction.
        val defaults = seed.ingredient(seedKey) ?: return ResetIngredientResult.NotInSeed
        return db.withTransaction { reset(id, defaults, stock) }
    }

    private suspend fun reset(id: Long, defaults: SeedIngredient, stock: Map<Long, StockCount>): ResetIngredientResult {
        // Checked again: the ingredient may have changed while the seed was read.
        val stored = ingredientDao.getById(id) ?: return ResetIngredientResult.NotFound
        if (stored.seedKey != defaults.seedKey || !stored.userModified) return ResetIngredientResult.NotResettable

        val categoryId = seedMergeDao.categories().firstOrNull { it.name == defaults.categoryName }?.id
        checkNotNull(categoryId) { "seed ingredient ${defaults.seedKey} has unknown category ${defaults.categoryName}" }
        val restored = defaults.ingredient.copy(
            id = stored.id,
            categoryId = categoryId,
            keepStockedMin = stored.keepStockedMin.takeIf { defaults.ingredient.trackingMode == TrackingMode.EXACT },
            seedKey = stored.seedKey,
            userModified = false,
        )

        resetConflict(stored, defaults)?.let { return it }
        val batches = batchesToConvert(stored, restored)
        if (batches.any { it.id !in stock }) {
            return ResetIngredientResult.NeedsStock(restored.trackingMode, restored.baseUnit, batches.map { it.toModel() })
        }

        convertStock(stored, restored, stock)
        ingredientDao.update(restored)
        resetAliases(id, defaults.aliases)
        resetUnits(id, defaults, keepOwn = restored.baseUnit == stored.baseUnit)
        resetNutrition(id, defaults)
        searchDao.rebuild(listOf(id))
        return ResetIngredientResult.Reset
    }

    /**
     * A [ResetIngredientResult.Conflict] if the seed's name or a seeded alias is the same as
     * another ingredient's name or alias, by the rule [findDuplicates] uses.
     */
    private suspend fun resetConflict(stored: IngredientEntity, defaults: SeedIngredient): ResetIngredientResult.Conflict? {
        val others = NameIndex(
            ingredientDao.getAll().filter { it.id != stored.id },
            aliasDao.getAll().filter { it.ingredientId != stored.id },
        )
        val name = others.duplicateOf(defaults.ingredient.name)
        val aliases = defaults.aliases.sorted().mapNotNull { others.duplicateOf(it) }
        if (name == null && aliases.isEmpty()) return null
        return ResetIngredientResult.Conflict(name, aliases)
    }

    /** Makes the seeded aliases exactly [seeded], keeping the user's; one the user re-added becomes seeded again. */
    private suspend fun resetAliases(ingredientId: Long, seeded: List<String>) {
        val wanted = seeded.toSet()
        val current = aliasDao.getForIngredient(ingredientId)
        current.filter { it.isSeeded && it.alias !in wanted || !it.isSeeded && it.alias in wanted }
            .forEach { aliasDao.delete(it) }
        val kept = current.filter { it.isSeeded && it.alias in wanted }.map { it.alias }.toSet()
        aliasDao.insertAll((wanted - kept).map { IngredientAliasEntity(ingredientId = ingredientId, alias = it, isSeeded = true) })
    }

    /**
     * Makes the seeded units exactly the seed's. The user's are kept if [keepOwn], except any with
     * the same name (as the unit converter reads it) as a seeded one; otherwise they're dropped,
     * since their factors are in a base unit the ingredient no longer has.
     */
    private suspend fun resetUnits(ingredientId: Long, defaults: SeedIngredient, keepOwn: Boolean) {
        val seededNames = defaults.units.map { UnitNames.normalise(it.unit) }.toSet()
        unitDao.getForIngredient(ingredientId)
            .filter { !keepOwn || it.isSeeded || UnitNames.normalise(it.unit) in seededNames }
            .forEach { unitDao.delete(it) }
        unitDao.insertAll(
            defaults.units.map {
                IngredientUnitEntity(ingredientId = ingredientId, unit = it.unit, factor = it.factor, isSeeded = true)
            },
        )
    }

    /** Restores the seed's nutrition, unless the user entered or linked their own. */
    private suspend fun resetNutrition(ingredientId: Long, defaults: SeedIngredient) {
        // The user's own link or values go too: Reset to default restores the seeded link.
        val current = seedMergeDao.nutrition(ingredientId)
        when (val nutrition = defaults.nutrition) {
            null -> if (current != null) seedMergeDao.deleteNutrition(ingredientId)
            else -> seedMergeDao.upsertNutrition(nutrition.copy(ingredientId = ingredientId))
        }
    }

    /** Makes the ingredient's aliases exactly [wanted]. Returns true if anything changed. */
    private suspend fun replaceAliases(ingredientId: Long, wanted: List<String>): Boolean {
        val target = wanted.map(::normaliseAlias).filter { it.isNotEmpty() }.toSet()
        val current = aliasDao.getForIngredient(ingredientId)
        val removed = current.filter { it.alias !in target }
        val added = target - current.map { it.alias }.toSet()
        removed.forEach { aliasDao.delete(it) }
        aliasDao.insertAll(added.map { IngredientAliasEntity(ingredientId = ingredientId, alias = it, isSeeded = false) })
        return removed.isNotEmpty() || added.isNotEmpty()
    }

    /** Makes the ingredient's units exactly [wanted]. Returns true if anything changed. */
    private suspend fun replaceUnits(ingredientId: Long, wanted: List<UnitEdit>): Boolean {
        val target = wanted.associate { edit ->
            val name = normaliseUnit(edit.unit)
            require(name.isNotEmpty()) { "unit name is blank" }
            // Validates the factor.
            IngredientUnit(ingredientId = ingredientId, unit = name, factor = edit.factor)
            name to edit.factor
        }
        // Distinct as the unit converter reads them: "cloves" is "clove", "tablespoon" is "tbsp".
        require(wanted.map { UnitNames.normalise(it.unit) }.toSet().size == wanted.size) {
            "unit names must be distinct: ${wanted.map { it.unit }}"
        }
        val current = unitDao.getForIngredient(ingredientId).associateBy { it.unit }
        var changed = false
        current.values.filter { it.unit !in target }.forEach {
            unitDao.delete(it)
            changed = true
        }
        target.forEach { (name, factor) ->
            val existing = current[name]
            when {
                existing == null -> unitDao.insert(IngredientUnitEntity(ingredientId = ingredientId, unit = name, factor = factor, isSeeded = false))
                existing.factor != factor -> unitDao.update(existing.copy(factor = factor))
                else -> return@forEach
            }
            changed = true
        }
        return changed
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

    override suspend fun learnAlias(ingredientId: Long, text: String): LearnAliasResult {
        val alias = normaliseAlias(text)
        // Wordless text ("-", "…") matches nothing, so it would be useless as an alias and never seen as known.
        if (IngredientQuery.words(alias).isEmpty()) return LearnAliasResult.Blank
        return db.withTransaction {
            if (ingredientDao.getById(ingredientId) == null) return@withTransaction LearnAliasResult.NotFound
            val (own, others) = ingredientDao.getAll().partition { it.id == ingredientId }
            val (ownAliases, otherAliases) = aliasDao.getAll().partition { it.ingredientId == ingredientId }
            // Check this ingredient first, so text that matches it and also another ingredient counts as known, not as the other's.
            if (NameIndex(own, ownAliases).duplicateOf(alias) != null) return@withTransaction LearnAliasResult.AlreadyKnown
            NameIndex(others, otherAliases).duplicateOf(alias)?.let {
                return@withTransaction LearnAliasResult.BelongsToOther(it)
            }
            val id = aliasDao.insert(IngredientAliasEntity(ingredientId = ingredientId, alias = alias, isSeeded = false))
            searchDao.rebuild(listOf(ingredientId))
            LearnAliasResult.Learned(id)
        }
    }

    override suspend fun learnUnit(ingredientId: Long, unit: String, factor: Double): LearnUnitResult {
        val name = normaliseUnit(unit)
        val key = UnitNames.normalise(name)
        require(key != null) { "unit name is blank" }
        require(factor.isFinite() && factor > 0) { "factor must be positive and finite, was $factor" }
        return db.withTransaction {
            if (ingredientDao.getById(ingredientId) == null) return@withTransaction LearnUnitResult.NotFound
            val known = unitDao.getForIngredient(ingredientId).any { UnitNames.normalise(it.unit) == key }
            if (known) return@withTransaction LearnUnitResult.AlreadyKnown
            val id = unitDao.insert(IngredientUnitEntity(ingredientId = ingredientId, unit = name, factor = factor, isSeeded = false))
            LearnUnitResult.Learned(id)
        }
    }

    override suspend fun removeAlias(aliasId: Long) = db.withTransaction {
        val alias = aliasDao.getById(aliasId) ?: return@withTransaction
        aliasDao.delete(alias)
        if (alias.isSeeded) {
            val owner = ingredientDao.getById(alias.ingredientId)
            if (owner != null && owner.seedKey != null && !owner.userModified) {
                ingredientDao.update(owner.copy(userModified = true))
            }
        }
        searchDao.rebuild(listOf(alias.ingredientId))
    }

    private companion object {
        val BY_NAME: Comparator<Ingredient> = compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }

        fun normaliseUnit(unit: String): String = normaliseAlias(unit)

        fun validate(ingredient: Ingredient) {
            ingredient.keepStockedMin?.let { min ->
                require(ingredient.trackingMode == TrackingMode.EXACT) { "only exact-tracked ingredients can be kept stocked" }
                require(min > 0) { "keep-stocked minimum must be positive, was $min" }
            }
            if (ingredient.baseUnit == BaseUnit.EACH) {
                require(!ingredient.eachUnitName.isNullOrBlank()) { "an each-unit ingredient needs its unit name" }
            } else {
                require(ingredient.eachUnitName == null) { "only each-unit ingredients have a unit name" }
            }
        }

        /** The values a shelf-life edit changes. */
        fun IngredientEntity.shelfLife() =
            listOf(pantryDays, fridgeDays, freezerDays, openedDays, openedLocation, neverExpires)

        /** Same rule as the seed build: lowercase, single spaces. */
        fun normaliseAlias(alias: String): String = alias.trim().split(Regex("\\s+")).joinToString(" ").lowercase()
    }
}

/**
 * Whether a batch of an always-on-hand ingredient (an [amount] or a [level], as it was kept)
 * still holds once the ingredient is tracked as [mode]: an amount for exact tracking in the same
 * base unit ([sameUnit]), or a level for level tracking.
 */
internal fun fitsAfterAlwaysOnHand(amount: Double?, level: Level?, mode: TrackingMode, sameUnit: Boolean): Boolean =
    when (mode) {
        TrackingMode.EXACT -> amount != null && sameUnit
        TrackingMode.LEVEL -> level != null
        TrackingMode.ALWAYS_ON_HAND -> true
    }

