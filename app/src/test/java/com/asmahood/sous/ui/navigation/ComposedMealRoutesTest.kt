package com.asmahood.sous.ui.navigation

import com.asmahood.sous.engine.compose.ComposedMeal
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** A composed meal's Cook now and Straight to review cook every dish of it (#34 AC6). */
@RunWith(SousJUnitRunner::class)
class ComposedMealRoutesTest {

    private val meal = ComposedMeal(mainId = 7, sideIds = listOf(20, 21), seasoningId = 30, portions = 3)

    @Test
    fun `cook mode cooks the main off-plan with its sides and rub at the meal's portions`() {
        assertEquals(
            CookMode(recipeId = 7, portions = 3, seasoningId = 30, sideRecipeIds = listOf(20, 21)),
            meal.toCookMode(),
        )
    }

    @Test
    fun `straight to review opens the review cook mode would finish on`() {
        val review = meal.toMarkCooked()

        assertEquals(MarkCooked(recipeId = 7, portions = 3, seasoningId = 30, sideRecipeIds = listOf(20, 21)), review)
        assertNull(review.mealId)
        assertNull(review.substitutes)
    }

    @Test
    fun `a meal with no sides and no rub cooks just the main`() {
        val plain = ComposedMeal(mainId = 7, portions = 2)

        assertEquals(CookMode(recipeId = 7, portions = 2), plain.toCookMode())
        assertEquals(MarkCooked(recipeId = 7, portions = 2), plain.toMarkCooked())
    }

    @Test
    fun `the plan routes carry each side's seasoning in side order, 0 for none`() {
        val glazed = meal.copy(sideSeasoningIds = mapOf(21L to 40L))

        assertEquals(listOf(0L, 40L), glazed.sideSeasoningList())
        assertEquals(listOf(0L, 0L), meal.sideSeasoningList())
    }
}
