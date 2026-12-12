package com.asmahood.sous.data.plan

import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.OfflineInventoryRepository
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The day rollover over a real database (#43 AC1, #40 AC4). Today is 2 Dec, noon UTC. */
@RunWith(SousTestRunner::class)
class DayRolloverTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val inventory by lazy { OfflineInventoryRepository(f.db, f.clock, f.settings) }
    private val rollover by lazy { OfflineDayRollover(f.db, f.clock, f.settings, inventory, { f.days }) }
    private val planDao get() = f.db.planDao()
    private val itemDao get() = f.db.inventoryItemDao()
    private val eventDao get() = f.db.inventoryEventDao()
    private val sql get() = f.db.openHelper.writableDatabase

    private fun day(n: Long): LocalDate = f.today.plusDays(n)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        // Lunch eats 1, dinner 2; leftovers at most 3 days after cooking.
        f.setSettings { it.copy(lunchPortions = 1, dinnerPortions = 2, maxLeftoverDays = 3) }
    }

    @After
    fun tearDown() = f.close()

    /** A cooked meal with its COOK slot at dinner on [cookDay]. */
    private fun cooked(cookDay: LocalDate = day(-3)): Long = f.meal(f.garlicChicken, MealStatus.COOKED, cookDay)

    private fun planned(cookDay: LocalDate, type: MealType = MealType.DINNER): Long {
        val mealId = f.meals.meal(MealStatus.PLANNED)
        f.meals.dish(mealId, f.garlicChicken, "Garlic chicken", DishRole.MAIN)
        f.meals.slot(mealId, cookDay, SlotKind.COOK, type)
        return mealId
    }

    private suspend fun leftover(mealId: Long, portions: Double, useBy: LocalDate?, location: Location = Location.FRIDGE): Long =
        itemDao.insert(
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

    /** A LEFTOVERS slot of [mealId]; [portions] null eats the slot's default. */
    private fun leftoverSlot(mealId: Long, date: LocalDate, type: MealType, portions: Int? = null) {
        sql.execSQL(
            "INSERT INTO plan_slot (date, meal_type, kind, meal_id, portions) VALUES (?, ?, 'LEFTOVERS', ?, ?)",
            arrayOf<Any?>(date.toEpochDay(), type.name, mealId, portions),
        )
    }

    private suspend fun amount(itemId: Long): Double? = itemDao.getById(itemId)?.amount

    private suspend fun slot(date: LocalDate, type: MealType) = planDao.getSlot(date, type)!!

    /** Eats [portions] of [itemId] by hand at 13:00 on [date]. */
    private suspend fun eatByHand(itemId: Long, portions: Double, date: LocalDate): String {
        val now = f.clock.now
        f.clock.now = date.atTime(13, 0).toInstant(ZoneOffset.UTC)
        try {
            return (inventory.eatPortions(itemId, portions) as AdjustResult.Updated).actionId!!
        } finally {
            f.clock.now = now
        }
    }

    private fun eventCount() = f.inventory.count("inventory_event")

    private fun rolled(mealId: Long, date: LocalDate, type: MealType, portions: Int?, eatenByHand: Double, deducted: Double): RolledSlot {
        val slot = PlanSlot(date, type, SlotKind.LEFTOVERS, mealId, portions, f.clock.now)
        return RolledSlot(slot, eatenByHand, deducted, DayRollover.actionId(slot).takeIf { deducted > 0 })
    }

    // ---- Eating a past leftovers slot ----

    @Test
    fun `a past leftovers slot of a cooked meal is eaten from its leftovers and marked consumed`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 4.0, useBy = day(2))
        leftoverSlot(meal, day(-1), MealType.LUNCH)

        val result = rollover.rollOver()

        assertEquals(listOf(rolled(meal, day(-1), MealType.LUNCH, null, 0.0, 1.0)), result)
        assertEquals(3.0, amount(item)!!, 1e-9)
        assertEquals(f.clock.now, slot(day(-1), MealType.LUNCH).consumedAt)
        val events = eventDao.getForAction(result.single().actionId!!)
        assertEquals(1, events.size)
        assertEquals(EventType.EAT, events.single().type)
        assertEquals(meal, events.single().mealId)
        assertEquals(-1.0, events.single().amountDelta!!, 1e-9)
    }

    @Test
    fun `a slot's own portions win over the default`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 4.0, useBy = day(2))
        leftoverSlot(meal, day(-1), MealType.DINNER, portions = 3)

        rollover.rollOver()

        assertEquals(1.0, amount(item)!!, 1e-9)
    }

    @Test
    fun `running again changes nothing`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 4.0, useBy = day(2))
        leftoverSlot(meal, day(-1), MealType.DINNER)
        rollover.rollOver()
        val events = eventCount()

        assertEquals(emptyList<RolledSlot>(), rollover.rollOver())
        assertEquals(2.0, amount(item)!!, 1e-9)
        assertEquals(events, eventCount())
    }

    @Test
    fun `missed days are caught up in slot order across meals, and today and later wait`() = runTest(dispatcher) {
        val first = cooked(day(-4))
        val second = cooked(day(-3))
        val a = leftover(first, 10.0, useBy = day(5))
        val b = leftover(second, 10.0, useBy = day(5))
        leftoverSlot(first, day(-1), MealType.LUNCH)
        leftoverSlot(second, day(-2), MealType.DINNER)
        leftoverSlot(first, day(-3), MealType.LUNCH)
        leftoverSlot(first, day(0), MealType.LUNCH)
        leftoverSlot(second, day(1), MealType.DINNER)

        val result = rollover.rollOver()

        assertEquals(
            listOf(
                rolled(first, day(-3), MealType.LUNCH, null, 0.0, 1.0),
                rolled(second, day(-2), MealType.DINNER, null, 0.0, 2.0),
                rolled(first, day(-1), MealType.LUNCH, null, 0.0, 1.0),
            ),
            result,
        )
        assertEquals(8.0, amount(a)!!, 1e-9)
        assertEquals(8.0, amount(b)!!, 1e-9)
        assertNull(slot(day(0), MealType.LUNCH).consumedAt)
        assertNull(slot(day(1), MealType.DINNER).consumedAt)
    }

    @Test
    fun `the clock moving on rolls the next day over`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 4.0, useBy = day(3))
        leftoverSlot(meal, day(0), MealType.DINNER)
        assertEquals(emptyList<RolledSlot>(), rollover.rollOver())

        f.clock.now = day(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        assertEquals(1, rollover.rollOver().size)
        assertEquals(2.0, amount(item)!!, 1e-9)
    }

    // ---- Eaten by hand on the day ----

    @Test
    fun `portions eaten by hand on the day count toward that day's slots in slot order`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 6.0, useBy = day(2))
        leftoverSlot(meal, day(-1), MealType.LUNCH)
        leftoverSlot(meal, day(-1), MealType.DINNER)
        eatByHand(item, 2.0, day(-1))

        val result = rollover.rollOver()

        // Lunch takes 1 of the 2 eaten by hand, dinner the other 1 and needs 1 more.
        assertEquals(
            listOf(
                rolled(meal, day(-1), MealType.LUNCH, null, 1.0, 0.0),
                rolled(meal, day(-1), MealType.DINNER, null, 1.0, 1.0),
            ),
            result,
        )
        assertEquals(3.0, amount(item)!!, 1e-9)
    }

    @Test
    fun `slots covered by hand deduct nothing, and extra hand eats stay extra`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 6.0, useBy = day(2))
        leftoverSlot(meal, day(-1), MealType.DINNER)
        eatByHand(item, 1.0, day(-1))
        eatByHand(item, 2.0, day(-1))
        val events = eventCount()

        assertEquals(listOf(rolled(meal, day(-1), MealType.DINNER, null, 2.0, 0.0)), rollover.rollOver())
        assertEquals(3.0, amount(item)!!, 1e-9)
        assertEquals(events, eventCount())
        assertEquals(f.clock.now, slot(day(-1), MealType.DINNER).consumedAt)
    }

    @Test
    fun `hand eats on another day, of another meal or undone don't count`() = runTest(dispatcher) {
        val meal = cooked()
        val other = cooked(day(-4))
        val item = leftover(meal, 10.0, useBy = day(2))
        val otherItem = leftover(other, 10.0, useBy = day(2))
        leftoverSlot(meal, day(-1), MealType.DINNER)
        eatByHand(item, 1.0, day(-2))
        eatByHand(otherItem, 1.0, day(-1))
        val undone = eatByHand(item, 1.0, day(-1))
        assertEquals(UndoResult.Undone, inventory.undo(undone))

        assertEquals(listOf(rolled(meal, day(-1), MealType.DINNER, null, 0.0, 2.0)), rollover.rollOver())
        assertEquals(7.0, amount(item)!!, 1e-9)
    }

    // ---- Leftovers gone or short ----

    @Test
    fun `a slot whose leftovers are gone is marked consumed without eating anything`() = runTest(dispatcher) {
        val meal = cooked()
        leftoverSlot(meal, day(-1), MealType.DINNER)
        val events = eventCount()

        assertEquals(listOf(rolled(meal, day(-1), MealType.DINNER, null, 0.0, 0.0)), rollover.rollOver())
        assertNotNull(slot(day(-1), MealType.DINNER).consumedAt)
        assertEquals(events, eventCount())
    }

    @Test
    fun `a slot with too few leftovers eats what is there, and the last portion removes the item`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 0.5, useBy = day(2))
        leftoverSlot(meal, day(-1), MealType.DINNER)

        assertEquals(listOf(rolled(meal, day(-1), MealType.DINNER, null, 0.0, 0.5)), rollover.rollOver())
        assertNull(itemDao.getById(item))
    }

    // ---- Which leftovers ----

    @Test
    fun `items good on the slot's day go first, then the rest under one action that undoes together`() = runTest(dispatcher) {
        val meal = cooked()
        val wentOff = leftover(meal, 1.0, useBy = day(-2))
        val frozen = leftover(meal, 1.0, useBy = day(-2), location = Location.FREEZER)
        val good = leftover(meal, 1.0, useBy = day(1))
        leftoverSlot(meal, day(-1), MealType.DINNER)

        val result = rollover.rollOver().single()

        // The good portion, then the unfrozen one that went off; the frozen one stays.
        assertEquals(2.0, result.deducted, 1e-9)
        assertNull(itemDao.getById(good))
        assertNull(itemDao.getById(wentOff))
        assertEquals(1.0, amount(frozen)!!, 1e-9)
        assertEquals(setOf(good, wentOff), eventDao.getForAction(result.actionId!!).map { it.inventoryItemId }.toSet())

        assertEquals(UndoResult.Undone, inventory.undo(result.actionId))
        assertEquals(1.0, amount(good)!!, 1e-9)
        assertEquals(1.0, amount(wentOff)!!, 1e-9)
    }

    @Test
    fun `leftovers past max leftover days count as gone off`() = runTest(dispatcher) {
        // Cooked 5 days ago: unfrozen leftovers stopped being good 2 days ago, whatever their use-by.
        val meal = cooked(day(-5))
        val stale = leftover(meal, 1.0, useBy = day(5))
        val frozen = leftover(meal, 1.0, useBy = day(5), location = Location.FREEZER)
        leftoverSlot(meal, day(-1), MealType.LUNCH)

        rollover.rollOver()

        assertEquals(1.0, amount(stale)!!, 1e-9)
        assertNull(itemDao.getById(frozen))
    }

    // ---- What isn't touched ----

    @Test
    fun `cook and skip slots, and leftovers of a meal not yet cooked, are left alone until it is cooked`() = runTest(dispatcher) {
        val meal = planned(day(-2))
        leftoverSlot(meal, day(-1), MealType.LUNCH)
        sql.execSQL("INSERT INTO plan_slot (date, meal_type, kind) VALUES (?, 'LUNCH', 'SKIP')", arrayOf<Any>(day(-2).toEpochDay()))

        assertEquals(emptyList<RolledSlot>(), rollover.rollOver())
        assertNull(slot(day(-2), MealType.DINNER).consumedAt)
        assertNull(slot(day(-2), MealType.LUNCH).consumedAt)
        assertNull(slot(day(-1), MealType.LUNCH).consumedAt)

        // Cooked it, late: the next rollover eats the slot from the new leftovers.
        sql.execSQL("UPDATE meal SET status = 'COOKED', cooked_at = ? WHERE id = $meal", arrayOf<Any>(f.clock.now.toEpochMilli()))
        val item = leftover(meal, 3.0, useBy = day(3))
        assertEquals(listOf(rolled(meal, day(-1), MealType.LUNCH, null, 0.0, 1.0)), rollover.rollOver())
        assertEquals(2.0, amount(item)!!, 1e-9)
    }

    // ---- Didn't eat ----

    @Test
    fun `didn't eat puts the slot's portions back and empties the slot, so it doesn't roll again`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 4.0, useBy = day(2))
        leftoverSlot(meal, day(-1), MealType.DINNER)
        rollover.rollOver()
        assertEquals(2.0, amount(item)!!, 1e-9)

        assertEquals(NotEatenResult.Corrected, rollover.correctNotEaten(SlotRef(day(-1), MealType.DINNER)))

        assertEquals(4.0, amount(item)!!, 1e-9)
        assertNull(planDao.getSlot(day(-1), MealType.DINNER))
        assertEquals(emptyList<RolledSlot>(), rollover.rollOver())
        assertEquals(4.0, amount(item)!!, 1e-9)
    }

    @Test
    fun `didn't eat brings back a used-up item`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 1.0, useBy = day(2))
        leftoverSlot(meal, day(-1), MealType.LUNCH)
        rollover.rollOver()
        assertNull(itemDao.getById(item))

        assertEquals(NotEatenResult.Corrected, rollover.correctNotEaten(SlotRef(day(-1), MealType.LUNCH)))
        assertEquals(1.0, amount(item)!!, 1e-9)
    }

    @Test
    fun `a slot that ate nothing is just emptied`() = runTest(dispatcher) {
        val meal = cooked()
        leftoverSlot(meal, day(-1), MealType.DINNER)
        rollover.rollOver()
        val events = eventCount()

        assertEquals(NotEatenResult.Corrected, rollover.correctNotEaten(SlotRef(day(-1), MealType.DINNER)))
        assertNull(planDao.getSlot(day(-1), MealType.DINNER))
        assertEquals(events, eventCount())
    }

    @Test
    fun `a slot superseded by a later slot eating the same item changes nothing until that one is corrected`() = runTest(dispatcher) {
        val meal = cooked()
        val item = leftover(meal, 4.0, useBy = day(2))
        leftoverSlot(meal, day(-2), MealType.LUNCH)
        leftoverSlot(meal, day(-1), MealType.LUNCH)
        rollover.rollOver()
        assertEquals(2.0, amount(item)!!, 1e-9)

        assertEquals(NotEatenResult.Superseded, rollover.correctNotEaten(SlotRef(day(-2), MealType.LUNCH)))
        assertEquals(2.0, amount(item)!!, 1e-9)
        assertNotNull(slot(day(-2), MealType.LUNCH).consumedAt)

        assertEquals(NotEatenResult.Corrected, rollover.correctNotEaten(SlotRef(day(-1), MealType.LUNCH)))
        assertEquals(NotEatenResult.Corrected, rollover.correctNotEaten(SlotRef(day(-2), MealType.LUNCH)))
        assertEquals(4.0, amount(item)!!, 1e-9)
    }

    @Test
    fun `only a rolled-over leftovers slot can be corrected`() = runTest(dispatcher) {
        val meal = cooked()
        leftover(meal, 4.0, useBy = day(2))
        leftoverSlot(meal, day(1), MealType.LUNCH)

        assertEquals(NotEatenResult.NotRolled, rollover.correctNotEaten(SlotRef(day(1), MealType.LUNCH)))
        assertEquals(NotEatenResult.NotRolled, rollover.correctNotEaten(SlotRef(day(-3), MealType.DINNER)))
        assertEquals(NotEatenResult.NotRolled, rollover.correctNotEaten(SlotRef(day(-5), MealType.LUNCH)))
        assertNotNull(planDao.getSlot(day(1), MealType.LUNCH))
        assertNotNull(planDao.getSlot(day(-3), MealType.DINNER))
    }

    // ---- Missed meals ----

    @Test
    fun `missed meals are past cook slots of meals still planned, in slot order, following the day`() = runTest(dispatcher) {
        val missedDinner = planned(day(-1))
        val missedLunch = planned(day(-1), MealType.LUNCH)
        val earlier = planned(day(-3))
        cooked(day(-2))
        val tonight = planned(day(0))
        planned(day(1))

        assertEquals(
            listOf(day(-3) to earlier, day(-1) to missedLunch, day(-1) to missedDinner),
            awaitMissed { it.size == 3 }.map { it.slot.date to it.meal!!.id },
        )
        assertEquals("Garlic chicken", awaitMissed { it.size == 3 }.first().dishes.single().recipeName)

        // Removed or cooked: it drops out.
        planDao.deleteMeal(earlier)
        sql.execSQL("UPDATE meal SET status = 'COOKED' WHERE id = $missedLunch")
        f.db.invalidationTracker.refreshVersionsAsync()
        assertEquals(listOf(missedDinner), awaitMissed { it.size == 1 }.map { it.meal!!.id })

        // Midnight: tonight's meal, not cooked, is missed too.
        f.days.value = day(1)
        assertEquals(listOf(missedDinner, tonight), awaitMissed { it.size == 2 }.map { it.meal!!.id })
    }

    private suspend fun awaitMissed(predicate: (List<PlanEntry>) -> Boolean): List<PlanEntry> =
        rollover.observeMissedMeals().first(predicate)

    @Test
    fun `the action id names the slot`() {
        assertEquals(
            "day-rollover:7:2026-12-01:LUNCH",
            DayRollover.actionId(PlanSlot(LocalDate.of(2026, 12, 1), MealType.LUNCH, SlotKind.LEFTOVERS, 7, null)),
        )
        assertTrue(DayRollover.actionId(PlanSlot(day(0), MealType.DINNER, SlotKind.LEFTOVERS, 1)).startsWith(DayRollover.ACTION_ID_PREFIX))
    }
}
