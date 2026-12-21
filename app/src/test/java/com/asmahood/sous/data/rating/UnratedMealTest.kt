package com.asmahood.sous.data.rating

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Which seasoning of a cooked meal is whose pairing (#364). */
@RunWith(SousJUnitRunner::class)
class UnratedMealTest {

    private val steak = RateableDish(1, 10, "Steak", DishRole.MAIN)
    private val carrots = RateableDish(2, 20, "Roast carrots", DishRole.SIDE)
    private val rub = RateableDish(3, 30, "Herb rub", DishRole.SEASONING)
    private val glaze = RateableDish(4, 40, "Honey glaze", DishRole.SEASONING, forDishId = 2)

    @Test
    fun `the main's seasoning is the one that goes with it, and the side's its own`() {
        val meal = UnratedMeal(1, null, listOf(steak, carrots, glaze, rub))
        assertEquals(rub, meal.seasoning)
        assertEquals(rub, meal.seasoningOf(steak))
        assertEquals(glaze, meal.seasoningOf(carrots))
    }

    @Test
    fun `a main with only a side's glaze has no seasoning of its own`() {
        val meal = UnratedMeal(1, null, listOf(steak, carrots, glaze))
        assertNull(meal.seasoning)
        assertNull(meal.seasoningOf(steak))
    }

    @Test
    fun `a side cooked alone with its glaze rates that pairing`() {
        val meal = UnratedMeal(1, null, listOf(carrots, glaze.copy(forDishId = null)))
        assertEquals(glaze.copy(forDishId = null), meal.seasoning)
        assertEquals(glaze.copy(forDishId = null), meal.seasoningOf(carrots))
    }
}
