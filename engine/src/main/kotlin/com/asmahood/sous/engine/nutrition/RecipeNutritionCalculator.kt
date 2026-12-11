package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter

/**
 * Works out a recipe's nutrition per serving: the sum over its counted lines
 * of grams × value per 100 g / 100, divided by [Recipe.servings]. Portions
 * aren't an input, so scaling a recipe doesn't change it.
 */
object RecipeNutritionCalculator {

    /** Seed keys of the salts a "to taste" line can add. */
    private val SALT_SEED_KEYS = setOf("salt", "kosher-salt", "sea-salt")

    /**
     * The nutrition of [recipe] from its [lines] (as from
     * `KitchenSnapshot.linesOf`), with each ingredient's nutrition from
     * [nutritionOf] and its units from [unitsOf].
     *
     * Optional lines are listed, never counted. Any other line is uncounted
     * when, in this order: it is "to taste"; its ingredient has no nutrition;
     * or its amount can't be turned into grams. A gram-based amount is used as
     * is; any other is divided by what 1 g is in the ingredient's base unit, so
     * a g, kg, oz or lb ingredient unit gives the conversion.
     */
    fun calculate(
        recipe: Recipe,
        lines: List<RecipeLine>,
        nutritionOf: (ingredientId: Long) -> IngredientNutrition?,
        unitsOf: (ingredientId: Long) -> List<IngredientUnit>,
        proteinThresholdGrams: Int,
    ): RecipeNutrition {
        require(lines.all { it.line.recipeId == recipe.id }) { "lines must belong to recipe ${recipe.id}" }
        require(proteinThresholdGrams >= 1) { "proteinThresholdGrams must be at least 1, was $proteinThresholdGrams" }

        val totals = mutableMapOf<Nutrient, Double>()
        val unreported = mutableSetOf<Nutrient>()
        val uncounted = mutableListOf<UncountedLine>()
        val optional = mutableListOf<RecipeLine>()

        for (line in lines) {
            if (line.optional) {
                optional += line
                continue
            }
            val nutrition = nutritionOf(line.ingredient.id)
            val grams = grams(line, unitsOf)
            when {
                line.amount is LineAmount.ToTaste -> uncounted += UncountedLine(line, UncountedReason.TO_TASTE)
                nutrition == null -> uncounted += UncountedLine(line, UncountedReason.NO_NUTRITION)
                grams == null -> uncounted += UncountedLine(line, UncountedReason.NO_GRAM_CONVERSION)
                else -> for (nutrient in Nutrient.entries) {
                    val per100g = nutrition.per100g(nutrient)
                    if (per100g == null) {
                        unreported += nutrient
                    } else {
                        totals[nutrient] = (totals[nutrient] ?: 0.0) + grams * per100g / 100
                    }
                }
            }
        }

        val perServing = NutritionFacts(
            Nutrient.entries.filter { it in totals }.associateWith { nutrient ->
                NutrientValue(
                    amount = totals.getValue(nutrient) / recipe.servings,
                    complete = uncounted.isEmpty() && nutrient !in unreported,
                )
            },
        )
        return RecipeNutrition(
            perServing = perServing,
            uncounted = uncounted,
            optional = optional,
            saltToTaste = lines.any { it.amount is LineAmount.ToTaste && isSalt(it.ingredient) },
            isMain = recipe.type == RecipeType.MAIN,
            proteinThresholdGrams = proteinThresholdGrams,
        )
    }

    /** [line]'s amount in grams, or null if it has none or can't be converted. */
    private fun grams(line: RecipeLine, unitsOf: (Long) -> List<IngredientUnit>): Double? {
        val amount = line.amount as? LineAmount.Base ?: return null
        if (amount.baseUnit == BaseUnit.GRAM) return amount.amount
        val oneGram = UnitConverter.toBase(1.0, "g", line.ingredient, unitsOf(line.ingredient.id))
            as? ConversionResult.Converted ?: return null
        return oneGram.amount.takeIf { it > 0 && it.isFinite() }?.let { amount.amount / it }
    }

    private fun isSalt(ingredient: Ingredient): Boolean =
        ingredient.seedKey in SALT_SEED_KEYS || ingredient.name.trim().endsWith("salt", ignoreCase = true)
}
