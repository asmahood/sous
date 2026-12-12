package com.asmahood.sous.data.plan

import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.plan.LeftoverFill
import com.asmahood.sous.engine.plan.LeftoverSlot
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Leftover slots and moving meals over a real database (#36 AC3, AC4, AC6 move). */
@RunWith(SousTestRunner::class)
class PlanLeftoversTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }
    private val dao get() = f.db.planDao()
    private val sql get() = f.db.openHelper.writableDatabase

    private fun day(n: Long): LocalDate = f.today.plusDays(n)
    private fun lunch(n: Long) = SlotRef(day(n), MealType.LUNCH)
    private fun dinner(n: Long) = SlotRef(day(n), MealType.DINNER)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        // Lunch eats 1, dinner 2; leftovers at most 2 days after cooking; recipes keep them 3 days.
        f.setSettings { it.copy(dinnerPortions = 2, lunchPortions = 1, maxLeftoverDays = 2) }
    }

    @After
    fun tearDown() = f.close()

    /** A planned Garlic chicken (& Garlic bread) cooking [portions] at [slot]. */
    private suspend fun plan(slot: SlotRef = dinner(1), portions: Int = 6): Long =
        (repository.addMeal(slot, f.garlicChicken, listOf(f.garlicBread), portions) as AddMealResult.Added).mealId

    /** A cooked Garlic chicken with its COOK slot at yesterday's dinner. */
    private fun cooked(): Long = f.meal(f.garlicChicken, MealStatus.COOKED, day(-1))

    private suspend fun leftoverItem(mealId: Long, portions: Double, useBy: LocalDate?, location: Location = Location.FRIDGE): Long =
        f.db.inventoryItemDao().insert(
            InventoryItemEntity(
                kind = InventoryKind.LEFTOVER,
                ingredientId = null,
                mealId = mealId,
                recipeId = null,
                name = "Garlic chicken",
                location = location,
                amount = portions,
                level = null,
                useBy = useBy,
                useByUserSet = false,
                addedAt = f.clock.now,
                openedAt = null,
                frozenAt = if (location == Location.FREEZER) f.clock.now else null,
            ),
        )

    private suspend fun assign(mealId: Long, vararg slots: SlotRef) =
        repository.assignLeftovers(mealId, slots.map { LeftoverAssignment(it) })

    private suspend fun assigned(mealId: Long, vararg slots: SlotRef) =
        assertTrue(assign(mealId, *slots) is AssignLeftoversResult.Assigned)

    private suspend fun slotAt(slot: SlotRef) = dao.getSlot(slot.date, slot.mealType)

    private fun leftovers(mealId: Long, slot: SlotRef, portions: Int) =
        PlanSlot(slot.date, slot.mealType, SlotKind.LEFTOVERS, mealId, portions)

    private fun slotCount() = f.inventory.count("plan_slot")

    // ---- Suggested fill (AC3) ----

    @Test
    fun `a planned meal's suggestion fills the next empty slots within its last date`() = runTest(dispatcher) {
        // 6 cooked, 2 eaten at the cook slot: 4 left, good through day 3 (2 days after cooking).
        val meal = plan()

        assertEquals(
            LeftoverFill(
                listOf(LeftoverSlot(day(2), MealType.LUNCH, 1), LeftoverSlot(day(2), MealType.DINNER, 2), LeftoverSlot(day(3), MealType.LUNCH, 1)),
                0,
            ),
            repository.suggestLeftoverFill(meal),
        )

        // Day 2 lunch skipped: day 3 dinner needs 2 with only 1 left, so 1 is unassigned.
        repository.skip(lunch(2))
        assertEquals(
            LeftoverFill(listOf(LeftoverSlot(day(2), MealType.DINNER, 2), LeftoverSlot(day(3), MealType.LUNCH, 1)), 1),
            repository.suggestLeftoverFill(meal),
        )
        assertNull(repository.suggestLeftoverFill(9_999))
    }

    @Test
    fun `the suggestion stops at the recipes' leftovers keep days when that is sooner`() = runTest(dispatcher) {
        sql.execSQL("UPDATE recipe SET leftovers_keep_days = 1 WHERE id = ${f.garlicBread}")
        val meal = plan()

        assertEquals(
            LeftoverFill(listOf(LeftoverSlot(day(2), MealType.LUNCH, 1), LeftoverSlot(day(2), MealType.DINNER, 2)), 1),
            repository.suggestLeftoverFill(meal),
        )
    }

    @Test
    fun `accepting the suggestion saves leftover slots with the meal and portions, after which nothing is left to suggest`() =
        runTest(dispatcher) {
            val meal = plan()
            val fill = repository.suggestLeftoverFill(meal)!!

            val result = repository.assignLeftovers(meal, fill.slots.map { LeftoverAssignment(SlotRef(it.date, it.mealType), it.portions) })

            val expected = listOf(leftovers(meal, lunch(2), 1), leftovers(meal, dinner(2), 2), leftovers(meal, lunch(3), 1))
            assertEquals(AssignLeftoversResult.Assigned(expected), result)
            assertEquals(expected, expected.map { slotAt(SlotRef(it.date, it.mealType))!!.let { s -> PlanSlot(s.date, s.mealType, s.kind, s.mealId, s.portions) } })
            assertEquals(LeftoverFill(emptyList(), 0), repository.suggestLeftoverFill(meal))
        }

    @Test
    fun `a cooked meal's suggestion leaves its frozen leftovers out`() = runTest(dispatcher) {
        val meal = cooked()
        leftoverItem(meal, 2.0, useBy = day(1))
        leftoverItem(meal, 3.0, useBy = day(60), location = Location.FREEZER)

        // 2 fridge portions from today on: lunch takes 1, dinner (2) doesn't fit, tomorrow's lunch takes 1.
        assertEquals(
            LeftoverFill(listOf(LeftoverSlot(day(0), MealType.LUNCH, 1), LeftoverSlot(day(1), MealType.LUNCH, 1)), 0),
            repository.suggestLeftoverFill(meal),
        )
    }

    // ---- Picking slots (AC3) ----

    @Test
    fun `picked slots are saved with their own portions`() = runTest(dispatcher) {
        val meal = plan()

        val result = repository.assignLeftovers(meal, listOf(LeftoverAssignment(dinner(3), portions = 1), LeftoverAssignment(lunch(2))))

        assertEquals(AssignLeftoversResult.Assigned(listOf(leftovers(meal, lunch(2), 1), leftovers(meal, dinner(3), 1))), result)
    }

    @Test
    fun `refusals say why and save nothing`() = runTest(dispatcher) {
        val meal = plan()
        val other = plan(dinner(2), portions = 2)
        val slots = slotCount()

        assertEquals(AssignLeftoversResult.MealNotFound, assign(9_999, lunch(2)))
        assertEquals(
            AssignLeftoversResult.SlotTaken(dinner(2), PlanSlot(day(2), MealType.DINNER, SlotKind.COOK, other)),
            assign(meal, lunch(2), dinner(2)),
        )
        // Same day, before the dinner it's cooked at.
        assertEquals(AssignLeftoversResult.NotAfterCook(lunch(1)), assign(meal, lunch(1), lunch(2)))
        // Good through day 3 (2 days after cooking).
        assertEquals(AssignLeftoversResult.PastUseBy(lunch(4), day(3)), assign(meal, lunch(2), lunch(4)))
        // 4 left: lunch 2 takes 2 and lunch 3 takes 1, so dinner 3 finds 1 of the 2 it eats.
        assertEquals(
            AssignLeftoversResult.NotEnoughPortions(dinner(3), 1),
            repository.assignLeftovers(
                meal,
                listOf(LeftoverAssignment(lunch(2), 2), LeftoverAssignment(lunch(3)), LeftoverAssignment(dinner(3))),
            ),
        )
        assertEquals(slots, slotCount())
    }

    @Test
    fun `existing leftover slots count against what is left`() = runTest(dispatcher) {
        val meal = plan()
        assigned(meal, dinner(2), lunch(3))

        assertEquals(AssignLeftoversResult.NotEnoughPortions(dinner(3), 1), assign(meal, dinner(3)))
        assertEquals(AssignLeftoversResult.Assigned(listOf(leftovers(meal, lunch(2), 1))), assign(meal, lunch(2)))
    }

    @Test
    fun `bad input is rejected`() = runTest(dispatcher) {
        val meal = plan()
        assertThrows { repository.assignLeftovers(meal, emptyList()) }
        assertThrows { assign(meal, lunch(2), lunch(2)) }
        assertThrows { repository.assignLeftovers(meal, listOf(LeftoverAssignment(lunch(2), 0))) }
    }

    // ---- Later, from any session (AC4) ----

    @Test
    fun `a cooked meal's fridge and frozen leftovers fill slots, frozen ones past max leftover days`() = runTest(dispatcher) {
        val meal = cooked()
        leftoverItem(meal, 2.0, useBy = day(1))
        leftoverItem(meal, 3.0, useBy = day(60), location = Location.FREEZER)

        assigned(meal, dinner(0), dinner(1))
        // Three weeks on only the freezer can cover it.
        assertEquals(
            AssignLeftoversResult.Assigned(listOf(leftovers(meal, dinner(21), 1))),
            repository.assignLeftovers(meal, listOf(LeftoverAssignment(dinner(21), 1))),
        )
        assertEquals(AssignLeftoversResult.NotEnoughPortions(lunch(2), 0), assign(meal, lunch(2)))
        assertEquals(AssignLeftoversResult.PastUseBy(lunch(61), day(60)), assign(meal, lunch(61)))
        assertEquals(AssignLeftoversResult.NotAfterCook(lunch(-1)), assign(meal, lunch(-1)))
    }

    @Test
    fun `a cooked meal's fridge leftovers stop at max leftover days after cooking`() = runTest(dispatcher) {
        val meal = cooked() // yesterday: good through tomorrow even though the item says day 5
        leftoverItem(meal, 4.0, useBy = day(5))

        assertEquals(AssignLeftoversResult.PastUseBy(lunch(2), day(1)), assign(meal, lunch(2)))
    }

    @Test
    fun `leftovers eaten or thrown out since cooking and eaten slots are accounted for`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftoverItem(meal, 3.0, useBy = day(1))
        // An eaten slot doesn't claim: its portions already left the item.
        sql.execSQL(
            "INSERT INTO plan_slot (date, meal_type, kind, meal_id, portions, consumed_at) VALUES (?, 'LUNCH', 'LEFTOVERS', ?, 2, 1)",
            arrayOf<Any>(day(0).toEpochDay(), meal),
        )
        assertEquals(AssignLeftoversResult.NotEnoughPortions(lunch(1), 3), repository.assignLeftovers(meal, listOf(LeftoverAssignment(lunch(1), 4))))

        sql.execSQL("UPDATE inventory_item SET amount = 1 WHERE id = $item")
        assertEquals(AssignLeftoversResult.NotEnoughPortions(dinner(0), 1), assign(meal, dinner(0)))
        sql.execSQL("UPDATE inventory_item SET amount = 0 WHERE id = $item")
        assertEquals(AssignLeftoversResult.NotEnoughPortions(lunch(1), 0), assign(meal, lunch(1)))
    }

    @Test
    fun `options for an empty slot list planned and cooked meals with leftovers good that day`() = runTest(dispatcher) {
        val planned = plan(dinner(0), portions = 4) // 2 left, good through day 2
        val frozen = cooked()
        leftoverItem(frozen, 3.0, useBy = day(60), location = Location.FREEZER)
        val expired = f.meal(f.chickenStew, MealStatus.COOKED, day(-3))
        leftoverItem(expired, 2.0, useBy = day(-1))
        val eatenUp = plan(lunch(-1), portions = 3)
        sql.execSQL("UPDATE meal SET status = 'COOKED' WHERE id = $eatenUp")
        val allAssigned = plan(lunch(0), portions = 2) // 1 left, assigned below
        assigned(allAssigned, lunch(1))

        assertEquals(
            listOf(
                LeftoverOption(planned, "Garlic chicken & Garlic bread", MealStatus.PLANNED, 2, day(2), frozen = false),
                LeftoverOption(frozen, "dish", MealStatus.COOKED, 3, day(60), frozen = true),
            ),
            repository.leftoverOptions(dinner(1)),
        )
        // Past day 2 only the freezer is left.
        assertEquals(listOf(frozen), repository.leftoverOptions(dinner(3)).map { it.mealId })
        // Taken, and past slots, have none.
        assertTrue(repository.leftoverOptions(lunch(1)).isEmpty())
        assertTrue(repository.leftoverOptions(dinner(-1)).isEmpty())
    }

    // ---- Unassign ----

    @Test
    fun `unassigning empties an uneaten leftovers slot and nothing else`() = runTest(dispatcher) {
        val meal = plan()
        assigned(meal, lunch(2))
        repository.skip(dinner(2))

        assertTrue(repository.unassignLeftovers(lunch(2)))
        assertNull(slotAt(lunch(2)))
        assertFalse(repository.unassignLeftovers(lunch(2)))
        assertFalse(repository.unassignLeftovers(dinner(1))) // the COOK slot
        assertFalse(repository.unassignLeftovers(dinner(2))) // a Skip
        sql.execSQL(
            "INSERT INTO plan_slot (date, meal_type, kind, meal_id, portions, consumed_at) VALUES (?, 'LUNCH', 'LEFTOVERS', ?, 1, 1)",
            arrayOf<Any>(day(3).toEpochDay(), meal),
        )
        assertFalse(repository.unassignLeftovers(lunch(3))) // eaten
        assertEquals(3, slotCount())
    }

    // ---- Move (AC6) ----

    @Test
    fun `moving keeps the cook slot's portions and leftover slots it still covers`() = runTest(dispatcher) {
        val meal = plan()
        sql.execSQL("UPDATE plan_slot SET portions = 2 WHERE meal_id = $meal AND kind = 'COOK'")
        assigned(meal, lunch(2), dinner(2), lunch(3))

        // Cooking today: good through day 2, so day 3's lunch loses its leftovers.
        assertEquals(MoveMealResult.Moved(listOf(lunch(3))), repository.moveMeal(meal, dinner(0)))

        assertNull(slotAt(dinner(1)))
        val cook = slotAt(dinner(0))!!
        assertEquals(SlotKind.COOK to meal, cook.kind to cook.mealId)
        assertEquals(2, cook.portions)
        assertNull(slotAt(lunch(3)))
        assertEquals(meal, slotAt(lunch(2))!!.mealId)
        assertEquals(meal, slotAt(dinner(2))!!.mealId)
    }

    @Test
    fun `moving past its leftover slots clears them all`() = runTest(dispatcher) {
        val meal = plan()
        assigned(meal, lunch(2), dinner(2), lunch(3))

        assertEquals(MoveMealResult.Moved(listOf(lunch(2), dinner(2), lunch(3))), repository.moveMeal(meal, dinner(3)))
        assertEquals(1, slotCount())
    }

    @Test
    fun `moving from lunch to dinner eats more at the cook slot and clears what no longer fits`() = runTest(dispatcher) {
        val meal = plan(lunch(1), portions = 4) // lunch eats 1: 3 left
        assigned(meal, lunch(2), dinner(2))

        // Dinner eats 2: 2 left, lunch 2 takes 1, dinner 2 can't have 2.
        assertEquals(MoveMealResult.Moved(listOf(dinner(2))), repository.moveMeal(meal, dinner(1)))
        assertEquals(meal, slotAt(lunch(2))!!.mealId)
    }

    @Test
    fun `a move to a taken slot, of a missing or cooked meal, changes nothing`() = runTest(dispatcher) {
        val meal = plan()
        assigned(meal, lunch(2))
        repository.skip(dinner(3))
        val cooked = cooked()
        val slots = slotCount()

        assertEquals(MoveMealResult.SlotTaken(leftovers(meal, lunch(2), 1)), repository.moveMeal(meal, lunch(2)))
        assertEquals(MoveMealResult.SlotTaken(PlanSlot(day(3), MealType.DINNER, SlotKind.SKIP)), repository.moveMeal(meal, dinner(3)))
        assertEquals(MoveMealResult.NotFound, repository.moveMeal(9_999, dinner(4)))
        assertEquals(MoveMealResult.NotPlanned, repository.moveMeal(cooked, dinner(4)))
        assertEquals(MoveMealResult.Moved(emptyList()), repository.moveMeal(meal, dinner(1)))
        assertEquals(slots, slotCount())
        assertEquals(meal, slotAt(dinner(1))!!.mealId)
    }

    // ---- Portions ----

    @Test
    fun `fewer portions clear the leftover slots no longer covered, more clear none`() = runTest(dispatcher) {
        val meal = plan()
        assigned(meal, lunch(2), dinner(2), lunch(3))

        assertEquals(PlanChangeResult.Changed(emptyList()), repository.setPortions(meal, 8))
        // 4 cooked, 2 eaten: lunch 2 takes 1, dinner 2 can't have 2, lunch 3 takes the last.
        assertEquals(PlanChangeResult.Changed(listOf(dinner(2))), repository.setPortions(meal, 4))
        assertNull(slotAt(dinner(2)))
        assertEquals(meal, slotAt(lunch(3))!!.mealId)
    }

    @Test
    fun `swapping to a recipe that keeps leftovers fewer days clears the slots it no longer covers`() = runTest(dispatcher) {
        val meal = plan()
        assigned(meal, lunch(2), dinner(2), lunch(3))
        val quick = f.recipe("Quick salad", RecipeType.SIDE)
        sql.execSQL("UPDATE recipe SET leftovers_keep_days = 1 WHERE id = $quick")
        val bread = dao.getDishes(meal).first { it.recipeId == f.garlicBread }

        assertEquals(SwapDishResult.Swapped(listOf(lunch(3))), repository.swapDish(meal, bread.id, quick))
        assertNull(slotAt(lunch(3)))
        assertEquals(meal, slotAt(dinner(2))!!.mealId)
    }

    // ---- Uncovered slots ----

    @Test
    fun `uncovered slots are reported, not cleared`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftoverItem(meal, 3.0, useBy = day(1))
        assigned(meal, dinner(0), lunch(1))
        val planned = plan(dinner(2))
        assigned(planned, lunch(3), dinner(3))
        assertTrue(repository.uncoveredLeftoverSlots(day(0)).isEmpty())

        // Some of the cooked meal's leftovers eaten from the kitchen, and the planned meal's recipes
        // now keep leftovers no later than the day they're cooked.
        sql.execSQL("UPDATE inventory_item SET amount = 2 WHERE id = $item")
        sql.execSQL("UPDATE recipe SET leftovers_keep_days = 0")

        assertEquals(
            listOf(leftovers(meal, lunch(1), 1), leftovers(planned, lunch(3), 1), leftovers(planned, dinner(3), 2)),
            repository.uncoveredLeftoverSlots(day(0)),
        )
        assertEquals(listOf(leftovers(planned, lunch(3), 1), leftovers(planned, dinner(3), 2)), repository.uncoveredLeftoverSlots(day(2)))
        assertEquals(6, slotCount())
    }

    private suspend fun assertThrows(block: suspend () -> Unit) {
        val thrown = runCatching { block() }.exceptionOrNull()
        assertTrue("expected IllegalArgumentException, got $thrown", thrown is IllegalArgumentException)
    }
}
