package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.grocery.GroceryNeed
import com.asmahood.sous.engine.match.LineMatch
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitNames

/**
 * What to buy to cook a matched recipe (#33 AC2), one need per ingredient in line order, at the
 * portions it was matched at. Only required lines that count as missing take part:
 *
 * - Short: what's needed less what's there, in the ingredient's base unit.
 * - Missing with an amount in base units: all of it.
 * - Missing with an amount in a unit that doesn't convert: all of it, in that unit.
 * - Missing "to taste", or a staple that's Out: no amount.
 *
 * Lines of the same ingredient add up (the matcher already shares stock between them in order).
 * Base amounts win over unconverted ones; unconverted ones only add up in the same unit, and
 * different units leave the amount off.
 */
object GroceryShortfall {

    private const val EPSILON = 1e-9

    fun of(match: RecipeMatch): List<GroceryNeed> =
        match.lines.filter { it.countsAsMissing }
            .groupBy { it.ingredient.id }
            .map { (ingredientId, lines) -> need(ingredientId, lines.map(::lineNeed)) }

    /**
     * The whole of [line] as a need, whatever's in stock: for adding one recipe line to the list
     * (#26 AC4). "To taste" and staple lines have no amount.
     */
    fun ofLine(line: LineMatch): GroceryNeed {
        if (line.status is LineStatus.Staple) return GroceryNeed(line.ingredient.id, null, null)
        return need(line.ingredient.id, listOf(fullAmount(line)))
    }

    private sealed interface Part {
        data object None : Part
        data class Base(val amount: Double, val unit: String) : Part
        data class Written(val amount: Double, val unit: String?) : Part
    }

    private fun lineNeed(line: LineMatch): Part = when (val status = line.status) {
        is LineStatus.Short -> base(status.needed - status.have, status.baseUnit)
        LineStatus.Missing -> fullAmount(line)
        else -> Part.None
    }

    private fun fullAmount(line: LineMatch): Part = when (val amount = line.line.base) {
        is LineAmount.Base -> base(amount.amount, amount.baseUnit)
        is LineAmount.Unconverted -> line.line.amount?.let { Part.Written(it, line.line.unit) } ?: Part.None
        LineAmount.ToTaste -> Part.None
    }

    private fun base(amount: Double, unit: BaseUnit): Part =
        if (amount > EPSILON) Part.Base(amount, baseUnitName(unit)) else Part.None

    private fun need(ingredientId: Long, parts: List<Part>): GroceryNeed {
        val base = parts.filterIsInstance<Part.Base>()
        if (base.isNotEmpty()) return GroceryNeed(ingredientId, base.sumOf { it.amount }, base.first().unit)
        val written = parts.filterIsInstance<Part.Written>()
        val units = written.map { UnitNames.normalise(it.unit) }.distinct()
        if (written.isEmpty() || units.size > 1) return GroceryNeed(ingredientId, null, null)
        val total = written.sumOf { it.amount }.takeIf { it > EPSILON } ?: return GroceryNeed(ingredientId, null, null)
        return GroceryNeed(ingredientId, total, written.first().unit)
    }

    private fun baseUnitName(unit: BaseUnit): String = when (unit) {
        BaseUnit.GRAM -> "g"
        BaseUnit.MILLILITRE -> "ml"
        BaseUnit.EACH -> UnitConverter.PLAIN_COUNT_UNIT
    }
}
