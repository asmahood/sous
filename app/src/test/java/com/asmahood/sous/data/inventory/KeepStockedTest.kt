package com.asmahood.sous.data.inventory

import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** An exact ingredient kept stocked is low on stock while its total across every location is below the minimum. */
@RunWith(SousTestRunner::class)
class KeepStockedTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        f.keepStocked(f.chicken, 500.0)
    }

    @After
    fun tearDown() = f.db.close()

    private suspend fun addChicken(grams: Double, location: Location) =
        f.repository.addItem(InventoryAdd(f.chicken, location, AddQuantity.Exact(grams, "g"))).outcome().itemId

    private suspend fun chickenEntries(location: Location? = null) =
        f.repository.observeInventory(location).first()
            .filterIsInstance<InventoryEntry.Ingredient>()
            .filter { it.ingredientId == f.chicken }

    @Test
    fun `dropping below the minimum across all locations marks every entry low`() = runTest(dispatcher) {
        val fridge = addChicken(300.0, Location.FRIDGE)
        addChicken(300.0, Location.FREEZER)
        assertTrue(chickenEntries().none { it.lowOnStock })

        val result = f.repository.useSome(fridge, 200.0, "g")

        assertEquals(AdjustResult.Updated(fridge, removed = false, lowOnStock = true, actionId = ANY_ACTION), result.anyAction())
        val entries = chickenEntries()
        assertEquals(2, entries.size)
        assertTrue(entries.all { it.lowOnStock })
        // Filtering to one location still counts the other.
        assertTrue(chickenEntries(Location.FRIDGE).single().lowOnStock)
        assertTrue(f.repository.observeItem(fridge).first()!!.lowOnStock)
    }

    @Test
    fun `exactly at the minimum is not low`() = runTest(dispatcher) {
        val id = addChicken(600.0, Location.FRIDGE)

        val result = f.repository.useSome(id, 100.0, "g")

        assertFalse((result as AdjustResult.Updated).lowOnStock)
        assertFalse(chickenEntries().single().lowOnStock)
    }

    @Test
    fun `using the last batch reports low`() = runTest(dispatcher) {
        val id = addChicken(600.0, Location.FRIDGE)

        assertEquals(AdjustResult.Updated(id, removed = true, lowOnStock = true, actionId = ANY_ACTION), f.repository.useAll(id).anyAction())
    }

    @Test
    fun `adding stock clears it`() = runTest(dispatcher) {
        val id = addChicken(200.0, Location.FRIDGE)
        assertTrue(chickenEntries().single().lowOnStock)

        addChicken(400.0, Location.FREEZER)

        assertTrue(chickenEntries().none { it.lowOnStock })
        assertFalse(f.repository.observeItem(id).first()!!.lowOnStock)
    }

    @Test
    fun `setting the amount back up clears it`() = runTest(dispatcher) {
        val id = addChicken(200.0, Location.FRIDGE)

        val result = f.repository.setAmount(id, 1.0, "kg")

        assertFalse((result as AdjustResult.Updated).lowOnStock)
        assertFalse(chickenEntries().single().lowOnStock)
    }

    @Test
    fun `removing the minimum clears it`() = runTest(dispatcher) {
        addChicken(200.0, Location.FRIDGE)

        f.keepStocked(f.chicken, null)

        assertFalse(chickenEntries().single().lowOnStock)
    }

    @Test
    fun `level-tracked ingredients are never low on stock`() = runTest(dispatcher) {
        f.keepStocked(f.oil, 1.0)
        val id = f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.LOW))).outcome().itemId

        val result = f.repository.setLevel(id, Level.OUT)

        assertFalse((result as AdjustResult.Updated).lowOnStock)
        assertFalse(f.repository.observeItem(id).first()!!.lowOnStock)
    }
}
