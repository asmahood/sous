package com.asmahood.sous.data.inventory

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Bulk add: one transaction, one action id, all-or-nothing. */
@RunWith(SousTestRunner::class)
class AddItemsTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    @Test
    fun `every item is saved with an add event under one action id`() = runTest(dispatcher) {
        val result = f.repository.addItems(
            listOf(
                InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(1.0, "kg")),
                InventoryAdd(f.garlic, Location.PANTRY, AddQuantity.Exact(2.0, null)),
                InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel()),
            ),
        )

        val ids = listOf(f.chicken, f.garlic, f.oil).map { f.items(it).single().id }
        assertEquals(AddItemsResult.Added(ids.map { AddOutcome.NewBatch(it) }, actionId = ANY_ACTION), result.anyAction())
        val events = ids.map { f.events(it).single() }
        assertEquals(1, events.map { it.actionId }.distinct().size)
        assertEquals(3, f.count("inventory_event"))
    }

    @Test
    fun `any problem saves nothing and reports every problem by index`() = runTest(dispatcher) {
        val result = f.repository.addItems(
            listOf(
                InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(1.0, "kg")),
                InventoryAdd(9_999, Location.PANTRY, AddQuantity.Exact(1.0, null)),
                InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(1.0, "cup")),
                InventoryAdd(f.chicken, Location.PANTRY, AddQuantity.Exact(1.0, "kg")),
            ),
        )

        assertEquals(
            AddItemsResult.Invalid(
                mapOf(
                    1 to AddProblem.IngredientNotFound,
                    2 to AddProblem.NeedsConversion("cup", BaseUnit.GRAM),
                    3 to AddProblem.NeedsUseBy(Location.PANTRY),
                ),
            ),
            result,
        )
        assertEquals(0, f.count("inventory_item"))
        assertEquals(0, f.count("inventory_event"))
    }

    @Test
    fun `a value the form never sends rolls back the whole add`() = runTest(dispatcher) {
        try {
            f.repository.addItems(
                listOf(
                    InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(1.0, "kg")),
                    InventoryAdd(f.oil, Location.PANTRY, AddQuantity.Exact(1.0, "l")),
                ),
            )
        } catch (expected: IllegalArgumentException) {
            // expected
        }

        assertEquals(0, f.count("inventory_item"))
        assertEquals(0, f.count("inventory_event"))
    }

    @Test
    fun `a later level add in the same bulk updates the item an earlier one made`() = runTest(dispatcher) {
        val result = f.repository.addItems(
            listOf(
                InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.LOW)),
                InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.FULL)),
            ),
        )

        val item = f.items(f.oil).single()
        assertEquals(AddItemsResult.Added(listOf(AddOutcome.NewBatch(item.id), AddOutcome.LevelUpdated(item.id)), actionId = ANY_ACTION), result.anyAction())
        assertEquals(Level.FULL, item.level)
        assertEquals(2, f.events(item.id).size)
    }
}
