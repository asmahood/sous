package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Setting an item's use-by by hand. */
@RunWith(SousTestRunner::class)
class SetUseByTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    private suspend fun addChicken() =
        f.repository.addItem(InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(500.0, "g"))).outcome().itemId

    @Test
    fun `an ingredient batch takes the date as user-set and logs an ADJUST event`() = runTest(dispatcher) {
        val id = addChicken()
        val before = f.item(id)!!
        val date = f.today.plusDays(5)

        assertEquals(SetUseByResult.Updated(ANY_ACTION), f.repository.setUseBy(id, date).anyAction())

        val after = f.item(id)!!
        assertEquals(before.copy(useBy = date, useByUserSet = true), after)
        val event = f.events(id).last()
        assertEquals(EventType.ADJUST, event.type)
        assertEquals(f.now, event.occurredAt)
        assertEquals(f.chicken, event.ingredientId)
        assertEquals(before.toModel(), event.itemSnapshot)
        assertNull(event.amountDelta)
        assertNull(event.locationFrom)
        assertNull(event.locationTo)
        assertTrue(event.actionId != f.events(id).first().actionId)
    }

    @Test
    fun `a level item and a leftover can be edited too`() = runTest(dispatcher) {
        val oil = f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.LOW))).outcome().itemId
        val leftover = f.leftover()
        val date = f.today.plusDays(1)

        assertEquals(SetUseByResult.Updated(ANY_ACTION), f.repository.setUseBy(oil, date).anyAction())
        assertEquals(SetUseByResult.Updated(ANY_ACTION), f.repository.setUseBy(leftover, date).anyAction())

        for (id in listOf(oil, leftover)) {
            val item = f.item(id)!!
            assertEquals(date, item.useBy)
            assertTrue(item.useByUserSet)
            assertEquals(EventType.ADJUST, f.events(id).last().type)
        }
        assertEquals(Level.LOW, f.item(oil)!!.level)
    }

    @Test
    fun `a never-expiring item can be given a date`() = runTest(dispatcher) {
        val salt = f.repository.addItem(InventoryAdd(f.salt, Location.PANTRY, AddQuantity.AtLevel())).outcome().itemId

        f.repository.setUseBy(salt, f.today.plusDays(30))

        assertEquals(f.today.plusDays(30), f.item(salt)!!.useBy)
    }

    @Test
    fun `setting the same user-set date again saves nothing`() = runTest(dispatcher) {
        val id = addChicken()
        f.repository.setUseBy(id, f.today.plusDays(5))
        val events = f.events(id)

        assertEquals(SetUseByResult.Updated(actionId = null), f.repository.setUseBy(id, f.today.plusDays(5)))

        assertEquals(events, f.events(id))
    }

    @Test
    fun `confirming an estimated date marks it user-set`() = runTest(dispatcher) {
        val id = addChicken()
        val estimated = f.item(id)!!.useBy!!

        f.repository.setUseBy(id, estimated)

        assertTrue(f.item(id)!!.useByUserSet)
        assertEquals(2, f.events(id).size)
    }

    @Test
    fun `an unknown item saves nothing`() = runTest(dispatcher) {
        assertEquals(SetUseByResult.ItemNotFound, f.repository.setUseBy(999, f.today))
        assertEquals(0, f.count("inventory_event"))
    }
}
