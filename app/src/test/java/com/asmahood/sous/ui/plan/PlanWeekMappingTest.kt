package com.asmahood.sous.ui.plan

import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.plan.FrozenDraw
import com.asmahood.sous.engine.plan.FrozenMadeAhead
import com.asmahood.sous.data.plan.planWindow
import com.asmahood.sous.testing.SousJUnitRunner
import java.time.DayOfWeek
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.recipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class PlanWeekMappingTest {

    private val plan = PlanFixture()

    private fun weeks(kitchen: com.asmahood.sous.data.kitchen.KitchenState = plan.kitchen()) =
        buildPlanDays(WINDOW, plan.entries(), kitchen).weeks

    private fun List<WeekUi>.day(days: Long) = flatMap { it.days }.single { it.date == TODAY.plusDays(days) }

    private fun List<WeekUi>.slot(days: Long, type: com.asmahood.sous.engine.model.MealType) =
        day(days).let { if (type == LUNCH) it.lunch else it.dinner }

    @Test
    fun `this week and next week, each day with an empty lunch and dinner`() {
        val weeks = weeks()

        assertEquals(listOf(0, 1), weeks.map { it.index })
        assertEquals(listOf(TODAY, TODAY.plusDays(7)), weeks.map { it.start })
        assertEquals((0L until 14L).map { TODAY.plusDays(it) }, weeks.flatMap { it.days }.map { it.date })
        weeks.flatMap { it.days }.forEach { day ->
            assertEquals(SlotUi.Empty(com.asmahood.sous.data.plan.SlotRef(day.date, LUNCH)), day.lunch)
            assertEquals(SlotUi.Empty(com.asmahood.sous.data.plan.SlotRef(day.date, DINNER)), day.dinner)
            assertTrue(day.prep.isEmpty())
        }
    }

    @Test
    fun `a cook slot shows its dishes and portions, and an override as eaten here`() {
        plan.meal(1, "Roast chicken", "Rice", "Peas", portions = 2)
        plan.cook(1, 1, DINNER, portions = 2)
        plan.meal(2, "Soup", portions = 3)
        plan.cook(2, 2, LUNCH)

        val weeks = weeks()

        val roast = weeks.slot(1, DINNER) as SlotUi.Cook
        assertEquals(listOf("Roast chicken", "Rice", "Peas"), roast.dishes)
        assertEquals(2, roast.portions)
        assertEquals(2, roast.eatsHere)
        assertEquals(false, roast.cooked)
        assertEquals(0, roast.unassigned)
        assertNull(roast.accent)

        val soup = weeks.slot(2, LUNCH) as SlotUi.Cook
        assertNull(soup.eatsHere)
        assertEquals(2, soup.unassigned) // 3 cooked, 1 eaten at lunch
    }

    @Test
    fun `a skip is a skip`() {
        plan.skip(2, DINNER)

        assertEquals(SlotUi.Skip(ref(2, DINNER)), weeks().slot(2, DINNER))
    }

    @Test
    fun `a session and its leftover slots share an accent, with unassigned portions on the cook`() {
        plan.meal(1, "Chili", portions = 6)
        plan.cook(1, 0, DINNER) // eats 2
        plan.leftovers(1, 1, LUNCH) // 1
        plan.leftovers(1, 2, LUNCH, portions = 2)
        plan.meal(2, "Curry", portions = 4)
        plan.cook(2, 3, DINNER)
        plan.leftovers(2, 4, DINNER)

        val weeks = weeks()

        val chili = weeks.slot(0, DINNER) as SlotUi.Cook
        assertEquals(listOf(ref(1, LUNCH), ref(2, LUNCH)), chili.leftoverSlots)
        assertEquals(1, chili.unassigned)
        val first = weeks.slot(1, LUNCH) as SlotUi.Leftovers
        val second = weeks.slot(2, LUNCH) as SlotUi.Leftovers
        assertEquals(listOf("Chili"), first.dishes)
        assertEquals(SessionRef.Slot(ref(0, DINNER)), first.from)
        assertNull(first.portions)
        assertEquals(2, second.portions)
        assertEquals(chili.accent, first.accent)
        assertEquals(chili.accent, second.accent)

        val curry = weeks.slot(3, DINNER) as SlotUi.Cook
        assertEquals(curry.accent, (weeks.slot(4, DINNER) as SlotUi.Leftovers).accent)
        assertNotEquals(chili.accent, curry.accent)
        assertEquals(0, curry.unassigned)
    }

    @Test
    fun `leftovers of a meal cooked off the plan before today say when it was cooked`() {
        plan.meal(1, "Lasagne", portions = 4, status = MealStatus.COOKED, cookedAt = TODAY.minusDays(1).atTime(19, 0).toInstant(java.time.ZoneOffset.UTC))
        plan.leftovers(1, 0, LUNCH)

        val leftovers = weeks().slot(0, LUNCH) as SlotUi.Leftovers

        assertEquals(SessionRef.CookedOn(TODAY.minusDays(1)), leftovers.from)
        assertEquals(0, leftovers.accent)
    }

    @Test
    fun `a cooked meal shows what it cooked, what was eaten and its unassigned leftovers from the cook record`() {
        // Mark as cooked off the plan: 4 cooked, 2 kept, and the slot it adds carries the 4 cooked.
        plan.meal(1, "Salmon with rice", portions = 4, status = MealStatus.COOKED, cookedAt = TODAY.atTime(8, 0).toInstant(java.time.ZoneOffset.UTC), leftoverPortions = 2)
        plan.cook(1, 0, DINNER, portions = 4)
        plan.meal(2, "Chili", portions = 6, status = MealStatus.COOKED, cookedAt = TODAY.atTime(8, 0).toInstant(java.time.ZoneOffset.UTC), leftoverPortions = 3)
        plan.cook(2, 0, LUNCH)
        plan.leftovers(2, 1, LUNCH) // 1 of the 3 kept

        val weeks = weeks()

        val salmon = weeks.slot(0, DINNER) as SlotUi.Cook
        assertTrue(salmon.cooked)
        assertEquals(4, salmon.portions)
        assertEquals(2, salmon.eatsHere)
        assertEquals(2, salmon.unassigned)
        val chili = weeks.slot(0, LUNCH) as SlotUi.Cook
        assertEquals(6, chili.portions)
        assertEquals(3, chili.eatsHere)
        assertEquals(2, chili.unassigned)
    }

    @Test
    fun `a cooked meal on the plan is marked cooked`() {
        plan.meal(1, "Tacos", portions = 2, status = MealStatus.COOKED, cookedAt = TODAY.atTime(8, 0).toInstant(java.time.ZoneOffset.UTC))
        plan.cook(1, 0, LUNCH)

        assertTrue((weeks().slot(0, LUNCH) as SlotUi.Cook).cooked)
    }

    @Test
    fun `thawing shows the day before the cook, or today for a cook today`() {
        plan.meal(1, "Roast chicken", portions = 2)
        plan.cook(1, 3, DINNER)
        plan.meal(2, "Fish pie", portions = 2)
        plan.cook(2, 0, DINNER)
        val kitchen = plan.kitchen(
            ingredients = listOf(ingredient(7, "Chicken thighs"), ingredient(8, "Peas"), ingredient(9, "Cod")),
            frozenDraws = listOf(FrozenDraw(1, 7, 500.0), FrozenDraw(1, 8, 100.0), FrozenDraw(2, 9, 300.0)),
        )

        val weeks = weeks(kitchen = kitchen)

        assertEquals(listOf(PrepUi.Thaw(listOf("Chicken thighs", "Peas"), ref(3, DINNER))), weeks.day(2).prep)
        assertEquals(listOf(PrepUi.Thaw(listOf("Cod"), ref(0, DINNER))), weeks.day(0).prep)
        assertTrue(weeks.day(3).prep.isEmpty())
    }

    @Test
    fun `a frozen made-ahead rub thaws with the meal's ingredients`() {
        plan.meal(1, "Cajun chicken", portions = 2)
        plan.cook(1, 2, DINNER)
        val rub = InventoryItem(
            id = 40, kind = InventoryKind.PREPARED, recipeId = 5, name = "Cajun rub",
            location = Location.FREEZER, level = Level.FULL, useBy = null, addedAt = java.time.Instant.EPOCH,
        )
        val kitchen = plan.kitchen(
            ingredients = listOf(ingredient(7, "Chicken thighs")),
            inventory = listOf(rub),
            frozenDraws = listOf(FrozenDraw(1, 7, 500.0)),
            frozenMadeAhead = listOf(FrozenMadeAhead(mealId = 1, batchId = 40, recipeId = 5)),
        )

        assertEquals(listOf(PrepUi.Thaw(listOf("Chicken thighs", "Cajun rub"), ref(2, DINNER))), weeks(kitchen = kitchen).day(1).prep)
    }

    @Test
    fun `a meal's marinade shows on the day it must start, if that is before the cook day`() {
        // The time is the dish's (#387); a marinade's own hours don't count.
        val marinated = { id: Long, name: String, hours: Double? ->
            recipe(id, name).copy(seasoning = Seasoning.MARINATED, marinateMinHours = hours)
        }
        val marinade = { id: Long, name: String -> recipe(id, name).copy(type = RecipeType.MARINADE, marinateMinHours = 99.0) }
        plan.meal(1, "Bulgogi", "Rice", mainRecipeId = 20)
        plan.seasoning(1, 30, "Soy-pear marinade")
        plan.cook(1, 3, DINNER) // 18:00 - 30 h: the day before at 12:00
        plan.meal(2, "Lemon chicken", mainRecipeId = 21)
        plan.seasoning(2, 31, "Lemon marinade")
        plan.cook(2, 4, DINNER) // 4 h: the same day
        plan.meal(3, "Tandoori", mainRecipeId = 22)
        plan.seasoning(3, 32, "Yogurt marinade")
        plan.cook(3, 5, LUNCH) // 12:00 - 13 h: the day before at 23:00
        plan.meal(4, "Stew", mainRecipeId = 23) // marinated, but no marinade chosen
        plan.cook(4, 6, DINNER)

        val recipes = listOf(
            marinated(20, "Bulgogi", 30.0),
            marinated(21, "Lemon chicken", 4.0),
            marinated(22, "Tandoori", 13.0),
            marinated(23, "Stew", 30.0),
            marinade(30, "Soy-pear marinade"),
            marinade(31, "Lemon marinade"),
            marinade(32, "Yogurt marinade"),
        )
        val weeks = weeks(kitchen = plan.kitchen(recipes = recipes))

        assertEquals(listOf(PrepUi.Marinate("Bulgogi", "Soy-pear marinade", ref(3, DINNER))), weeks.day(2).prep)
        assertEquals(listOf(PrepUi.Marinate("Tandoori", "Yogurt marinade", ref(5, LUNCH))), weeks.day(4).prep)
        assertTrue(weeks.day(3).prep.isEmpty())
        assertTrue(weeks.day(5).prep.isEmpty())
    }

    @Test
    fun `prep due before today shows today`() {
        val base = recipe(20, "Bulgogi").copy(seasoning = Seasoning.MARINATED, marinateMinHours = 48.0)
        val marinade = recipe(30, "Soy-pear marinade").copy(type = RecipeType.MARINADE)
        plan.meal(1, "Bulgogi", mainRecipeId = 20)
        plan.seasoning(1, 30, "Soy-pear marinade")
        plan.cook(1, 1, LUNCH) // starts two days before: yesterday

        val weeks = weeks(kitchen = plan.kitchen(recipes = listOf(base, marinade)))

        assertEquals(listOf(PrepUi.Marinate("Bulgogi", "Soy-pear marinade", ref(1, LUNCH), tooLate = true)), weeks.day(0).prep)
    }

    @Test
    fun `prep due later today isn't too late yet`() {
        val base = recipe(20, "Bulgogi").copy(seasoning = Seasoning.MARINATED, marinateMinHours = 30.0)
        val marinade = recipe(30, "Soy-pear marinade").copy(type = RecipeType.MARINADE)
        plan.meal(1, "Bulgogi", mainRecipeId = 20)
        plan.seasoning(1, 30, "Soy-pear marinade")
        plan.cook(1, 1, DINNER) // 18:00 - 30 h: today at 12:00, and it's 09:00

        val weeks = weeks(kitchen = plan.kitchen(recipes = listOf(base, marinade)))

        assertEquals(listOf(PrepUi.Marinate("Bulgogi", "Soy-pear marinade", ref(1, DINNER), tooLate = false)), weeks.day(0).prep)
    }

    // ---- Two weeks (#372) ----

    @Test
    fun `this week's days before today are earlier days, with their meals and no prep`() {
        plan.meal(1, "Tacos", portions = 2, status = MealStatus.COOKED)
        plan.cook(1, -1, DINNER)
        val window = planWindow(TODAY, DayOfWeek.MONDAY) // Mon 7 Dec to Sun 20 Dec

        val days = buildPlanDays(window, plan.entries(), plan.kitchen())

        assertEquals(listOf(TODAY.minusDays(1)), days.earlier.map { it.date })
        assertEquals(listOf("Tacos"), (days.earlier.single().dinner as SlotUi.Cook).dishes)
        assertTrue(days.earlier.single().prep.isEmpty())
        assertEquals(TODAY, days.weeks[0].days.first().date)
        assertEquals(TODAY.plusDays(5), days.weeks[0].days.last().date)
        assertEquals((6L..12L).map(TODAY::plusDays), days.weeks[1].days.map { it.date })
        // A sheet opens on this week from today, next week and later; not on a past day.
        assertTrue(days.openable.none { it.date.isBefore(TODAY) })
    }

    @Test
    fun `later lists the days beyond next week with a meal, and their prep shows when due`() {
        plan.meal(1, "Roast chicken", portions = 2)
        plan.cook(1, 14, DINNER) // the day after next week ends
        plan.meal(2, "Lasagne", portions = 4)
        plan.cook(2, 30, DINNER)
        plan.leftovers(2, 31, LUNCH)
        plan.skip(40, DINNER) // a skip alone isn't listed
        val kitchen = plan.kitchen(
            ingredients = listOf(ingredient(7, "Chicken thighs")),
            frozenDraws = listOf(FrozenDraw(1, 7, 500.0)),
        )

        val days = buildPlanDays(WINDOW, plan.entries(), kitchen)

        assertEquals(listOf(14L, 30L, 31L).map(TODAY::plusDays), days.later.map { it.date })
        assertTrue(days.later[2].lunch is SlotUi.Leftovers)
        assertTrue(days.weeks.flatMap { it.days }.none { it.date.isAfter(WINDOW.end) })
        // The roast thaws the day before: the last day of next week.
        assertEquals(listOf(PrepUi.Thaw(listOf("Chicken thighs"), ref(14, DINNER))), days.weeks[1].days.last().prep)
    }
}
