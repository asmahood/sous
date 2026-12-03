package com.asmahood.sous.engine.protein

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter

/**
 * Suggests a Main or Side's main protein from its ingredient lines. The user
 * can change the suggestion; rubs and marinades use Suits instead, so callers
 * only ask for mains and sides.
 *
 * How it picks:
 * 1. Candidates are lines whose ingredient has a protein, other than
 *    [Protein.VEGETABLES] (which only marks what a rub or marinade suits) and
 *    [Protein.NONE].
 * 2. Optional lines count only when no non-optional line has a protein, so an
 *    optional bacon garnish doesn't beat the chickpeas.
 * 3. No candidates gives [Protein.NONE].
 * 4. The highest tier wins: meat, poultry, fish and seafood; then tofu; then
 *    legumes; then eggs. Beans, lentils and eggs are often heavier than the
 *    meat they go with, so chili with 500 g beef and 800 g beans is Beef, and
 *    carbonara with pancetta and four eggs is Pork.
 * 5. Within that tier, the protein with the most grams wins, summed over its
 *    lines (surf and turf, pork-and-shrimp fried rice). An ingredient counted
 *    or measured in millilitres is weighed through its own g unit (the seed
 *    gives a can of tuna 170 g). A line that can't be weighed ("to taste", an
 *    unknown unit, no g unit) adds nothing but keeps its protein in the
 *    running.
 * 6. A tie goes to the protein whose first line comes earliest in the recipe.
 */
object MainProteinSuggestion {

    /** Tier of each protein that can be a main protein; lower wins. */
    private val rank: Map<Protein, Int> = listOf(
        setOf(
            Protein.CHICKEN, Protein.TURKEY, Protein.BEEF, Protein.PORK,
            Protein.LAMB, Protein.FISH, Protein.SEAFOOD,
        ),
        setOf(Protein.TOFU),
        setOf(Protein.LEGUMES),
        setOf(Protein.EGGS),
    ).flatMapIndexed { tier, proteins -> proteins.map { it to tier } }.toMap()

    /**
     * The suggested main protein for a recipe with these ingredient [lines].
     * [ingredients] maps each line's ingredient id to its catalog ingredient;
     * [units] holds each ingredient's own units, used to weigh amounts.
     * Returns [Protein.NONE] when no line provides a protein.
     */
    fun suggest(
        lines: List<RecipeIngredient>,
        ingredients: Map<Long, Ingredient>,
        units: Map<Long, List<IngredientUnit>> = emptyMap(),
    ): Protein {
        val candidates = lines.sortedBy { it.position }.mapNotNull { line ->
            val ingredient = requireNotNull(ingredients[line.ingredientId]) {
                "no ingredient ${line.ingredientId} for the line at position ${line.position}"
            }
            val protein = ingredient.protein?.takeIf { it in rank } ?: return@mapNotNull null
            Candidate(protein, line.optional, grams(line, ingredient, units[ingredient.id].orEmpty()))
        }
        val counted = candidates.filterNot { it.optional }.ifEmpty { candidates }
        val topRank = counted.minOfOrNull { rank.getValue(it.protein) } ?: return Protein.NONE
        // groupBy keeps first-appearance order and maxBy keeps the first maximum,
        // so a tie goes to the protein listed first.
        return counted
            .filter { rank.getValue(it.protein) == topRank }
            .groupBy { it.protein }
            .maxBy { (_, group) -> group.sumOf { it.grams } }
            .key
    }

    private fun grams(line: RecipeIngredient, ingredient: Ingredient, units: List<IngredientUnit>): Double {
        val amount = line.amount ?: return 0.0
        val base = toBase(amount, line.unit, ingredient, units) ?: return 0.0
        if (ingredient.baseUnit == BaseUnit.GRAM) return base
        // Counted or millilitre ingredients (a can of tuna, hot dogs) weigh in
        // through their own g unit: one g is perGram of the base unit.
        val perGram = toBase(1.0, "g", ingredient, units) ?: return 0.0
        return base / perGram
    }

    private fun toBase(amount: Double, unit: String?, ingredient: Ingredient, units: List<IngredientUnit>): Double? =
        (UnitConverter.toBase(amount, unit, ingredient, units) as? ConversionResult.Converted)?.amount

    private data class Candidate(val protein: Protein, val optional: Boolean, val grams: Double)
}
