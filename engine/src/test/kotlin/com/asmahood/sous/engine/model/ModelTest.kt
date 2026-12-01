package com.asmahood.sous.engine.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

class ModelTest {

    private val now = Instant.parse("2026-11-30T17:05:00Z")

    private val chicken = Ingredient(
        name = "Chicken breast",
        categoryId = 2,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.GRAM,
        usualLocation = Location.FRIDGE,
        fridgeDays = 2,
        freezerDays = 270,
        shelfLifeSource = ShelfLifeSource.HEALTH_CANADA,
        protein = Protein.CHICKEN,
        seedKey = "chicken-breast",
    )

    @Test
    fun `ingredient shelf life by location`() {
        chicken.shelfLifeDays(Location.PANTRY) shouldBe null
        chicken.shelfLifeDays(Location.FRIDGE) shouldBe 2
        chicken.shelfLifeDays(Location.FREEZER) shouldBe 270
    }

    @Test
    fun `seeded ingredients have a seed key`() {
        chicken.isSeeded shouldBe true
        chicken.copy(seedKey = null).isSeeded shouldBe false
    }

    @Test
    fun `nutrition lookup covers every nutrient`() {
        val nutrition = IngredientNutrition(
            ingredientId = 1,
            caloriesKcal = 1.0, fatG = 2.0, satTransFatG = 3.0, cholesterolMg = 4.0,
            sodiumMg = 5.0, carbohydrateG = 6.0, fibreG = 7.0, sugarsG = 8.0,
            proteinG = 9.0, potassiumMg = 10.0, calciumMg = 11.0, ironMg = 12.0,
            source = NutritionSource.SEED,
        )

        Nutrient.entries.map { nutrition.per100g(it) } shouldBe (1..12).map { it.toDouble() }
        nutrition.copy(ironMg = null).per100g(Nutrient.IRON) shouldBe null
    }

    @Test
    fun `invalid quantities are rejected`() {
        shouldThrow<IllegalArgumentException> {
            IngredientUnit(ingredientId = 1, unit = "clove", factor = 0.0)
        }
        shouldThrow<IllegalArgumentException> {
            Recipe(name = "Stir fry", type = RecipeType.MAIN, servings = 0, source = RecipeSource.MANUAL, createdAt = now, updatedAt = now)
        }
        shouldThrow<IllegalArgumentException> {
            Meal(status = MealStatus.PLANNED, portions = 0, createdAt = now)
        }
    }

    @Test
    fun `a to-taste recipe line has no unit`() {
        val line = RecipeIngredient(recipeId = 1, position = 0, originalText = "Salt", ingredientId = 5)
        shouldThrow<IllegalArgumentException> { line.copy(unit = "tsp") }
        line.copy(amount = 1.0, unit = "tsp").unit shouldBe "tsp"
    }

    @Test
    fun `marinating window allows fractional hours`() {
        val recipe = Recipe(
            name = "Lime marinade", type = RecipeType.MARINADE, servings = 4, source = RecipeSource.MANUAL,
            marinateMinHours = 0.5, marinateMaxHours = 2.0, createdAt = now, updatedAt = now,
        )
        recipe.marinateMinHours shouldBe 0.5
    }

    @Test
    fun `grocery overlays point at exactly one thing`() {
        shouldThrow<IllegalArgumentException> { GroceryManualItem(createdAt = now) }
        shouldThrow<IllegalArgumentException> { GroceryManualItem(ingredientId = 1, text = "Eggs", createdAt = now) }
        GroceryManualItem(text = "Paper towels", createdAt = now).text shouldBe "Paper towels"

        shouldThrow<IllegalArgumentException> { GroceryCartEntry(tickedAt = now) }
        shouldThrow<IllegalArgumentException> { GroceryCartEntry(ingredientId = 1, manualItemId = 2, tickedAt = now) }
        GroceryCartEntry(manualItemId = 2, tickedAt = now).manualItemId shouldBe 2

        shouldThrow<IllegalArgumentException> { GroceryDismissal(ingredientId = 1, dismissedAt = now) }
        shouldThrow<IllegalArgumentException> {
            GroceryDismissal(ingredientId = 1, dismissedShortfall = 200.0, dismissedLevel = Level.LOW, dismissedAt = now)
        }
        GroceryDismissal(ingredientId = 1, dismissedLevel = Level.LOW, dismissedAt = now).dismissedLevel shouldBe Level.LOW
    }
}
