package com.asmahood.sous.data.plan

import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Per-slot portions over a real database (#39 AC1-AC3). */
@RunWith(SousTestRunner::class)
class SlotPortionsTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }
    private val dao get() = f.db.planDao()

    private fun day(n: Long): LocalDate = f.today.plusDays(n)
    private fun lunch(n: Long) = SlotRef(day(n), MealType.LUNCH)
    private fun dinner(n: Long) = SlotRef(day(n), MealType.DINNER)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        // Lunch eats 1, dinner 2; leftovers at most 2 days after cooking. Garlic chicken serves 2.
        f.setSettings { it.copy(dinnerPortions = 2, lunchPortions = 1, maxLeftoverDays = 2) }
    }

    @After
    fun tearDown() = f.close()

    /** A planned Garlic chicken cooking [portions] at [slot] (the default when null). */
    private suspend fun plan(slot: SlotRef = dinner(1), portions: Int? = 6): Long =
        (repository.addMeal(slot, f.garlicChicken, portions = portions) as AddMealResult.Added).mealId

    private suspend fun assigned(mealId: Long, vararg slots: SlotRef) = assertTrue(
        repository.assignLeftovers(mealId, slots.map { LeftoverAssignment(it) }) is AssignLeftoversResult.Assigned,
    )

    private suspend fun override(slot: SlotRef): Int? = dao.getSlotPortions(slot.date, slot.mealType)?.portions

    private suspend fun slotAt(slot: SlotRef) = dao.getSlot(slot.date, slot.mealType)

    private suspend fun set(slot: SlotRef, portions: Int?) = repository.setSlotPortions(slot, portions)

    private suspend fun uncoveredToday(): List<SlotRef> =
        repository.uncoveredLeftoverSlots(f.today).map { SlotRef(it.date, it.mealType) }

    // ---- Empty and Skip slots (AC1) ----

    @Test
    fun `an empty slot keeps its override, which the kitchen state reads, until set back to the default`() = runTest(dispatcher) {
        assertEquals(SetSlotPortionsResult.Set(), set(dinner(1), 5))
        assertEquals(SetSlotPortionsResult.Set(), set(lunch(1), 3))

        assertEquals(5, override(dinner(1)))
        assertNull(slotAt(dinner(1)))
        f.awaitState { it.snapshot.portionsFor(day(1), MealType.DINNER) == 5 }
        assertEquals(3, f.awaitState().snapshot.portionsFor(day(1), MealType.LUNCH))

        assertEquals(SetSlotPortionsResult.Set(), set(dinner(1), null))
        assertNull(override(dinner(1)))
        f.awaitState { it.snapshot.portionsFor(day(1), MealType.DINNER) == 2 }
    }

    @Test
    fun `past slots are refused and portions below 1 are rejected`() = runTest(dispatcher) {
        assertEquals(SetSlotPortionsResult.InPast, set(dinner(-1), 3))
        assertNull(override(dinner(-1)))
        assertTrue(runCatching { set(dinner(1), 0) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(SetSlotPortionsResult.Set(), set(dinner(0), 4))
    }

    @Test
    fun `a Skip takes the override and gives it back when cleared`() = runTest(dispatcher) {
        set(dinner(1), 5)

        assertEquals(SkipResult.Skipped, repository.skip(dinner(1)))
        assertEquals(5, slotAt(dinner(1))!!.portions)
        assertNull(override(dinner(1)))

        assertEquals(SetSlotPortionsResult.Set(), set(dinner(1), 3))
        assertEquals(SlotKind.SKIP, slotAt(dinner(1))!!.kind)
        assertEquals(3, slotAt(dinner(1))!!.portions)

        assertTrue(repository.clearSkip(dinner(1)))
        assertNull(slotAt(dinner(1)))
        assertEquals(3, override(dinner(1)))
    }

    @Test
    fun `the kitchen state loads overrides of empty slots from today on`() = runTest(dispatcher) {
        listOf(dinner(-1) to 7, dinner(0) to 3, lunch(2) to 2, dinner(4) to 5).forEach { (slot, portions) ->
            dao.upsertSlotPortions(PlanSlotPortionsEntity(slot.date, slot.mealType, portions))
        }
        // A stray override under a filled slot (one written outside the plan) isn't read.
        f.meal(f.garlicChicken, MealStatus.PLANNED, day(4))

        val loaded = f.db.kitchenStateDao().load(f.today).slotPortions

        assertEquals(
            listOf(PlanSlotPortionsEntity(day(0), MealType.DINNER, 3), PlanSlotPortionsEntity(day(2), MealType.LUNCH, 2)),
            loaded,
        )
    }

    // ---- Filling an empty slot ----

    @Test
    fun `adding a meal moves the override onto its cook slot and cooks at least that many`() = runTest(dispatcher) {
        set(dinner(1), 5)
        set(dinner(2), 1)

        val big = repository.addMeal(dinner(1), f.garlicChicken) as AddMealResult.Added
        val small = repository.addMeal(dinner(2), f.garlicChicken) as AddMealResult.Added

        assertEquals(5, big.portions)
        assertEquals(5, slotAt(dinner(1))!!.portions)
        assertNull(override(dinner(1)))
        // The recipe serves 2, more than the 1 eaten: 2 are cooked, 1 eaten, 1 left over.
        assertEquals(2, small.portions)
        assertEquals(1, slotAt(dinner(2))!!.portions)
        assertNull(override(dinner(2)))
        f.awaitState { it.snapshot.portionsFor(day(1), MealType.DINNER) == 5 }
    }

    @Test
    fun `assigned leftovers eat the slot's override, which moves onto the slot`() = runTest(dispatcher) {
        val meal = plan()
        set(lunch(2), 3)

        assigned(meal, lunch(2))

        assertEquals(3, slotAt(lunch(2))!!.portions)
        assertNull(override(lunch(2)))
    }

    @Test
    fun `a moved meal without portions of its own takes the destination's override`() = runTest(dispatcher) {
        val meal = plan()
        set(dinner(3), 4)

        assertEquals(MoveMealResult.Moved(emptyList()), repository.moveMeal(meal, dinner(3)))

        assertEquals(4, slotAt(dinner(3))!!.portions)
        assertNull(override(dinner(3)))
        assertNull(override(dinner(1)))
    }

    @Test
    fun `a moved meal's own portions travel with it and the origin keeps none`() = runTest(dispatcher) {
        val meal = plan()
        set(dinner(1), 3)
        set(dinner(3), 4)

        repository.moveMeal(meal, dinner(3))

        assertEquals(3, slotAt(dinner(3))!!.portions)
        assertNull(override(dinner(3)))
        assertNull(override(dinner(1)))
    }

    // ---- Emptying a slot keeps its portions ----

    @Test
    fun `removing a meal keeps its slots' portions, except leftovers at the default`() = runTest(dispatcher) {
        val meal = plan()
        assigned(meal, lunch(2), dinner(2))
        set(dinner(1), 3)
        set(dinner(2), 1)

        repository.removeMeal(meal)

        assertEquals(3, override(dinner(1)))
        assertEquals(1, override(dinner(2)))
        // Lunch ate the default 1: no override.
        assertNull(override(lunch(2)))
    }

    @Test
    fun `skipping a meal moves its cook slot's portions onto the Skip`() = runTest(dispatcher) {
        val meal = plan()
        set(dinner(1), 4)

        repository.skipMeal(meal)

        assertEquals(SlotKind.SKIP, slotAt(dinner(1))!!.kind)
        assertEquals(4, slotAt(dinner(1))!!.portions)
        assertNull(override(dinner(1)))
    }

    @Test
    fun `unassigning leftovers keeps portions that differ from the default`() = runTest(dispatcher) {
        val meal = plan()
        assigned(meal, lunch(2), dinner(2))
        set(lunch(2), 2)

        assertTrue(repository.unassignLeftovers(lunch(2)))
        assertTrue(repository.unassignLeftovers(dinner(2)))

        assertEquals(2, override(lunch(2)))
        assertNull(override(dinner(2)))
    }

    @Test
    fun `leftover slots cleared by fewer portions keep theirs`() = runTest(dispatcher) {
        val meal = plan()
        assigned(meal, lunch(2))
        set(lunch(2), 3)

        val result = repository.setPortions(meal, 3)

        assertEquals(PlanChangeResult.Changed(listOf(lunch(2))), result)
        assertNull(slotAt(lunch(2)))
        assertEquals(3, override(lunch(2)))
    }

    // ---- Cook slot (AC2) ----

    @Test
    fun `a cook slot reports when the session makes fewer portions than are eaten, and uncovered leftovers`() = runTest(dispatcher) {
        // 4 cooked, 2 eaten at the cook: 2 left for lunch on days 2 and 3.
        val meal = plan(portions = 4)
        assigned(meal, lunch(2), lunch(3))

        val more = set(dinner(1), 3)

        assertEquals(
            SetSlotPortionsResult.Set(cook = CookPortions(meal, cooks = 4, eaten = 5), uncoveredSlots = listOf(lunch(3))),
            more,
        )
        assertTrue((more as SetSlotPortionsResult.Set).cook!!.fewerThanEaten)
        // Reported, not emptied, and the same slots Today warns about.
        assertNotNull(slotAt(lunch(3)))
        assertEquals(listOf(lunch(3)), uncoveredToday())
        assertEquals(3, slotAt(dinner(1))!!.portions)

        val back = set(dinner(1), null) as SetSlotPortionsResult.Set
        assertEquals(CookPortions(meal, cooks = 4, eaten = 4), back.cook)
        assertFalse(back.cook!!.fewerThanEaten)
        assertEquals(emptyList<SlotRef>(), back.uncoveredSlots)
        assertNull(slotAt(dinner(1))!!.portions)
        assertEquals(emptyList<SlotRef>(), uncoveredToday())
    }

    @Test
    fun `a cooked meal's cook slot is history`() = runTest(dispatcher) {
        f.meal(f.garlicChicken, MealStatus.COOKED, day(0))

        assertEquals(SetSlotPortionsResult.NotEditable, set(dinner(0), 3))
        assertNull(override(dinner(0)))
    }

    // ---- Leftovers slot (AC3) ----

    @Test
    fun `a leftovers slot reports the unassigned portions and the slots its leftovers no longer cover`() = runTest(dispatcher) {
        // 6 cooked, 2 eaten at the cook: 4 left.
        val meal = plan()
        assigned(meal, lunch(2), lunch(3))

        assertEquals(
            SetSlotPortionsResult.Set(leftovers = LeftoverPortions(meal, unassigned = 1)),
            set(lunch(2), 2),
        )
        assertEquals(2, slotAt(lunch(2))!!.portions)

        // 3 + 1 eaten from 4: lunch on day 3 still fits.
        assertEquals(
            SetSlotPortionsResult.Set(leftovers = LeftoverPortions(meal, unassigned = 0)),
            set(lunch(2), 3),
        )

        // 5 is more than there is: that slot is uncovered and takes nothing, day 3 still fits.
        assertEquals(
            SetSlotPortionsResult.Set(leftovers = LeftoverPortions(meal, unassigned = 3), uncoveredSlots = listOf(lunch(2))),
            set(lunch(2), 5),
        )
        assertEquals(listOf(lunch(2)), uncoveredToday())

        assertEquals(
            SetSlotPortionsResult.Set(leftovers = LeftoverPortions(meal, unassigned = 2)),
            set(lunch(2), null),
        )
        assertNull(slotAt(lunch(2))!!.portions)
    }

    @Test
    fun `an eaten leftovers slot is history`() = runTest(dispatcher) {
        val meal = plan(dinner(0))
        assigned(meal, lunch(1))
        dao.markConsumed(day(1), MealType.LUNCH, f.clock.instant())

        assertEquals(SetSlotPortionsResult.NotEditable, set(lunch(1), 3))
        assertEquals(1, slotAt(lunch(1))!!.portions)
    }
}
