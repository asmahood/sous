package com.asmahood.sous.engine.grocery

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.GroceryCartEntry
import com.asmahood.sous.engine.model.GroceryDismissal
import com.asmahood.sous.engine.model.GroceryManualItem
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames

/**
 * Puts the grocery list together from the auto items and the user's overlays
 * (#25 AC6, #26, #27 AC1/AC3, #33 AC3).
 *
 * - Merging: each ingredient is one row, its auto item plus every manual item
 *   for it. Manual amounts that convert to the base unit add to the auto
 *   amount; the rest stay separate, summed per unit ("1.2 kg + 2 cups").
 *   Plain text items are a row each. Manual items for an ingredient missing
 *   from the catalog are left out.
 * - Dismissals: a dismissed auto item stays hidden until its need changes:
 *   a meal planned after the dismissal needs it, its amount grows past the
 *   dismissed shortfall, or a staple's level drops below the dismissed one.
 *   A need that shrinks stays hidden. A dismissal is stale once its item
 *   shows again or there's no auto item for it. Manual items for the
 *   ingredient still show.
 * - Cart: a cart entry for an ingredient, or for one of its manual items,
 *   puts the ingredient's row in the cart, even with nothing left to buy; an
 *   entry for a plain text item puts that item in the cart. In cart is in
 *   ticking order. Entries for a missing manual item or ingredient are stale.
 * - Grouping: rows still to buy go under their ingredient's category, in the
 *   order of the given categories. Plain text goes under the category named
 *   Other; ingredients of unknown categories, and plain text when there's no
 *   Other category, go in a trailing group without a category. Within a
 *   group, rows are by name (ignoring case), ingredients first, then id.
 *
 * The result depends only on the inputs.
 */
object GroceryListAssembler {

    /** The category plain text items go under, matched by name ignoring case. */
    const val OTHER_CATEGORY_NAME = "Other"

    private const val EPSILON = 1e-9

    fun assemble(
        auto: GroceryAutoItems,
        manualItems: List<GroceryManualItem>,
        cartEntries: List<GroceryCartEntry>,
        dismissals: List<GroceryDismissal>,
        categories: List<Category>,
        ingredients: List<Ingredient>,
        units: Map<Long, List<IngredientUnit>> = emptyMap(),
    ): GroceryList {
        val catalog = ingredients.associateBy { it.id }
        val autoById = auto.items.associateBy { it.ingredient.id }
        val dismissalById = dismissals.associateBy { it.ingredientId }

        val visibleAuto = auto.items.filter { item ->
            dismissalById[item.ingredient.id]?.let { stillHides(it, item) } != true
        }.associateBy { it.ingredient.id }
        val staleDismissals = dismissals
            .filter { d -> autoById[d.ingredientId]?.let { stillHides(d, it) } != true }
            .map { it.ingredientId }
            .distinct()
            .sorted()

        fun ingredientOf(id: Long): Ingredient? = autoById[id]?.ingredient ?: catalog[id]

        val sortedManual = manualItems.sortedWith(compareBy({ it.createdAt }, { it.id }))
        val manualById = sortedManual.associateBy { it.id }
        val manualByIngredient = sortedManual
            .filter { it.ingredientId != null && ingredientOf(it.ingredientId) != null }
            .groupBy { it.ingredientId!! }

        val cartByIngredient = mutableMapOf<Long, MutableList<GroceryCartEntry>>()
        val cartByText = mutableMapOf<Long, MutableList<GroceryCartEntry>>()
        val staleCart = mutableListOf<Long>()
        for (entry in cartEntries.sortedWith(compareBy({ it.tickedAt }, { it.id }))) {
            val manual = entry.manualItemId?.let { manualById[it] }
            val ingredientId = entry.ingredientId ?: manual?.ingredientId
            when {
                ingredientId != null && ingredientOf(ingredientId) != null ->
                    cartByIngredient.getOrPut(ingredientId) { mutableListOf() } += entry
                manual?.text != null -> cartByText.getOrPut(manual.id) { mutableListOf() } += entry
                else -> staleCart += entry.id
            }
        }

        val ingredientIds = (visibleAuto.keys + manualByIngredient.keys + cartByIngredient.keys).sorted()
        val rows = ingredientIds.map { id ->
            val ingredient = ingredientOf(id)!!
            val autoItem = visibleAuto[id]
            val manual = manualByIngredient[id].orEmpty()
            val entries = cartByIngredient[id].orEmpty()
            GroceryListItem.IngredientItem(
                ingredient = ingredient,
                auto = autoItem,
                manualItems = manual,
                amounts = ingredientAmounts(
                    ingredient,
                    base = autoItem?.amount,
                    parts = manual.mapNotNull { m -> m.amount?.let { it to m.unit } },
                    units = units[id].orEmpty(),
                ),
                cartEntries = entries,
                bought = ingredientAmounts(
                    ingredient,
                    base = null,
                    parts = entries.mapNotNull { e -> e.amountBought?.let { it to e.unit } },
                    units = units[id].orEmpty(),
                ),
            )
        } + sortedManual.filter { it.text != null }.map { manual ->
            val entries = cartByText[manual.id].orEmpty()
            GroceryListItem.TextItem(
                manualItem = manual,
                amounts = textAmounts(listOfNotNull(manual.amount?.let { it to manual.unit })),
                cartEntries = entries,
                bought = textAmounts(entries.mapNotNull { e -> e.amountBought?.let { it to e.unit } }),
            )
        }

        val (ticked, toBuy) = rows.partition { it.inCart }
        return GroceryList(
            groups = group(toBuy, categories),
            inCart = ticked.sortedWith(compareBy<GroceryListItem> { it.cartEntries.first().tickedAt }.then(rowOrder)),
            substitutions = auto.substitutions,
            staleDismissals = staleDismissals,
            staleCartEntryIds = staleCart.sorted(),
        )
    }

    /** True while [dismissal] still hides [item]: its need hasn't changed (grown or new meal). */
    private fun stillHides(dismissal: GroceryDismissal, item: GroceryAutoItem): Boolean {
        if (item.sources.any { it.mealCreatedAt.isAfter(dismissal.dismissedAt) }) return false
        val amount = item.amount ?: 0.0
        val level = item.stapleLevel
        val dismissedShortfall = dismissal.dismissedShortfall
        return if (dismissedShortfall != null) {
            level == null && amount <= dismissedShortfall + EPSILON
        } else {
            level != null && level <= dismissal.dismissedLevel!! && amount <= EPSILON
        }
    }

    private fun group(rows: List<GroceryListItem>, categories: List<Category>): List<GroceryGroup> {
        val known = categories.map { it.id }.toSet()
        val other = categories.firstOrNull { it.name.equals(OTHER_CATEGORY_NAME, ignoreCase = true) }
        val byCategory = rows.groupBy { row ->
            when (row) {
                is GroceryListItem.IngredientItem -> row.ingredient.categoryId.takeIf { it in known }
                is GroceryListItem.TextItem -> other?.id
            }
        }
        val ordered = categories.distinctBy { it.id }.map { it to byCategory[it.id] } + (null to byCategory[null])
        return ordered.mapNotNull { (category, items) ->
            items?.let { GroceryGroup(category, it.sortedWith(rowOrder)) }
        }
    }

    private val rowOrder: Comparator<GroceryListItem> = compareBy(
        { name(it).lowercase() },
        { if (it is GroceryListItem.IngredientItem) 0 else 1 },
        { id(it) },
    )

    private fun name(row: GroceryListItem): String = when (row) {
        is GroceryListItem.IngredientItem -> row.ingredient.name
        is GroceryListItem.TextItem -> row.manualItem.text.orEmpty()
    }

    private fun id(row: GroceryListItem): Long = when (row) {
        is GroceryListItem.IngredientItem -> row.ingredient.id
        is GroceryListItem.TextItem -> row.manualItem.id
    }

    /**
     * [base] (base units, may be null) plus [parts]: those that convert add to
     * the base-unit amount, which comes first; the rest are summed per
     * normalised unit, in the order they first appear.
     */
    private fun ingredientAmounts(
        ingredient: Ingredient,
        base: Double?,
        parts: List<Pair<Double, String?>>,
        units: List<IngredientUnit>,
    ): List<GroceryAmount> {
        var total = base
        val other = linkedMapOf<String?, Double>()
        for ((amount, unit) in parts) {
            when (val converted = UnitConverter.toBase(amount, unit, ingredient, units)) {
                is ConversionResult.Converted -> total = (total ?: 0.0) + converted.amount
                is ConversionResult.NeedsConversion -> other.merge(converted.unit, amount, Double::plus)
            }
        }
        val baseAmount = total?.takeIf { it > EPSILON }?.let {
            GroceryAmount(it, baseUnitName(ingredient.baseUnit), GroceryAutoItemBuilder.displayAmount(it, ingredient))
        }
        return listOfNotNull(baseAmount) + formatted(other)
    }

    /** Plain text amounts, summed per normalised unit in the order they first appear. */
    private fun textAmounts(parts: List<Pair<Double, String?>>): List<GroceryAmount> {
        val byUnit = linkedMapOf<String?, Double>()
        for ((amount, unit) in parts) byUnit.merge(UnitNames.normalise(unit), amount, Double::plus)
        return formatted(byUnit)
    }

    private fun formatted(byUnit: Map<String?, Double>): List<GroceryAmount> =
        byUnit.map { (unit, amount) -> GroceryAmount(amount, unit, UnitFormatter.format(amount, unit)) }

    private fun baseUnitName(baseUnit: BaseUnit): String = when (baseUnit) {
        BaseUnit.GRAM -> "g"
        BaseUnit.MILLILITRE -> "ml"
        BaseUnit.EACH -> UnitConverter.PLAIN_COUNT_UNIT
    }
}
