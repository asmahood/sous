package com.asmahood.sous.ui.grocery

import com.asmahood.sous.engine.grocery.GroceryAmount
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.grocery.GroceryListItem
import com.asmahood.sous.engine.grocery.GrocerySubstitution
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.units.ShortfallFormatter
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.ui.kitchen.addItemUnits
import com.asmahood.sous.ui.kitchen.formatAmount
import com.asmahood.sous.ui.recipes.inSentence

/*
 * Turns the assembled grocery list into the rows the Grocery tab shows.
 */

/** [list]'s groups as sections, with [expanded] row keys open and recipe names from [recipeNames]. */
internal fun groceryState(
    list: GroceryList,
    expanded: Set<String>,
    recipeNames: Map<Long, String>,
    units: Map<Long, List<IngredientUnit>>,
): Pair<List<GrocerySection>, List<GroceryRow>> {
    val substitutions = list.substitutions.groupBy { it.ingredient.id }
    fun row(item: GroceryListItem) = item.toRow(expanded, recipeNames, units, substitutions)
    val sections = list.groups.map { group ->
        GrocerySection(
            key = group.category?.let { "c:${it.id}" } ?: "c:none",
            title = group.category?.name,
            rows = group.items.map(::row),
        )
    }
    return sections to list.inCart.map(::row)
}

/** The key a row keeps across updates: its ingredient, or its text item. */
internal val GroceryListItem.key: String
    get() = when (this) {
        is GroceryListItem.IngredientItem -> "i:${ingredient.id}"
        is GroceryListItem.TextItem -> "t:${manualItem.id}"
    }

internal fun GroceryListItem.toRow(
    expanded: Set<String>,
    recipeNames: Map<Long, String>,
    units: Map<Long, List<IngredientUnit>>,
    substitutions: Map<Long, List<GrocerySubstitution>> = emptyMap(),
): GroceryRow = when (this) {
    is GroceryListItem.IngredientItem -> {
        val auto = auto
        val ingredient = ingredient
        val choices = addItemUnits(ingredient, units[ingredient.id].orEmpty())
        val (boughtOriginal, covered) = substitutions[ingredient.id].orEmpty().partition { it.boughtOriginal }
        val boughtInstead = boughtOriginal.associate { it.mealId to it.substitutesText() }
        GroceryRow(
            key = key,
            target = GroceryTarget.Ingredient(ingredient.id),
            name = ingredient.name,
            amount = amounts.joined(),
            state = when {
                auto?.stapleLevel != null -> GroceryRowState.Staple(auto.stapleLevel!!)
                auto?.keepStocked != null -> auto.keepStocked!!.let { ks ->
                    GroceryRowState.KeepStocked(
                        have = haveText(ks.have, ingredient.baseUnit, ingredient.eachUnitName),
                        min = haveText(ks.min, ingredient.baseUnit, ingredient.eachUnitName),
                    )
                }
                else -> null
            },
            meals = auto?.sources.orEmpty().map { source ->
                GroceryMealLine(
                    mealId = source.mealId,
                    date = source.date,
                    mealType = source.mealType,
                    name = source.name,
                    amount = source.amount?.takeIf { it > 0 }?.let { ShortfallFormatter.format(it, ingredient.baseUnit, ingredient.eachUnitName) },
                    instead = boughtInstead[source.mealId],
                )
            },
            covered = covered.map { GroceryCoveredLine(it.mealId, it.date, it.mealType, it.name, it.substitutesText()) },
            notes = manualItems.mapNotNull { m ->
                // A note that only repeats the item's recipe ("for Chickpea curry" says it already).
                m.note?.takeUnless { note -> m.recipeId?.let { recipeNames[it] }.equals(note, ignoreCase = true) }
            },
            recipes = manualItems.mapNotNull { m -> m.recipeId?.let { recipeNames[it] } }.distinct(),
            inCart = inCart,
            bought = bought.joined(),
            expanded = key in expanded,
            removal = when {
                auto != null && manualItems.isNotEmpty() -> GroceryRemoval.BOTH
                auto != null -> GroceryRemoval.DISMISS
                manualItems.isNotEmpty() -> GroceryRemoval.REMOVE
                else -> GroceryRemoval.NONE
            },
            unitChoices = choices,
            defaultUnit = defaultUnit(amounts, choices),
            editable = manualItems.map { m ->
                EditableItem(
                    manualItemId = m.id,
                    text = null,
                    amount = m.amount,
                    unit = m.unit,
                    note = m.note,
                    recipe = m.recipeId?.let { recipeNames[it] },
                    unitChoices = unitChoicesWith(choices, m.unit),
                )
            },
        )
    }
    is GroceryListItem.TextItem -> GroceryRow(
        key = key,
        target = GroceryTarget.Text(manualItem.id),
        name = manualItem.text.orEmpty(),
        amount = amounts.joined(),
        state = null,
        meals = emptyList(),
        notes = listOfNotNull(manualItem.note),
        recipes = emptyList(),
        inCart = inCart,
        bought = bought.joined(),
        expanded = key in expanded,
        removal = GroceryRemoval.REMOVE,
        unitChoices = null,
        defaultUnit = amounts.firstOrNull()?.unit ?: manualItem.unit,
        editable = listOf(
            EditableItem(
                manualItemId = manualItem.id,
                text = manualItem.text.orEmpty(),
                amount = manualItem.amount,
                unit = manualItem.unit,
                note = manualItem.note,
                recipe = null,
                unitChoices = null,
            ),
        ),
    )
}

/** The substitutes, as "Use [this] instead" names them ("soy sauce + honey"). */
private fun GrocerySubstitution.substitutesText(): String = substitutes.joinToString(" + ") { it.name.inSentence() }

private fun List<GroceryAmount>.joined(): String? = takeIf { it.isNotEmpty() }?.joinToString(" + ") { it.display }

/** A keep-stocked amount: a count as a bare number ("2 left, keep 6"), otherwise with its unit. */
private fun haveText(amount: Double, baseUnit: BaseUnit, eachUnitName: String?): String =
    if (baseUnit == BaseUnit.EACH) UnitFormatter.format(amount, null) else formatAmount(amount, baseUnit, eachUnitName)

/** The unit of the first amount to buy if it can be entered, else the first choice (the base unit). */
private fun defaultUnit(amounts: List<GroceryAmount>, choices: List<String?>): String? {
    val wanted = amounts.firstOrNull()?.let { UnitNames.normalise(it.unit) } ?: return choices.firstOrNull()
    return choices.firstOrNull { UnitNames.normalise(it) == wanted } ?: choices.firstOrNull()
}
