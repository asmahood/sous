package com.asmahood.sous.ui.navigation

import com.asmahood.sous.engine.compose.ComposedMeal
import com.asmahood.sous.testing.SousJUnitRunner
import java.time.Instant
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
            CookMode(recipeId = 7, portions = 3, seasoningId = 30, sideRecipeIds = listOf(20, 21), sideSeasoningIds = listOf(0, 0)),
            meal.toCookMode(),
        )
    }

    @Test
    fun `straight to review opens the review cook mode would finish on`() {
        val review = meal.toMarkCooked()

        assertEquals(
            MarkCooked(recipeId = 7, portions = 3, seasoningId = 30, sideRecipeIds = listOf(20, 21), sideSeasoningIds = listOf(0, 0)),
            review,
        )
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

    @Test
    fun `cook now and straight to review carry each side's seasoning, glaze or dressing (#364)`() {
        val glazed = meal.copy(sideSeasoningIds = mapOf(21L to 40L))

        assertEquals(listOf(0L, 40L), glazed.toCookMode().sideSeasoningIds)
        assertEquals(listOf(0L, 40L), glazed.toMarkCooked().sideSeasoningIds)
    }

    @Test
    fun `cook now carries when to eat, and a cook timer opens it again with it (#394)`() {
        val eatAt = Instant.parse("2026-12-22T19:30:00Z")
        val route = meal.toCookMode(eatAt)

        assertEquals(eatAt.toEpochMilli(), route.eatAt)
        assertEquals(eatAt.toEpochMilli(), route.toTimerTarget().eatAt)
        assertEquals(route, route.toTimerTarget().toCookMode())
        assertNull(meal.toCookMode().eatAt)
    }

    @Test
    fun `a cook timer opens the same cook mode again, side seasonings included`() {
        val route = meal.copy(sideSeasoningIds = mapOf(21L to 40L)).toCookMode()

        assertEquals(listOf(0L, 40L), route.toTimerTarget().sideSeasoningIds)
        assertEquals(route, route.toTimerTarget().toCookMode())
    }

    @Test
    fun `the routes' side seasonings read back as side to seasoning, only with one per side`() {
        assertEquals(mapOf(21L to 40L), sideSeasoningsOf(listOf(20, 21), listOf(0, 40)))
        assertEquals(emptyMap<Long, Long>(), sideSeasoningsOf(listOf(20, 21), listOf(40)))
        assertEquals(emptyMap<Long, Long>(), sideSeasoningsOf(listOf(20, 21), emptyList()))
    }
}
