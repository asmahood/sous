package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Adding exact-tracked ingredients: unit conversion, new batches and their events. */
@RunWith(SousTestRunner::class)
class AddExactItemTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    private suspend fun add(ingredientId: Long, amount: Double, unit: String?, location: Location = Location.FRIDGE) =
        f.repository.addItem(InventoryAdd(ingredientId, location, AddQuantity.Exact(amount, unit)))

    @Test
    fun `an amount is stored in the base unit`() = runTest(dispatcher) {
        val outcome = add(f.chicken, 1.0, "kg").outcome()

        val item = f.items(f.chicken).single()
        assertEquals(AddOutcome.NewBatch(item.id), outcome)
        assertEquals(1000.0, item.amount!!, 1e-9)
        assertNull(item.level)
        assertEquals(InventoryKind.INGREDIENT, item.kind)
        assertEquals(Location.FRIDGE, item.location)
        assertEquals(f.now, item.addedAt)
        assertNull(item.openedAt)
        assertFalse(item.useByUserSet)
    }

    @Test
    fun `pounds convert to grams`() = runTest(dispatcher) {
        add(f.chicken, 2.0, "lb")

        assertEquals(907.18474, f.items(f.chicken).single().amount!!, 1e-6)
    }

    @Test
    fun `an ingredient unit converts with its factor`() = runTest(dispatcher) {
        add(f.garlic, 3.0, "cloves", Location.PANTRY)

        assertEquals(0.3, f.items(f.garlic).single().amount!!, 1e-9)
    }

    @Test
    fun `a plain count of an each ingredient is stored as is`() = runTest(dispatcher) {
        add(f.garlic, 2.0, null, Location.PANTRY)

        assertEquals(2.0, f.items(f.garlic).single().amount!!, 1e-9)
    }

    @Test
    fun `a unit that can't be converted saves nothing`() = runTest(dispatcher) {
        val problem = add(f.chicken, 1.0, "cup").problem()

        assertEquals(AddProblem.NeedsConversion("cup", BaseUnit.GRAM), problem)
        assertEquals(0, f.count("inventory_item"))
        assertEquals(0, f.count("inventory_event"))
    }

    @Test
    fun `adding again at the same location makes a second batch with its own use-by`() = runTest(dispatcher) {
        add(f.chicken, 500.0, "g")
        val nextDay = OfflineInventoryRepository(f.db, Clock.fixed(f.now.plusSeconds(86_400), ZoneOffset.UTC), f.settings)
        nextDay.addItem(InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(300.0, "g")))

        val (first, next) = f.items(f.chicken)
        assertNotEquals(first.id, next.id)
        assertEquals(500.0, first.amount!!, 1e-9)
        assertEquals(300.0, next.amount!!, 1e-9)
        assertEquals(f.today.plusDays(2), first.useBy)
        assertEquals(f.today.plusDays(3), next.useBy)
    }

    @Test
    fun `each add writes an add event`() = runTest(dispatcher) {
        add(f.chicken, 1.5, "kg")

        val item = f.items(f.chicken).single()
        val event = f.events(item.id).single()
        assertEquals(EventType.ADD, event.type)
        assertEquals(f.now, event.occurredAt)
        assertEquals(f.chicken, event.ingredientId)
        assertEquals(1500.0, event.amountDelta!!, 1e-9)
        assertNull(event.levelAfter)
        assertNull(event.locationFrom)
        assertEquals(Location.FRIDGE, event.locationTo)
        assertNull(event.itemSnapshot)
        assertFalse(event.wasUseSoon)
        assertTrue(event.actionId.isNotBlank())
    }

    @Test
    fun `values the form never sends throw`() = runTest(dispatcher) {
        assertThrowsIllegalArgument { add(f.chicken, 0.0, "g") }
        assertThrowsIllegalArgument { add(f.chicken, -1.0, "g") }
        assertThrowsIllegalArgument { add(f.chicken, Double.NaN, "g") }
        assertThrowsIllegalArgument {
            f.repository.addItem(InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.AtLevel()))
        }
        assertThrowsIllegalArgument { f.repository.addItems(emptyList()) }
        assertEquals(0, f.count("inventory_item"))
    }

    @Test
    fun `an ingredient that doesn't exist saves nothing`() = runTest(dispatcher) {
        assertEquals(AddProblem.IngredientNotFound, add(9_999, 1.0, "g").problem())
        assertEquals(0, f.count("inventory_item"))
    }
}
