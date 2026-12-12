package com.asmahood.sous.data.cook

import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.SetUseByResult
import com.asmahood.sous.data.kitchen.KitchenEngine
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.cook.CookDeductionPlanner
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.cook.DeductionPlan
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.testing.SousTestRunner
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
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

/** Deleting a cook from history over a real database (#46 AC4), with and without restoring its inventory. */
@RunWith(SousTestRunner::class)
class DeleteCookTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val inv get() = f.inventory
    private val repository by lazy { OfflineCookRepository(f.db, f.clock, f.settings, inv.repository) }
    private val cookDao get() = f.db.cookDao()

    /** Seeded: chicken 600 g (fridge, +10 d), garlic 1 bulb (pantry, +30 d), salt Full. */
    private var chickenBatch = 0L
    private var saltItem = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        val items = f.db.inventoryItemDao()
        chickenBatch = items.getForIngredient(inv.chicken).single().id
        saltItem = items.getForIngredient(inv.salt).single().id
    }

    @After
    fun tearDown() = f.close()

    private suspend fun plan(vararg dishes: CookDish, mealId: Long? = null): DeductionPlan {
        val snapshot = KitchenEngine.snapshot(f.db.kitchenStateDao().load(f.today), f.settings.settings.value, f.clock.now, ZoneOffset.UTC)
        return CookDeductionPlanner.plan(snapshot, dishes.toList(), mealId)
    }

    private suspend fun cook(request: MarkCooked): MarkCookedResult.Cooked = repository.markCooked(request) as MarkCookedResult.Cooked

    /** Garlic chicken for 2: 500 g of the chicken, garlic, salt set to [salt]; [leftovers] portions left. */
    private suspend fun cookChicken(leftovers: Leftovers = Leftovers.NONE, salt: Level? = null) = cook(
        MarkCooked(
            plan(CookDish(f.garlicChicken, 2)),
            portions = 2,
            stapleLevels = salt?.let { mapOf(saltItem to it) }.orEmpty(),
            leftovers = leftovers,
        ),
    )

    private suspend fun inventory() = f.db.kitchenStateDao().load(f.today).inventory

    private fun rows(): Map<String, Int> =
        listOf("meal", "meal_dish", "plan_slot", "inventory_item", "inventory_event").associateWith { inv.count(it) }

    private suspend fun assertGone(cooked: MarkCookedResult.Cooked) {
        assertNull(cookDao.getMeal(cooked.mealId))
        assertTrue(cookDao.getDishes(cooked.mealId).isEmpty())
        assertNull(cookDao.getSlot(f.today, MealType.LUNCH))
        assertEquals(0, inv.count("inventory_event WHERE meal_id = ${cooked.mealId}"))
    }

    private suspend fun AdjustResult.assertUpdated() = assertTrue(toString(), this is AdjustResult.Updated)

    // ---- Without restoring -----------------------------------------------------------------------

    @Test
    fun `deleting without restore removes the meal, its dishes, ratings and slot and leaves the inventory`() = runTest(dispatcher) {
        val cooked = cookChicken(Leftovers(1), salt = Level.LOW)
        val dish = cookDao.getDishes(cooked.mealId).single()
        f.db.openHelper.writableDatabase.execSQL(
            "UPDATE meal_dish SET rating = ?, rated_at = ? WHERE id = ?",
            arrayOf<Any>(Rating.UP.name, 1_000L, dish.id),
        )
        val inventoryAfterCook = inventory()
        val eventsAfterCook = inv.count("inventory_event")

        assertEquals(DeleteCookResult.Deleted(), repository.deleteCook(cooked.mealId, restoreInventory = false))

        assertGone(cooked)
        assertEquals(0, inv.count("meal_dish WHERE rating IS NOT NULL"))
        assertEquals(eventsAfterCook, inv.count("inventory_event"))
        // The leftover stays, no longer linked to the meal; nothing else changed either.
        val leftover = checkNotNull(inv.item(cooked.leftoverItemIds.single()))
        assertNull(leftover.mealId)
        assertEquals(inventoryAfterCook.map { it.copy(mealId = null) }, inventory().map { it.copy(mealId = null) })
        assertEquals(DeleteCookResult.NotFound, repository.deleteCook(cooked.mealId, restoreInventory = false))
    }

    @Test
    fun `an older cook can be deleted without restore`() = runTest(dispatcher) {
        val cooked = cookChicken()
        f.clock.now = f.clock.now.plus(Duration.ofDays(3))

        assertEquals(DeleteCookResult.Deleted(), repository.deleteCook(cooked.mealId, restoreInventory = false))
        assertNull(cookDao.getMeal(cooked.mealId))
    }

    // ---- Restoring what nothing touched since ----------------------------------------------------

    @Test
    fun `a cook nothing touched since is restored exactly`() = runTest(dispatcher) {
        // Chicken stew opens the canned tomatoes; garlic bread uses garlic; salt is set Out.
        f.batch(inv.cannedTomatoes, 3.0, useBy = f.today.plusDays(700), location = Location.PANTRY)
        f.batch(inv.salsa, 100.0, useBy = f.today.plusDays(300), location = Location.PANTRY)
        val inventoryBefore = inventory()
        val rowsBefore = rows()
        val cooked = cook(
            MarkCooked(
                plan(CookDish(f.chickenStew, 2), CookDish(f.garlicBread, 2)),
                portions = 2,
                stapleLevels = mapOf(saltItem to Level.OUT),
                leftovers = Leftovers(2, toFreezer = 1),
            ),
        )
        val items = inv.actionEvents(cooked.actionId).map { checkNotNull(it.inventoryItemId) }.distinct()
        assertTrue(inv.actionEvents(cooked.actionId).any { it.type == EventType.OPEN })

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true)

        assertEquals(DeleteCookResult.Deleted(restored = items.size, leftAsIs = 0), result)
        assertGone(cooked)
        assertEquals(inventoryBefore, inventory())
        assertEquals(rowsBefore, rows())
    }

    @Test
    fun `a batch the cook used up comes back under its id`() = runTest(dispatcher) {
        inv.repository.setAmount(chickenBatch, 500.0, "g").assertUpdated()
        val before = checkNotNull(inv.item(chickenBatch))
        val cooked = cookChicken()
        assertNull(inv.item(chickenBatch))

        repository.deleteCook(cooked.mealId, restoreInventory = true)

        assertEquals(before, inv.item(chickenBatch))
    }

    @Test
    fun `a used-up batch whose ingredient was deleted since is left as it is`() = runTest(dispatcher) {
        inv.repository.setAmount(chickenBatch, 500.0, "g").assertUpdated()
        val cooked = cookChicken()
        // The recipes using chicken go first: an ingredient in a recipe can't be deleted.
        f.db.openHelper.writableDatabase.execSQL(
            "DELETE FROM recipe WHERE id IN (?, ?)",
            arrayOf<Any>(f.garlicChicken, f.chickenStew),
        )
        f.db.ingredientDao().deleteById(inv.chicken)

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true) as DeleteCookResult.Deleted

        assertEquals(1, result.leftAsIs)
        assertNull(inv.item(chickenBatch))
        assertNull(cookDao.getMeal(cooked.mealId))
    }

    @Test
    fun `a rub made ahead and untouched is removed`() = runTest(dispatcher) {
        val rowsBefore = rows()
        val cooked = cook(MarkCooked(plan(CookDish(f.cajunRub, 2)), portions = 2))

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true) as DeleteCookResult.Deleted

        assertNull(inv.item(cooked.preparedItemIds.single()))
        assertEquals(0, result.leftAsIs)
        assertEquals(rowsBefore, rows())
    }

    @Test
    fun `a cook that changed no inventory is deleted with nothing to restore`() = runTest(dispatcher) {
        val rowsBefore = rows()
        val cooked = cook(MarkCooked(plan(CookDish(f.bigFeast, 2)), portions = 2))
        assertTrue(inv.actionEvents(cooked.actionId).isEmpty())

        assertEquals(DeleteCookResult.Deleted(), repository.deleteCook(cooked.mealId, restoreInventory = true))

        assertGone(cooked)
        assertEquals(rowsBefore, rows())
    }

    // ---- Restoring around later changes ----------------------------------------------------------

    @Test
    fun `a batch used again since gets the deducted amount added back, with an adjust event`() = runTest(dispatcher) {
        val cooked = cookChicken()
        assertEquals(100.0, inv.item(chickenBatch)?.amount)
        inv.repository.useSome(chickenBatch, 50.0, "g").assertUpdated()
        val usedSince = checkNotNull(inv.item(chickenBatch))

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true) as DeleteCookResult.Deleted

        assertEquals(0, result.leftAsIs)
        assertEquals(usedSince.copy(amount = 550.0), inv.item(chickenBatch))
        val events = inv.events(chickenBatch)
        // Cooked −500 g (kept, no longer linked to the meal), used 50 g, then +500 g back.
        assertEquals(listOf(EventType.COOK, EventType.USE, EventType.ADJUST), events.map { it.type })
        assertNull(events.first().mealId)
        val adjust = events.last()
        assertEquals(500.0, adjust.amountDelta)
        assertEquals(usedSince.amount, adjust.itemSnapshot?.amount)
        assertNull(adjust.mealId)
    }

    @Test
    fun `a batch opened by the cook and used since keeps its opened mark when its amount comes back`() = runTest(dispatcher) {
        val tomatoes = f.batch(inv.cannedTomatoes, 3.0, useBy = f.today.plusDays(700), location = Location.PANTRY)
        f.batch(inv.salsa, 100.0, useBy = f.today.plusDays(300), location = Location.PANTRY)
        val cooked = cook(MarkCooked(plan(CookDish(f.chickenStew, 2)), portions = 2))
        val opened = checkNotNull(inv.item(tomatoes))
        assertNotNull(opened.openedAt)
        inv.repository.useSome(tomatoes, 0.5, null).assertUpdated()

        repository.deleteCook(cooked.mealId, restoreInventory = true)

        // 3 cans, 2 cooked, half a can used since: 2 come back on top of the half left.
        val restored = checkNotNull(inv.item(tomatoes))
        assertEquals(2.5, restored.amount)
        assertEquals(opened.openedAt, restored.openedAt)
        assertEquals(opened.location, restored.location)
    }

    @Test
    fun `a batch used up since stays gone`() = runTest(dispatcher) {
        val cooked = cookChicken()
        inv.repository.useAll(chickenBatch).assertUpdated()

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true) as DeleteCookResult.Deleted

        assertNull(inv.item(chickenBatch))
        assertEquals(1, result.leftAsIs)
    }

    @Test
    fun `a staple set again since keeps its later level, while an untouched one goes back`() = runTest(dispatcher) {
        val cooked = cookChicken(salt = Level.LOW)
        inv.repository.setLevel(saltItem, Level.OUT).assertUpdated()

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true) as DeleteCookResult.Deleted

        assertEquals(Level.OUT, inv.item(saltItem)?.level)
        assertEquals(1, result.leftAsIs)
        // The chicken, untouched, came back exactly.
        assertEquals(600.0, inv.item(chickenBatch)?.amount)
    }

    @Test
    fun `a leftover partly eaten stays, with its history`() = runTest(dispatcher) {
        val cooked = cookChicken(Leftovers(2))
        val leftover = cooked.leftoverItemIds.single()
        inv.repository.eatPortions(leftover, 1.0).assertUpdated()

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true) as DeleteCookResult.Deleted

        val item = checkNotNull(inv.item(leftover))
        assertEquals(1.0, item.amount)
        assertNull(item.mealId)
        assertEquals(listOf(EventType.ADD, EventType.EAT), inv.events(leftover).map { it.type })
        assertEquals(1, result.leftAsIs)
    }

    @Test
    fun `a leftover thrown out since keeps its waste record`() = runTest(dispatcher) {
        val cooked = cookChicken(Leftovers(2))
        val leftover = cooked.leftoverItemIds.single()
        inv.repository.throwOut(leftover, DiscardReason.SPOILED).assertUpdated()

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true) as DeleteCookResult.Deleted

        assertNull(inv.item(leftover))
        val discard = inv.events(leftover).single { it.type == EventType.DISCARD }
        assertEquals(DiscardReason.SPOILED, discard.discardReason)
        assertEquals(1, result.leftAsIs)
    }

    @Test
    fun `a rub made ahead and changed since stays`() = runTest(dispatcher) {
        val cooked = cook(MarkCooked(plan(CookDish(f.cajunRub, 2)), portions = 2))
        val rub = cooked.preparedItemIds.single()
        assertTrue(inv.repository.setUseBy(rub, f.today.plusDays(5)) is SetUseByResult.Updated)

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true) as DeleteCookResult.Deleted

        assertNotNull(inv.item(rub))
        assertEquals(1, result.leftAsIs)
    }

    @Test
    fun `a mix of untouched and changed items is restored as far as it can be, in one go`() = runTest(dispatcher) {
        val cooked = cookChicken(Leftovers(2), salt = Level.LOW)
        val items = inv.actionEvents(cooked.actionId).map { checkNotNull(it.inventoryItemId) }.distinct()
        inv.repository.useSome(chickenBatch, 50.0, "g").assertUpdated()
        inv.repository.eatPortions(cooked.leftoverItemIds.single(), 1.0).assertUpdated()

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true)

        // The chicken gets its 500 g back; garlic and salt go back exactly; the leftover stays.
        assertEquals(DeleteCookResult.Deleted(restored = items.size - 1, leftAsIs = 1), result)
        assertEquals(550.0, inv.item(chickenBatch)?.amount)
        assertEquals(Level.FULL, inv.item(saltItem)?.level)
        assertNotNull(inv.item(cooked.leftoverItemIds.single()))
        assertGone(cooked)
    }

    // ---- The restore window, planned meals and missing cooks -------------------------------------

    @Test
    fun `restoring is allowed until just before 24 hours after the cook`() = runTest(dispatcher) {
        val cooked = cookChicken()
        f.clock.now = f.clock.now.plus(Duration.ofHours(24)).minusMillis(1)

        val result = repository.deleteCook(cooked.mealId, restoreInventory = true)

        assertTrue(result.toString(), result is DeleteCookResult.Deleted)
        assertEquals(600.0, inv.item(chickenBatch)?.amount)
    }

    @Test
    fun `restoring 24 hours after the cook is refused and changes nothing`() = runTest(dispatcher) {
        val cooked = cookChicken(Leftovers(1))
        val rowsAfterCook = rows()
        val inventoryAfterCook = inventory()
        f.clock.now = f.clock.now.plus(Duration.ofHours(24))

        assertEquals(DeleteCookResult.RestoreExpired, repository.deleteCook(cooked.mealId, restoreInventory = true))

        assertNotNull(cookDao.getMeal(cooked.mealId))
        assertEquals(rowsAfterCook, rows())
        assertEquals(inventoryAfterCook, inventory())
    }

    @Test
    fun `a cooked planned meal is deleted, not put back on the plan`() = runTest(dispatcher) {
        val mealId = f.meals.plannedMeal(f.garlicChicken, "Garlic chicken", f.today.plusDays(1))
        cook(MarkCooked(plan(CookDish(f.garlicChicken, 2), mealId = mealId), portions = 2))

        val result = repository.deleteCook(mealId, restoreInventory = true)

        assertTrue(result.toString(), result is DeleteCookResult.Deleted)
        assertNull(cookDao.getMeal(mealId))
        assertNull(cookDao.getSlot(f.today.plusDays(1), MealType.DINNER))
        assertEquals(600.0, inv.item(chickenBatch)?.amount)
    }

    @Test
    fun `a missing or uncooked meal is not found`() = runTest(dispatcher) {
        val planned = f.meals.plannedMeal(f.garlicChicken, "Garlic chicken", f.today.plusDays(1))

        assertEquals(DeleteCookResult.NotFound, repository.deleteCook(999, restoreInventory = true))
        assertEquals(DeleteCookResult.NotFound, repository.deleteCook(planned, restoreInventory = false))
        assertNotNull(cookDao.getMeal(planned))
    }
}
