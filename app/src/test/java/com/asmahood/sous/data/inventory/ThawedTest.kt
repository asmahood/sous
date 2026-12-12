package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.db.category
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Thawed items (#216): a move out of the freezer, read from the inventory events. */
@RunWith(SousTestRunner::class)
class ThawedTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        // Chicken is raw poultry; garlic stays in Produce.
        val meat = f.db.categoryDao().insertAll(listOf(category(name = "Meat & Poultry", sortOrder = 2))).single()
        val chicken = checkNotNull(f.db.ingredientDao().getById(f.chicken))
        f.db.ingredientDao().update(chicken.copy(categoryId = meat))
    }

    @After
    fun tearDown() = f.db.close()

    private suspend fun add(ingredientId: Long, location: Location, amount: Double, unit: String?) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.Exact(amount, unit), useBy = f.today.plusDays(30))).outcome().itemId

    private suspend fun move(itemId: Long, to: Location, amount: Double? = null, unit: String? = null) =
        f.repository.move(itemId, to, amount, unit, useBy = f.today.plusDays(1)) as MoveResult.Moved

    private suspend fun detail(itemId: Long) = checkNotNull(f.repository.observeItem(itemId).first())

    private suspend fun useSoon(itemId: Long) = f.repository.observeUseSoon(f.today).first().useSoon.single { it.itemId == itemId }

    private suspend fun refreeze() = f.repository.observeRefreeze().first()

    @Test
    fun `chicken moved out of the freezer is not advised to go back`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FREEZER, 500.0, "g")
        move(id, Location.FRIDGE)

        assertEquals(Refreeze.NOT_ADVISED, detail(id).refreeze)
        assertEquals(f.now, detail(id).thawedAt)
        assertEquals(Refreeze.NOT_ADVISED, useSoon(id).refreeze)
        assertEquals(mapOf(id to Refreeze.NOT_ADVISED), refreeze())
    }

    @Test
    fun `a partial thaw marks only the part that came out`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FREEZER, 500.0, "g")
        val part = move(id, Location.FRIDGE, 200.0, "g").itemId

        assertEquals(Refreeze.OK, detail(id).refreeze)
        assertEquals(Refreeze.NOT_ADVISED, detail(part).refreeze)
        assertEquals(mapOf(part to Refreeze.NOT_ADVISED), refreeze())
    }

    @Test
    fun `thawed leftovers and other ingredients may go back with a note`() = runTest(dispatcher) {
        val leftover = f.leftover("Chili", location = Location.FREEZER)
        move(leftover, Location.FRIDGE)
        val garlic = add(f.garlic, Location.FREEZER, 2.0, null)
        move(garlic, Location.PANTRY)

        assertEquals(Refreeze.THAWED_EARLIER, detail(leftover).refreeze)
        assertEquals(Refreeze.THAWED_EARLIER, useSoon(leftover).refreeze)
        assertEquals(Refreeze.THAWED_EARLIER, detail(garlic).refreeze)
        assertEquals(mapOf(leftover to Refreeze.THAWED_EARLIER, garlic to Refreeze.THAWED_EARLIER), refreeze())
    }

    @Test
    fun `never frozen, still frozen, or moved between fridge and pantry is OK`() = runTest(dispatcher) {
        val fridge = add(f.chicken, Location.FRIDGE, 300.0, "g")
        val frozen = add(f.chicken, Location.FREEZER, 300.0, "g")
        val moved = add(f.garlic, Location.FRIDGE, 2.0, null)
        move(moved, Location.PANTRY)

        listOf(fridge, frozen, moved).forEach { assertEquals(Refreeze.OK, detail(it).refreeze) }
        assertEquals(null, detail(moved).thawedAt)
        assertEquals(emptyMap<Long, Refreeze>(), refreeze())
    }

    @Test
    fun `refrozen it is OK in the freezer, and thawed again once it comes out`() = runTest(dispatcher) {
        val leftover = f.leftover("Chili", location = Location.FREEZER)
        move(leftover, Location.FRIDGE)
        move(leftover, Location.FREEZER)

        assertEquals(Refreeze.OK, detail(leftover).refreeze)

        move(leftover, Location.FRIDGE)
        assertEquals(Refreeze.THAWED_EARLIER, detail(leftover).refreeze)
    }

    @Test
    fun `undoing the thaw makes it never thawed`() = runTest(dispatcher) {
        val id = add(f.chicken, Location.FREEZER, 500.0, "g")
        val thaw = move(id, Location.FRIDGE)

        assertEquals(UndoResult.Undone, f.repository.undo(thaw.actionId))

        assertEquals(Refreeze.OK, detail(id).refreeze)
        assertEquals(null, detail(id).thawedAt)
        assertEquals(emptyMap<Long, Refreeze>(), refreeze())
    }
}
