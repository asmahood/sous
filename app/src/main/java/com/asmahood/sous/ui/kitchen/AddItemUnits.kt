package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.GlobalUnit
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitNames

/**
 * The ingredient's base unit as the add form names it: "g", "ml", or its each unit ("egg"); null
 * for a plain count of an each ingredient without a unit name.
 */
internal fun baseUnitName(ingredient: Ingredient): String? = when (ingredient.baseUnit) {
    BaseUnit.GRAM -> GlobalUnit.GRAM.symbol
    BaseUnit.MILLILITRE -> GlobalUnit.MILLILITRE.symbol
    BaseUnit.EACH -> ingredient.eachUnitName?.trim()?.ifEmpty { null }
}

/**
 * The units an amount of [ingredient] can be entered in: those that convert to its base unit with
 * [units], its own units. The base unit comes first, then the global units (kg, lb, cup, …), then
 * the ingredient's own units (clove, cup of flour). Each unit is listed once, by the name
 * [UnitNames.normalise] reads it as.
 */
internal fun addItemUnits(ingredient: Ingredient, units: List<IngredientUnit>): List<String?> {
    val candidates = listOf(baseUnitName(ingredient)) +
        GlobalUnit.entries.map { it.symbol } +
        units.map { it.unit.trim() }
    return candidates
        .filter { UnitConverter.toBase(1.0, it, ingredient, units) is ConversionResult.Converted }
        .distinctBy { UnitNames.normalise(it) }
}

/** The amount typed into the add form, or null unless it's a positive number ("1.5" or "1,5"). */
internal fun parseAmount(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
