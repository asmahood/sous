package com.asmahood.sous.ui.today

import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.scaling.ScaledRecipe
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.recipes.NutritionFilter
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What can I make's Snacks and Desserts (#368 AC2), and snack servings on the Leftovers card (AC4). */
@RunWith(SousJUnitRunner::class)
class TodaySnacksTest {

    private val chicken = recipe(1, "Garlic chicken")
    private val rice = recipe(2, "Rice", RecipeType.SIDE)
    private val proteinBalls = recipe(10, "Protein balls", RecipeType.SNACK).copy(servings = 12)
    private val smoothie = recipe(11, "Protein smoothie", RecipeType.SNACK).copy(servings = 1)
    private val granola = recipe(12, "Granola bars", RecipeType.SNACK).copy(servings = 8)
    private val brownies = recipe(13, "Brownies", RecipeType.DESSERT).copy(servings = 9)

    private val whey = ingredient(50, "Whey protein")
    private val oats = ingredient(51, "Oats")

    /** [recipe] matched for one batch, at its own servings, in [bucket] missing [missing]. */
    private fun batchMatch(recipe: Recipe, bucket: Bucket = Bucket.READY, missing: Int = 0) = RecipeMatch(
        recipe = ScaledRecipe(recipe, recipe.servings, 1.0, emptyList()),
        lines = emptyList(),
        missing = (1..missing).map { ingredient(100L + it, "missing $it") },
        bucket = bucket,
        caveats = emptyList(),
    )

    /**
     * Chicken and rice are tonight's suggestions. The snacks and the dessert aren't suggested for
     * dinner, only matched: the smoothie and protein balls are Ready (balls High in protein, from
     * 60 g of whey a serving), the granola bars Almost, the brownies Needs shopping.
     */
    private fun kitchen(): KitchenState {
        val base = kitchenState(listOf(suggestion(chicken), suggestion(rice)))
        val offPlan = listOf(
            batchMatch(proteinBalls),
            batchMatch(smoothie),
            batchMatch(granola, Bucket.ALMOST, missing = 1),
            batchMatch(brownies, Bucket.NEEDS_SHOPPING, missing = 3),
        )
        return base.copy(
            snapshot = base.snapshot.copy(
                recipes = base.snapshot.recipes + listOf(proteinBalls, smoothie, granola, brownies),
                ingredients = listOf(whey, oats),
                recipeIngredients = listOf(
                    RecipeIngredient(1, proteinBalls.id, 0, "whey", whey.id, amount = 720.0, unit = "g"),
                    RecipeIngredient(2, smoothie.id, 0, "oats", oats.id, amount = 40.0, unit = "g"),
                ),
                ingredientNutrition = listOf(
                    IngredientNutrition(whey.id, proteinG = 80.0, source = NutritionSource.SEED),
                    IngredientNutrition(oats.id, proteinG = 13.0, source = NutritionSource.SEED),
                ),
            ),
            matches = base.matches + offPlan.associateBy { it.recipe.recipe.id },
        )
    }

    private fun KitchenState.loaded(filter: RecipeTypeFilter, nutrition: NutritionFilter = NutritionFilter()) =
        toTodayUiState(filter, emptySet(), nutrition) as TodayUiState.Loaded

    private fun TodayUiState.Loaded.names() = sections.flatMap { s -> s.cards.map { it.name } }

    @Test
    fun `Snacks shows every snack by readiness, from its batch match, and takes no slot`() {
        val state = kitchen().loaded(RecipeTypeFilter.SNACKS)

        assertEquals(listOf("Protein balls", "Protein smoothie", "Granola bars"), state.names())
        assertEquals(listOf(2, 1, 0), state.sections.map { it.total })
        assertNull(state.slot)
        val balls = state.sections.first().cards.first()
        assertEquals(12, balls.batchServings)
        assertTrue(balls.offPlan)
        assertTrue(balls.reasons.isEmpty())
        assertEquals(listOf("missing 1"), state.sections[1].cards.single().missing)
    }

    @Test
    fun `Desserts shows only desserts`() {
        assertEquals(listOf("Brownies"), kitchen().loaded(RecipeTypeFilter.DESSERTS).names())
    }

    @Test
    fun `fewest missing first within a bucket, then by name`() {
        val base = kitchen()
        val state = base.copy(
            matches = base.matches + mapOf(
                granola.id to batchMatch(granola, Bucket.ALMOST, missing = 2),
                smoothie.id to batchMatch(smoothie, Bucket.ALMOST, missing = 1),
            ),
        ).loaded(RecipeTypeFilter.SNACKS)

        assertEquals(listOf("Protein smoothie", "Granola bars"), state.sections[1].cards.map { it.name })
    }

    @Test
    fun `Mains, Sides and All never offer a snack or dessert`() {
        val kitchen = kitchen()
        assertEquals(listOf("Garlic chicken"), kitchen.loaded(RecipeTypeFilter.MAINS).names())
        assertEquals(listOf("Rice"), kitchen.loaded(RecipeTypeFilter.SIDES).names())
        val all = kitchen.loaded(RecipeTypeFilter.ALL)
        assertEquals(listOf("Garlic chicken", "Rice"), all.names())
        assertTrue(all.sections.flatMap { it.cards }.none { it.offPlan })
        assertEquals(kitchen.snapshot.today, all.slot?.date)
    }

    @Test
    fun `the Nutrition filter narrows snacks to High in protein`() {
        val state = kitchen().loaded(RecipeTypeFilter.SNACKS, NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN)))

        assertEquals(listOf("Protein balls"), state.names())
        assertFalse(state.hiddenByNutrition)
    }

    @Test
    fun `a kitchen with only snacks still has something to make`() {
        val base = kitchenState(emptyList())
        val state = base.copy(
            snapshot = base.snapshot.copy(recipes = listOf(smoothie)),
            matches = mapOf(smoothie.id to batchMatch(smoothie)),
        )

        assertEquals(listOf("Protein smoothie"), state.loaded(RecipeTypeFilter.SNACKS).names())
        assertTrue(state.toTodayUiState(RecipeTypeFilter.MAINS, emptySet()) is TodayUiState.Loaded)
    }

    @Test
    fun `snack servings join the leftovers by use-by, and a made-ahead rub doesn't`() {
        val today = LocalDate.of(2026, 12, 21)
        val now = Instant.parse("2026-12-21T12:00:00Z")
        val chili = InventoryEntry.Leftover(1, 5, "Chili", Location.FRIDGE, 2.0, today.plusDays(2), false, now, null)
        val balls = InventoryEntry.Prepared(2, proteinBalls.id, "Protein balls", Location.FRIDGE, level = null, servings = 11.0, useBy = today.plusDays(1), useByUserSet = false, addedAt = now)
        val rub = InventoryEntry.Prepared(3, 20, "Cajun rub", Location.PANTRY, level = Level.FULL, useBy = today.plusDays(100), useByUserSet = false, addedAt = now)

        val lines = listOf(chili, rub, balls).toLeftoverLines(today, useSoonWindowDays = 2)

        assertEquals(listOf("Protein balls", "Chili"), lines.map { it.name })
        assertEquals("11", lines.first().portions)
        assertEquals(11.0, lines.first().portionsLeft, 0.0)
        assertEquals(2L, lines.first().itemId)
    }
}
