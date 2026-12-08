package com.asmahood.sous.ui.ingredient

import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.catalog.StockCount
import com.asmahood.sous.data.catalog.UnitEdit
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.units.GlobalUnit
import com.asmahood.sous.engine.units.UnitNames

/** One ingredient-specific unit in the form: one [unit] is [factor] base units. */
data class UnitRow(val unit: String, val factor: Double, val learned: Boolean) {
    /** Whether this unit reads the other way round on an ingredient counted in [baseUnit]: see [isPerEachUnit]. */
    fun isPerEach(baseUnit: BaseUnit): Boolean = isPerEachUnit(unit, baseUnit)

    /**
     * The amount shown for this unit: how many of [unit] one item is for a per-each unit
     * ("1 can ≈ 400 g", the inverse of g's 0.0025), otherwise how many base units one [unit] is.
     */
    fun shownAmount(baseUnit: BaseUnit): Double = if (isPerEach(baseUnit)) 1 / factor else factor
}

/**
 * Whether [unit] is a weight or volume of an ingredient counted in [baseUnit] ([BaseUnit.EACH]).
 * The catalog stores such a unit as a fraction of one item (g worth 1/400 can), so it's shown and
 * asked per item instead: "1 can ≈ 400 g".
 */
fun isPerEachUnit(unit: String, baseUnit: BaseUnit): Boolean =
    baseUnit == BaseUnit.EACH && GlobalUnit.of(UnitNames.normalise(unit)) != null

/**
 * The factor to save for [unit] when the user says one is worth [amount]: [amount] base units, or
 * for a per-each unit ([isPerEachUnit]) [amount] of [unit] in one item, saved as its inverse.
 */
fun unitFactorFor(unit: String, baseUnit: BaseUnit, amount: Double): Double =
    if (isPerEachUnit(unit, baseUnit)) 1 / amount else amount

/** One alias in the form. */
data class AliasChip(val alias: String, val learned: Boolean)

/**
 * The editable fields of the ingredient detail screen. Nothing is saved until Save; the form
 * is compared with the one it was loaded as to tell whether there are changes.
 */
data class IngredientForm(
    val categoryId: Long,
    val protein: Protein?,
    val usualLocation: Location,
    val trackingMode: TrackingMode,
    val baseUnit: BaseUnit,
    /** Name of one [BaseUnit.EACH] unit as typed ("egg"); ignored for other base units. */
    val eachUnitName: String,
    val pantryDays: Int?,
    val fridgeDays: Int?,
    val freezerDays: Int?,
    val keepStocked: Boolean,
    /** The keep-stocked minimum as typed, in base units. */
    val keepStockedMinText: String,
    val units: List<UnitRow>,
    val aliases: List<AliasChip>,
    /**
     * Each in-stock batch's new amount or level (by item id), given when the tracking mode or
     * base unit changed so that the batches need new counts; empty otherwise.
     */
    val stock: Map<Long, StockCount> = emptyMap(),
) {
    /** The keep-stocked minimum, or null when it isn't a number above zero. */
    val keepStockedMin: Double? get() = parseAmount(keepStockedMinText)?.takeIf { it > 0 }

    /** True when keep stocked is on with a missing or invalid minimum. */
    val keepStockedMinInvalid: Boolean
        get() = trackingMode == TrackingMode.EXACT && keepStocked && keepStockedMin == null

    /** True when the base unit is [BaseUnit.EACH] and the unit has no name. */
    val eachUnitNameMissing: Boolean get() = baseUnit == BaseUnit.EACH && eachUnitName.isBlank()

    /** The unit name to save: trimmed for [BaseUnit.EACH], null otherwise or when blank. */
    val eachUnitNameToSave: String? get() = eachUnitName.trim().takeIf { baseUnit == BaseUnit.EACH && it.isNotEmpty() }

    fun shelfLifeDays(location: Location): Int? = when (location) {
        Location.PANTRY -> pantryDays
        Location.FRIDGE -> fridgeDays
        Location.FREEZER -> freezerDays
    }

    fun withShelfLife(location: Location, days: Int?): IngredientForm = when (location) {
        Location.PANTRY -> copy(pantryDays = days)
        Location.FRIDGE -> copy(fridgeDays = days)
        Location.FREEZER -> copy(freezerDays = days)
    }

    /** True if any shelf-life value differs from [other]'s. */
    fun shelfLifeDiffers(other: IngredientForm): Boolean =
        Location.entries.any { shelfLifeDays(it) != other.shelfLifeDays(it) }

    /** The form with what doesn't count as a change dropped: a minimum that isn't used. */
    private fun comparable(): IngredientForm {
        val keeps = trackingMode == TrackingMode.EXACT && keepStocked
        return copy(
            keepStocked = keeps,
            keepStockedMinText = if (keeps) keepStockedMin?.toString() ?: keepStockedMinText.trim() else "",
            eachUnitName = eachUnitNameToSave.orEmpty(),
            stock = emptyMap(),
            // By content: order and the learned mark don't change what's saved.
            aliases = aliases.map { it.copy(learned = false) }.sortedBy { it.alias },
            units = units.map { it.copy(learned = false) }.sortedBy { it.unit },
        )
    }

    /** True if this form would save something different from [initial]. */
    fun differsFrom(initial: IngredientForm): Boolean = comparable() != initial.comparable()

    /** [base] with this form's values. */
    fun toIngredient(base: Ingredient): Ingredient = base.copy(
        categoryId = categoryId,
        protein = protein,
        usualLocation = usualLocation,
        trackingMode = trackingMode,
        baseUnit = baseUnit,
        eachUnitName = eachUnitNameToSave,
        pantryDays = pantryDays,
        fridgeDays = fridgeDays,
        freezerDays = freezerDays,
        keepStockedMin = if (trackingMode == TrackingMode.EXACT && keepStocked) keepStockedMin else null,
    )

    /** The aliases to save, or null when they're the same as [initial]'s. */
    fun aliasesToSave(initial: IngredientForm): List<String>? =
        aliases.map { it.alias }.takeIf { it.toSet() != initial.aliases.map { a -> a.alias }.toSet() }

    /**
     * The units to save, or null when they're the same as [initial]'s. A base-unit change always
     * sends them: the repository needs the list in the new base unit.
     */
    fun unitsToSave(initial: IngredientForm): List<UnitEdit>? =
        units.map { UnitEdit(it.unit, it.factor) }
            .takeIf { baseUnit != initial.baseUnit || it.toSet() != initial.units.map { u -> UnitEdit(u.unit, u.factor) }.toSet() }

    /** Whether a unit called [name] can be added: not blank and not the same unit as one already listed. */
    fun canAddUnit(name: String): Boolean {
        val normalised = UnitNames.normalise(name) ?: return false
        return units.none { UnitNames.normalise(it.unit) == normalised }
    }

    companion object {
        /** The form for [detail] as it's saved. */
        fun from(detail: IngredientDetail): IngredientForm {
            val ingredient = detail.ingredient
            // Only a seeded ingredient has entries that didn't come from the seed.
            val markLearned = ingredient.isSeeded
            return IngredientForm(
                categoryId = ingredient.categoryId,
                protein = ingredient.protein,
                usualLocation = ingredient.usualLocation,
                trackingMode = ingredient.trackingMode,
                baseUnit = ingredient.baseUnit,
                eachUnitName = ingredient.eachUnitName.orEmpty(),
                pantryDays = ingredient.pantryDays,
                fridgeDays = ingredient.fridgeDays,
                freezerDays = ingredient.freezerDays,
                keepStocked = ingredient.keepStockedMin != null,
                // Unrounded, so saving another edit writes the stored minimum back unchanged.
                keepStockedMinText = ingredient.keepStockedMin?.let(::formatExact).orEmpty(),
                units = detail.units.map { UnitRow(it.unit, it.factor, learned = markLearned && !it.isSeeded) },
                aliases = detail.aliases.map { AliasChip(it.alias, learned = markLearned && !it.isSeeded) },
            )
        }

        /** Same rule the catalog stores aliases with: lowercase, single spaces. */
        fun normaliseAlias(alias: String): String = alias.trim().split(Regex("\\s+")).joinToString(" ").lowercase()
    }
}

/** A typed amount ("1.5", "1,5"), or null if it isn't a non-negative number. */
internal fun parseAmount(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }

/** An amount exactly, without a trailing ".0": 6, 0.125. */
internal fun formatExact(amount: Double): String =
    if (amount == Math.floor(amount) && amount < 1e15) amount.toLong().toString() else amount.toString()

/** An amount without a trailing ".0" and with at most two decimals: 5, 2.5, 0.33. */
internal fun formatAmount(amount: Double): String {
    val rounded = Math.round(amount * 100) / 100.0
    return if (rounded == Math.floor(rounded)) rounded.toLong().toString() else rounded.toString()
}
