package com.asmahood.sous.engine.substitution

import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.StockPool
import com.asmahood.sous.engine.match.SubstitutePart
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.SubstituteOption
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import java.time.LocalDate

/** Which substitute a line should use. */
sealed interface SubstituteChoice {

    /** The in-stock substitute with the earliest use-by. */
    data object Auto : SubstituteChoice

    /** No substitute: use the original ingredient. */
    data object Original : SubstituteChoice

    /**
     * Substitution [substitutionId] if it's in stock, else as [Auto]. A one-off substitution is
     * only ever used this way.
     */
    data class Pick(val substitutionId: Long) : SubstituteChoice
}

/**
 * Finds an in-stock substitute for a missing or short recipe line (#30 AC1, AC3, AC4).
 *
 * A substitution replaces the whole line: the line's amount (in its ingredient's base unit) over
 * the substitution's own amount (converted the same way) is the ratio each part is multiplied by,
 * and each part's amount is converted to its own ingredient's base unit. A substitution counts
 * only if every part is in stock: an exact part needs its whole amount free in its pool (summed
 * if an ingredient appears twice), a level-tracked part a level above OUT. When the line has no
 * amount ("to taste" or a unit with no factor), exact parts are only checked for presence. An
 * amount whose unit can't be converted makes the substitution unusable.
 *
 * Of the usable substitutions, the one whose parts' earliest unexpired use-by comes first wins
 * (no use-by sorts last), then the one with fewer parts, then the oldest. The winner takes its
 * parts from the pools, so stock isn't counted twice.
 */
object SubstituteResolver {

    private const val EPSILON = 1e-9

    /**
     * A substitute for [line], whose own status is [original], from the snapshot's substitutes for
     * its ingredient, drawing on [pool] (the free stock per ingredient); null if there's none in
     * stock or [choice] is [SubstituteChoice.Original].
     */
    internal fun resolve(
        kitchen: KitchenSnapshot,
        line: ScaledLine,
        original: LineStatus,
        pool: (Long) -> StockPool,
        choice: SubstituteChoice = SubstituteChoice.Auto,
    ): LineStatus.Substitute? {
        if (choice == SubstituteChoice.Original) return null
        val ingredientId = line.source.ingredient.id
        // A one-off counts only when it is the pick (#50 AC3).
        val oneOff = (choice as? SubstituteChoice.Pick)?.let { kitchen.oneOffFor(ingredientId, it.substitutionId) }
        val usable = (kitchen.substitutesFor(ingredientId) + listOfNotNull(oneOff))
            .mapNotNull { evaluate(kitchen, line, it, pool) }
            .sortedWith(compareBy(nullsLast()) { it: Candidate -> it.useBy }.thenBy { it.option.parts.size })
        if (usable.isEmpty()) return null
        val picked = (choice as? SubstituteChoice.Pick)
            ?.let { pick -> usable.firstOrNull { it.option.substitution.id == pick.substitutionId } }
            ?: usable.first()
        return LineStatus.Substitute(
            option = picked.option,
            parts = picked.parts.map { take(it, pool) },
            note = picked.option.substitution.note,
            alternatives = usable.filter { it !== picked }.map { it.option },
            original = original,
        )
    }

    private class Candidate(val option: SubstituteOption, val parts: List<SubstitutePart>, val useBy: LocalDate?)

    private fun evaluate(
        kitchen: KitchenSnapshot,
        line: ScaledLine,
        option: SubstituteOption,
        pool: (Long) -> StockPool,
    ): Candidate? {
        val ratio = when (val amount = line.base) {
            is LineAmount.Base -> ratio(kitchen, line.source.ingredient, amount.amount, option) ?: return null
            LineAmount.ToTaste, is LineAmount.Unconverted -> null
        }
        val parts = option.parts.map { part ->
            val ingredient = kitchen.ingredient(part.ingredientId)!!
            val written = ratio?.let { part.amount * it }
            if (ingredient.alwaysOnHand) {
                val base = written?.let { toBase(kitchen, ingredient, it, part.unit) }
                SubstitutePart(ingredient, base, ingredient.baseUnit, written, part.unit, null, needsThaw = false)
            } else if (ingredient.trackingMode == TrackingMode.LEVEL) {
                val level = Matcher.stapleLevel(kitchen, ingredient)
                if (level == Level.OUT) return null
                SubstitutePart(ingredient, null, null, written, part.unit, level, needsThaw = false)
            } else {
                val base = written?.let { toBase(kitchen, ingredient, it, part.unit) ?: return null }
                SubstitutePart(ingredient, base, ingredient.baseUnit, written, part.unit, null, needsThaw = false)
            }
        }
        val exact = parts.filter { it.tracked }.groupBy { it.ingredient.id }
        val inStock = exact.all { (ingredientId, same) ->
            val free = pool(ingredientId).total
            if (same.any { it.amount == null }) free > EPSILON else free >= same.sumOf { it.amount!! } - EPSILON
        }
        if (!inStock) return null
        val useBy = parts.map { it.ingredient.id }.distinct().mapNotNull { earliestUseBy(kitchen, it) }.minOrNull()
        return Candidate(option, parts, useBy)
    }

    /** The line's [needed] base amount over the option's own amount, in the same base unit; null if it won't convert. */
    private fun ratio(kitchen: KitchenSnapshot, ingredient: Ingredient, needed: Double, option: SubstituteOption): Double? {
        val per = toBase(kitchen, ingredient, option.amount, option.unit) ?: return null
        return if (per > EPSILON) needed / per else null
    }

    private fun toBase(kitchen: KitchenSnapshot, ingredient: Ingredient, amount: Double, unit: String): Double? =
        when (val result = UnitConverter.toBase(amount, unit, ingredient, kitchen.unitsOf(ingredient.id))) {
            is ConversionResult.Converted -> result.amount
            is ConversionResult.NeedsConversion -> null
        }

    /** The earliest use-by of the ingredient's batches that haven't expired; null if none has one. */
    private fun earliestUseBy(kitchen: KitchenSnapshot, ingredientId: Long): LocalDate? =
        kitchen.batchesOf(ingredientId).mapNotNull { it.useBy }.filter { !it.isBefore(kitchen.today) }.minOrNull()

    private fun take(part: SubstitutePart, pool: (Long) -> StockPool): SubstitutePart {
        if (!part.tracked) return part
        val stock = pool(part.ingredient.id)
        val needsThaw = if (part.amount == null) {
            stock.unfrozen <= EPSILON
        } else {
            stock.take(part.amount).frozen > EPSILON
        }
        return part.copy(needsThaw = needsThaw)
    }
}
