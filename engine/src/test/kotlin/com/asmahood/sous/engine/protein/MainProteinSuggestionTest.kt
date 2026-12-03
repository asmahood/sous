package com.asmahood.sous.engine.protein

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class MainProteinSuggestionTest {

    private fun ingredient(
        id: Long,
        protein: Protein?,
        baseUnit: BaseUnit = BaseUnit.GRAM,
        eachUnitName: String? = null,
    ) = Ingredient(
        id = id,
        name = "Ingredient $id",
        categoryId = 1,
        trackingMode = TrackingMode.EXACT,
        baseUnit = baseUnit,
        eachUnitName = eachUnitName,
        usualLocation = Location.FRIDGE,
        shelfLifeSource = ShelfLifeSource.FOODKEEPER,
        protein = protein,
    )

    // Shapes taken from the seed catalog: meats, fish, legumes and tofu are
    // gram-based; the egg is counted; vegetables carry VEGETABLES for Suits.
    private val chickenBreast = ingredient(1, Protein.CHICKEN)
    private val groundTurkey = ingredient(2, Protein.TURKEY)
    private val groundBeef = ingredient(3, Protein.BEEF)
    private val porkShoulder = ingredient(4, Protein.PORK)
    private val pancetta = ingredient(5, Protein.PORK)
    private val shrimp = ingredient(6, Protein.SEAFOOD)
    private val salmon = ingredient(7, Protein.FISH)
    private val firmTofu = ingredient(8, Protein.TOFU)
    private val redLentils = ingredient(9, Protein.LEGUMES)
    private val blackBeans = ingredient(10, Protein.LEGUMES)
    private val egg = ingredient(11, Protein.EGGS, BaseUnit.EACH, eachUnitName = "egg")
    private val potato = ingredient(12, Protein.VEGETABLES)
    private val broccoli = ingredient(13, Protein.VEGETABLES)
    private val onion = ingredient(14, protein = null)
    private val salt = ingredient(15, protein = null)
    private val fishStock = ingredient(16, Protein.FISH, BaseUnit.MILLILITRE)
    private val lamb = ingredient(17, Protein.LAMB)
    private val marked = ingredient(18, Protein.NONE)
    private val cannedTuna = ingredient(19, Protein.FISH, BaseUnit.EACH, eachUnitName = "can")
    private val hotDogs = ingredient(20, Protein.PORK, BaseUnit.EACH, eachUnitName = "hot dog")

    private val catalog = listOf(
        chickenBreast, groundTurkey, groundBeef, porkShoulder, pancetta, shrimp, salmon, firmTofu,
        redLentils, blackBeans, egg, potato, broccoli, onion, salt, fishStock, lamb, marked,
        cannedTuna, hotDogs,
    ).associateBy { it.id }

    private val chickenUnits = listOf(IngredientUnit(ingredientId = chickenBreast.id, unit = "breast", factor = 200.0))

    // Gram weights from seed/units.csv: a 170 g can of tuna, 50 g hot dogs.
    private val countedUnits = mapOf(
        chickenBreast.id to chickenUnits,
        cannedTuna.id to listOf(IngredientUnit(ingredientId = cannedTuna.id, unit = "g", factor = 1.0 / 170)),
        hotDogs.id to listOf(IngredientUnit(ingredientId = hotDogs.id, unit = "g", factor = 1.0 / 50)),
        fishStock.id to listOf(IngredientUnit(ingredientId = fishStock.id, unit = "g", factor = 1.0)),
    )

    private class Line(val ingredient: Ingredient, val amount: Double?, val unit: String?, val optional: Boolean)

    private fun line(ingredient: Ingredient, amount: Double? = null, unit: String? = null, optional: Boolean = false) =
        Line(ingredient, amount, unit, optional)

    private fun suggest(
        vararg lines: Line,
        units: Map<Long, List<IngredientUnit>> = countedUnits,
    ): Protein = MainProteinSuggestion.suggest(
        lines.mapIndexed { index, it ->
            RecipeIngredient(
                recipeId = 1,
                position = index,
                originalText = "line $index",
                ingredientId = it.ingredient.id,
                amount = it.amount,
                unit = it.unit,
                optional = it.optional,
            )
        },
        catalog,
        units,
    )

    // Single protein

    @Test
    fun `a single protein among vegetables and seasoning is suggested`() {
        suggest(
            line(chickenBreast, 600.0, "g"),
            line(broccoli, 300.0, "g"),
            line(onion, 1.0),
            line(salt),
        ) shouldBe Protein.CHICKEN
    }

    @Test
    fun `turkey is suggested as turkey`() {
        suggest(line(groundTurkey, 450.0, "g"), line(onion, 1.0)) shouldBe Protein.TURKEY
    }

    @Test
    fun `eggs alone are the main protein`() {
        suggest(line(onion, 1.0), line(egg, 6.0)) shouldBe Protein.EGGS
    }

    // No protein

    @Test
    fun `a vegetable side has no main protein`() {
        suggest(line(potato, 1.0, "kg"), line(broccoli, 300.0, "g"), line(salt)) shouldBe Protein.NONE
    }

    @Test
    fun `a recipe with no ingredients has no main protein`() {
        suggest() shouldBe Protein.NONE
    }

    @Test
    fun `an ingredient marked NONE is not a protein`() {
        suggest(line(marked, 100.0, "g"), line(onion, 1.0)) shouldBe Protein.NONE
    }

    // Mixed proteins across tiers

    @Test
    fun `meat beats heavier legumes`() {
        suggest(line(groundBeef, 500.0, "g"), line(blackBeans, 800.0, "g")) shouldBe Protein.BEEF
    }

    @Test
    fun `meat beats eggs`() {
        suggest(line(egg, 4.0), line(pancetta, 150.0, "g")) shouldBe Protein.PORK
    }

    @Test
    fun `tofu beats legumes`() {
        suggest(line(redLentils, 400.0, "g"), line(firmTofu, 200.0, "g")) shouldBe Protein.TOFU
    }

    @Test
    fun `legumes beat eggs`() {
        suggest(line(egg, 2.0), line(redLentils, 200.0, "g")) shouldBe Protein.LEGUMES
    }

    // Mixed proteins within the top tier

    @Test
    fun `the heaviest protein in the top tier wins`() {
        suggest(line(porkShoulder, 200.0, "g"), line(shrimp, 300.0, "g")) shouldBe Protein.SEAFOOD
    }

    @Test
    fun `a protein's lines are summed`() {
        suggest(
            line(chickenBreast, 150.0, "g"),
            line(groundBeef, 250.0, "g"),
            line(chickenBreast, 150.0, "g"),
        ) shouldBe Protein.CHICKEN
    }

    @Test
    fun `amounts are converted with global units`() {
        suggest(line(salmon, 600.0, "g"), line(lamb, 1.0, "kg")) shouldBe Protein.LAMB
    }

    @Test
    fun `amounts are converted with the ingredient's own units`() {
        suggest(line(porkShoulder, 300.0, "g"), line(chickenBreast, 2.0, "breasts")) shouldBe Protein.CHICKEN
    }

    @Test
    fun `a line that can't be weighed adds nothing`() {
        // No "breast" unit known: the chicken weighs nothing, so the pork wins.
        suggest(
            line(chickenBreast, 2.0, "breasts"),
            line(porkShoulder, 300.0, "g"),
            units = emptyMap(),
        ) shouldBe Protein.PORK
    }

    @Test
    fun `a counted ingredient is weighed through its g unit`() {
        // 2 cans of tuna = 340 g, more than the bacon.
        suggest(line(pancetta, 100.0, "g"), line(cannedTuna, 2.0)) shouldBe Protein.FISH
        suggest(line(pancetta, 400.0, "g"), line(cannedTuna, 2.0, "cans")) shouldBe Protein.PORK
        // 4 hot dogs = 200 g, more than the chili beef.
        suggest(line(groundBeef, 100.0, "g"), line(hotDogs, 4.0)) shouldBe Protein.PORK
    }

    @Test
    fun `a millilitre ingredient is weighed through its g unit`() {
        // 500 ml of stock = 500 g, more than the shrimp.
        suggest(line(shrimp, 200.0, "g"), line(fishStock, 500.0, "ml")) shouldBe Protein.FISH
    }

    @Test
    fun `an ingredient with no g unit adds nothing`() {
        suggest(line(cannedTuna, 2.0), line(pancetta, 100.0, "g"), units = emptyMap()) shouldBe Protein.PORK
        suggest(line(fishStock, 500.0, "ml"), line(shrimp, 200.0, "g"), units = emptyMap()) shouldBe Protein.SEAFOOD
    }

    // Ties

    @Test
    fun `equal amounts go to the protein listed first`() {
        suggest(line(porkShoulder, 300.0, "g"), line(shrimp, 300.0, "g")) shouldBe Protein.PORK
        suggest(line(shrimp, 300.0, "g"), line(porkShoulder, 300.0, "g")) shouldBe Protein.SEAFOOD
    }

    @Test
    fun `proteins with no amount go to the one listed first`() {
        suggest(line(salmon), line(shrimp)) shouldBe Protein.FISH
        suggest(line(egg, 2.0), line(egg, 1.0)) shouldBe Protein.EGGS
    }

    @Test
    fun `lines are taken in recipe position order`() {
        val lines = listOf(
            RecipeIngredient(recipeId = 1, position = 1, originalText = "pork", ingredientId = porkShoulder.id),
            RecipeIngredient(recipeId = 1, position = 0, originalText = "shrimp", ingredientId = shrimp.id),
        )
        MainProteinSuggestion.suggest(lines, catalog) shouldBe Protein.SEAFOOD
    }

    // Optional lines

    @Test
    fun `an optional protein doesn't beat a required one`() {
        suggest(line(blackBeans, 400.0, "g"), line(pancetta, 100.0, "g", optional = true)) shouldBe Protein.LEGUMES
    }

    @Test
    fun `optional proteins count when there is no other`() {
        suggest(line(potato, 1.0, "kg"), line(pancetta, 100.0, "g", optional = true)) shouldBe Protein.PORK
    }

    // Errors

    @Test
    fun `a line whose ingredient is missing is rejected`() {
        val line = RecipeIngredient(recipeId = 1, position = 3, originalText = "mystery", ingredientId = 99)
        shouldThrow<IllegalArgumentException> {
            MainProteinSuggestion.suggest(listOf(line), catalog)
        }.message shouldContain "99"
    }
}
