package com.asmahood.sous.ui.plan

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class SlotChoicesTest {

    private val fixture = PlanFixture()

    private fun choices(days: Int = 3) = buildSlotChoices((0L until days).map(TODAY::plusDays), fixture.entries())

    @Test
    fun `days from today, lunch then dinner, all open on an empty plan`() {
        val days = choices()

        assertEquals(listOf(TODAY, TODAY.plusDays(1), TODAY.plusDays(2)), days.map { it.date })
        days.forEachIndexed { i, day ->
            assertEquals(SlotChoice.Open(ref(i.toLong(), LUNCH)), day.lunch)
            assertEquals(SlotChoice.Open(ref(i.toLong(), DINNER)), day.dinner)
        }
    }

    @Test
    fun `cook, leftovers and skip slots are taken with what's there`() {
        fixture.meal(1, "Garlic chicken", "Rice")
        fixture.cook(1, 0, DINNER)
        fixture.leftovers(1, 1, LUNCH)
        fixture.skip(2, DINNER)

        val days = choices()

        assertEquals(SlotChoice.Open(ref(0, LUNCH)), days[0].lunch)
        assertEquals(SlotChoice.Taken(ref(0, DINNER), Occupant.Cook(listOf("Garlic chicken", "Rice"))), days[0].dinner)
        assertEquals(SlotChoice.Taken(ref(1, LUNCH), Occupant.Leftovers(listOf("Garlic chicken", "Rice"))), days[1].lunch)
        assertEquals(SlotChoice.Open(ref(1, DINNER)), days[1].dinner)
        assertEquals(SlotChoice.Taken(ref(2, DINNER), Occupant.Skip), days[2].dinner)
    }

    @Test
    fun `a seasoning isn't named`() {
        fixture.meal(1, "Grilled chicken")
        fixture.dishes += MealDish(id = 99, mealId = 1, recipeId = null, recipeName = "Lemon marinade", role = DishRole.SEASONING)
        fixture.cook(1, 0, DINNER)

        assertEquals(Occupant.Cook(listOf("Grilled chicken")), (choices(1)[0].dinner as SlotChoice.Taken).occupant)
    }

    @Test
    fun `slots past the last day are left out`() {
        fixture.skip(5, LUNCH)

        assertEquals(21, buildSlotChoices((0L until 21L).map(TODAY::plusDays), fixture.entries()).size)
        assertEquals(true, choices(3).flatMap { listOf(it.lunch, it.dinner) }.all { it is SlotChoice.Open })
    }
}
