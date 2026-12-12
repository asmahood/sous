package com.asmahood.sous.data.catalog

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientAlias
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.TrackingMode
import kotlinx.coroutines.flow.Flow

/** A category and its ingredients, sorted by name. */
data class CategoryWithIngredients(
    val category: Category,
    val ingredients: List<Ingredient>,
)

/** An ingredient with its category, aliases (sorted) and units (sorted). */
data class IngredientDetail(
    val ingredient: Ingredient,
    val category: Category,
    val aliases: List<IngredientAlias>,
    val units: List<IngredientUnit>,
)

/** One ingredient-specific unit as the edit form holds it: one [unit] is [factor] base units ("clove" = 5 g). */
data class UnitEdit(val unit: String, val factor: Double)

/** What the user says they have of one in-stock batch when the ingredient's tracking changes. */
sealed interface StockCount {
    /** An exact amount in the ingredient's (new) base unit. */
    data class Amount(val amount: Double) : StockCount {
        init {
            require(amount >= 0) { "amount must not be negative, was $amount" }
        }
    }

    data class AtLevel(val level: Level) : StockCount
}

/**
 * An existing ingredient that a new name or alias would duplicate.
 *
 * @property ingredient the existing ingredient to offer instead
 * @property entered the text that collided: the new name or one of the new aliases
 * @property matchedAlias the existing alias it matched, or null if it matched the name
 */
data class DuplicateIngredient(
    val ingredient: Ingredient,
    val entered: String,
    val matchedAlias: String?,
)

sealed interface AddIngredientResult {
    data class Added(val id: Long) : AddIngredientResult

    /** Nothing was saved: the name or an alias names an existing ingredient. */
    data class Duplicate(val duplicate: DuplicateIngredient) : AddIngredientResult
}

/**
 * The catalog's suggestion for the ingredient text of a recipe line.
 *
 * @property best the ingredient to pre-select, or null if nothing is close enough
 * @property candidates a short list for the picker, best first; starts with [best] when there is one
 * @property confident whether [best] is a name or alias equal to the text, with or without descriptors
 *   ("scallions", "large eggs"); false when there is no [best], so the line needs the user to confirm it
 */
data class MatchSuggestion(val best: Ingredient?, val candidates: List<Ingredient>, val confident: Boolean = false)

/** What [CatalogRepository.learnAlias] did with a recipe line's ingredient text. */
sealed interface LearnAliasResult {
    /** The text is now an alias of the ingredient, with id [aliasId]. */
    data class Learned(val aliasId: Long) : LearnAliasResult

    /** Nothing was saved: the text is already the ingredient's name or one of its aliases. */
    data object AlreadyKnown : LearnAliasResult

    /** Nothing was saved: the text is another ingredient's name or alias, which keeps it. */
    data class BelongsToOther(val duplicate: DuplicateIngredient) : LearnAliasResult

    /** Nothing was saved: there is no ingredient with that id. */
    data object NotFound : LearnAliasResult

    /** Nothing was saved: the text is blank or has no letters or digits. */
    data object Blank : LearnAliasResult
}

/** What [CatalogRepository.learnUnit] did with the equivalent the user gave for a recipe line's unit. */
sealed interface LearnUnitResult {
    /** The unit is now one of the ingredient's units, with id [unitId]. */
    data class Learned(val unitId: Long) : LearnUnitResult

    /** Nothing was saved: the ingredient already has a unit by that name, as the unit converter reads names. */
    data object AlreadyKnown : LearnUnitResult

    /** Nothing was saved: there is no ingredient with that id. */
    data object NotFound : LearnUnitResult
}

/** A recipe, by id and name, for showing where an ingredient is used. */
data class RecipeRef(val id: Long, val name: String)

/** Everything that refers to an ingredient and so keeps it from being deleted. */
data class IngredientUsage(
    /** Recipes with a line using it, by name. */
    val recipes: List<RecipeRef> = emptyList(),
    /** Number of inventory items of it, per location; locations without stock are absent. */
    val inventoryItems: Map<Location, Int> = emptyMap(),
    /** Number of grocery list rows naming it (added by the user or in the cart). */
    val groceryItems: Int = 0,
    /** Number of substitutions that use it in their replacement (a substitution using it twice counts once). */
    val substitutions: Int = 0,
) {
    val isUnused: Boolean
        get() = recipes.isEmpty() && inventoryItems.isEmpty() && groceryItems == 0 && substitutions == 0
}

sealed interface DeleteIngredientResult {
    data object Deleted : DeleteIngredientResult

    /** There is no ingredient with that id. */
    data object NotFound : DeleteIngredientResult

    /** Seeded ingredients can't be deleted, only custom ones. */
    data object Seeded : DeleteIngredientResult

    /** Nothing was deleted: the ingredient is still used. */
    data class InUse(val usage: IngredientUsage) : DeleteIngredientResult
}

sealed interface ResetIngredientResult {
    /** The ingredient now has the seed's values. */
    data object Reset : ResetIngredientResult

    /** There is no ingredient with that id. */
    data object NotFound : ResetIngredientResult

    /** A custom ingredient, or a seeded one the user hasn't edited: there is nothing to reset. */
    data object NotResettable : ResetIngredientResult

    /** The bundled seed no longer has the ingredient's `seed_key`, so there are no defaults to restore. */
    data object NotInSeed : ResetIngredientResult

    /**
     * Nothing was saved: the reset changes the tracking mode, or the base unit of an
     * exact-tracked ingredient, while it's in stock. Ask for the current amount or level of
     * each of [batches] and reset again with them.
     *
     * @property trackingMode the tracking mode the reset restores
     * @property baseUnit the base unit the reset restores; amounts are in this unit
     */
    data class NeedsStock(
        val trackingMode: TrackingMode,
        val baseUnit: BaseUnit,
        val batches: List<InventoryItem>,
    ) : ResetIngredientResult

    /**
     * Nothing was saved: another ingredient now holds the seed's name or some of its aliases.
     *
     * @property name the ingredient using the seed's name, or null if it's free
     * @property aliases one entry per seeded alias another ingredient has (as its alias)
     */
    data class Conflict(
        val name: DuplicateIngredient?,
        val aliases: List<DuplicateIngredient>,
    ) : ResetIngredientResult
}

/**
 * The single entry point for catalog reads and writes. Writes keep the
 * ingredient search index in step with ingredients and aliases.
 */
interface CatalogRepository {

    /** Every category in store-section order, each with its ingredients. */
    fun observeCatalog(): Flow<List<CategoryWithIngredients>>

    /**
     * Ingredients whose name or an alias matches [query] by word prefix,
     * ignoring case, accents and singular/plural ("cor" finds Cilantro via
     * "coriander", "tomatoes" finds Tomato). Name matches come first, then
     * alias-only matches, each by name. A blank query matches nothing.
     */
    fun search(query: String): Flow<List<Ingredient>>

    /**
     * The catalog ingredient [ingredientText] most likely names, and a ranked shortlist
     * for the picker, matching names and aliases by the rules of
     * [com.asmahood.sous.engine.search.IngredientMatcher]: "scallions" → Green onion,
     * "large eggs" → Egg, "extra virgin olive oil" → Olive oil. Blank text matches nothing.
     * Only the first two are [MatchSuggestion.confident].
     */
    suspend fun suggestMatch(ingredientText: String): MatchSuggestion

    /** Every ingredient's aliases by ingredient id, each list sorted; ingredients without aliases are absent. */
    fun observeAliases(): Flow<Map<Long, List<String>>>

    /** The ingredient with [id] and its category, aliases and units; null if there is none. */
    fun observeIngredient(id: Long): Flow<IngredientDetail?>

    /**
     * The existing ingredient that [name] would duplicate: one whose name or an
     * alias is the same ignoring case, accents and singular/plural ("tomatoes"
     * duplicates Tomato, "Scallion" duplicates Green onion through its alias).
     * Null if there is none or [name] is blank.
     */
    suspend fun findDuplicate(name: String): DuplicateIngredient?

    /**
     * Saves a new custom ingredient with [aliases], unless its name or one of
     * the aliases duplicates an existing ingredient (see [findDuplicate]), in
     * which case nothing is saved and the existing ingredient is returned.
     * Start from [com.asmahood.sous.engine.catalog.newIngredient] to get the
     * category's defaults, then name one unit if the base unit is each.
     *
     * The name is trimmed. [Ingredient.id], [Ingredient.seedKey] and
     * [Ingredient.userModified] are ignored: the result is always custom.
     * Aliases are stored lowercase with single spaces; blank ones are skipped.
     *
     * @throws IllegalArgumentException if the name is blank, or for the same inconsistencies
     *   [updateIngredient] refuses: a keep-stocked minimum on a level-tracked ingredient or one
     *   that isn't positive; no unit name when the base unit is each; a unit name on any other base unit
     */
    suspend fun addIngredient(ingredient: Ingredient, aliases: List<String> = emptyList()): AddIngredientResult

    /** The in-stock batches of the ingredient with [ingredientId], oldest first. */
    fun observeStock(ingredientId: Long): Flow<List<InventoryItem>>

    /**
     * Saves an edit of the existing ingredient with [Ingredient.id]; does nothing if there is none.
     *
     * - [Ingredient.seedKey], [Ingredient.userModified] and [Ingredient.shelfLifeSource] are not
     *   taken from [ingredient]. A seeded ingredient is marked user-modified when the save changes
     *   anything other than its keep-stocked minimum; changing any shelf-life value makes the
     *   source [com.asmahood.sous.engine.model.ShelfLifeSource.CUSTOM].
     * - Shelf-life changes apply to new stock only: existing batches keep their use-by dates.
     * - [aliases] and [units] are the full lists after the edit; null leaves them as they are.
     *   Kept entries keep whether they were seeded; new ones are the user's. Aliases are stored
     *   lowercase with single spaces, unit names trimmed and lowercase.
     * - When the tracking mode changes, or the base unit of an exact-tracked ingredient changes,
     *   [stock] must give every in-stock batch (by item id) its new [StockCount.Amount] or
     *   [StockCount.AtLevel]. Each batch is converted and an adjust event recorded.
     *
     * @throws IllegalArgumentException if the edit is inconsistent: keep stocked on a level-tracked
     *   ingredient or not positive, a unit name for each-units missing or set for another base unit,
     *   a base-unit change without [units], or a missing or wrong-kind [stock] entry
     * @throws android.database.sqlite.SQLiteConstraintException if the new name or an alias is
     *   already taken; nothing is saved
     */
    suspend fun updateIngredient(
        ingredient: Ingredient,
        aliases: List<String>? = null,
        units: List<UnitEdit>? = null,
        stock: Map<Long, StockCount> = emptyMap(),
    )

    /**
     * Restores the edited seeded ingredient with [id] to the bundled seed's values; only
     * ingredients with [Ingredient.canResetToDefault] can be reset.
     *
     * - Every seeded field is restored, including the category and shelf-life source, and
     *   [Ingredient.userModified] is cleared. The id and the keep-stocked minimum are kept (the
     *   minimum is the user's own setting, not a seeded value), unless the seed is level-tracked,
     *   which can't be kept stocked.
     * - The seed's aliases and units replace the seeded ones, so seeded entries the user removed
     *   come back and edited unit factors are restored.
     * - The user's own aliases and units (learned from recipes or added in the edit form; the
     *   catalog doesn't tell them apart) are kept, except a unit with the same name as a seeded
     *   one, which the seed's replaces. When the reset changes the base unit, the user's units are
     *   dropped too: their factors are in the old base unit.
     * - The seed's nutrition is restored: a CNF link or values the user set
     *   ([com.asmahood.sous.engine.model.NutritionSource.USER]) are replaced by the seeded link, or
     *   removed if the seed has none.
     * - When the reset changes the tracking mode, or an exact-tracked base unit, while the
     *   ingredient is in stock, [stock] must give every batch its new count, as for
     *   [updateIngredient]. Without them the result is [ResetIngredientResult.NeedsStock].
     *
     * - The reset is refused with [ResetIngredientResult.Conflict] if the seed's name or a seeded
     *   alias is the same as another ingredient's name or alias, by the rule [findDuplicate] uses.
     *
     * Nothing is saved unless the result is [ResetIngredientResult.Reset].
     *
     * @throws IllegalArgumentException if a [stock] entry is the wrong kind
     */
    suspend fun resetIngredient(id: Long, stock: Map<Long, StockCount> = emptyMap()): ResetIngredientResult

    /** Everything that uses the ingredient with [id]; [IngredientUsage.isUnused] if nothing does. */
    suspend fun getUsage(id: Long): IngredientUsage

    /**
     * Deletes the custom ingredient with [id] with its aliases, units and
     * nutrition, provided no recipe, inventory item, grocery item or
     * substitution uses it. Otherwise nothing changes and the result says why.
     *
     * Substitutions *for* the ingredient (replacing it) are deleted with it,
     * user-made ones included: with no recipe left using the ingredient they
     * can never apply. Only substitutions that use it as a replacement block
     * the delete.
     */
    suspend fun deleteIngredient(id: Long): DeleteIngredientResult

    /**
     * Adds [alias] to the ingredient with [ingredientId], stored lowercase with single spaces.
     *
     * @return the new alias's id
     * @throws IllegalArgumentException if [alias] is blank
     * @throws android.database.sqlite.SQLiteConstraintException if the alias is already taken
     */
    suspend fun addAlias(ingredientId: Long, alias: String): Long

    /**
     * Saves [text], the ingredient text of a recipe line whose suggested match the user changed,
     * as an alias of the ingredient with [ingredientId], so the next recipe with that text matches
     * it ("scallions" → Green onion). Stored lowercase with single spaces, as the user's own alias:
     * it survives seed updates and Reset to default, and doesn't mark a seeded ingredient
     * user-modified. The search index is updated.
     *
     * Nothing is saved if the text is already the ingredient's name or alias, or another
     * ingredient's, by the rule [findDuplicate] uses (ignoring case, accents and singular/plural).
     * Never throws for any of these, so a recipe save can call it for every corrected line.
     */
    suspend fun learnAlias(ingredientId: Long, text: String): LearnAliasResult

    /**
     * Saves [unit] as the user's own unit of the ingredient with [ingredientId], worth [factor] of its
     * base unit ("cup" = 90 g of broccoli), so recipe lines in that unit convert. This is the answer to
     * the recipe form's "1 cup ≈ ___ g". Stored trimmed and lowercase, not seeded: it survives seed
     * updates and Reset to default (unless the reset changes the base unit), and doesn't mark a seeded
     * ingredient user-modified.
     *
     * Nothing is saved if the ingredient already has a unit with the same name as
     * [com.asmahood.sous.engine.units.UnitNames.normalise] reads it ("cups" is "cup", "tablespoon" is
     * "tbsp"); the existing factor is kept.
     *
     * @throws IllegalArgumentException if [unit] is blank or [factor] isn't positive and finite
     */
    suspend fun learnUnit(ingredientId: Long, unit: String, factor: Double): LearnUnitResult

    /**
     * Removes the alias with [aliasId]. Does nothing if there is none. Removing a seeded alias
     * marks its ingredient user-modified, so seed updates don't bring it back.
     */
    suspend fun removeAlias(aliasId: Long)
}
