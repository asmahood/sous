package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Observing one item with its ingredient, for the item screen. */
@RunWith(SousTestRunner::class)
class ObserveItemTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    private suspend fun addCans(count: Double) = f.repository
        .addItem(InventoryAdd(f.cannedTomatoes, Location.PANTRY, AddQuantity.Exact(count, null)))
        .outcome().itemId

    @Test
    fun `an ingredient batch comes with its ingredient`() = runTest(dispatcher) {
        val id = addCans(3.0)

        val detail = f.repository.observeItem(id).first()!!

        assertEquals(f.item(id)!!.toModel(), detail.item)
        assertEquals("Canned tomatoes", detail.ingredient?.name)
        assertEquals(5, detail.ingredient?.openedDays)
    }

    @Test
    fun `a leftover has no ingredient`() = runTest(dispatcher) {
        val id = f.leftover(name = "Chili")

        val detail = f.repository.observeItem(id).first()!!

        assertEquals("Chili", detail.item.name)
        assertNull(detail.ingredient)
    }

    @Test
    fun `it re-emits after the use-by is set and after opening`() = runTest(dispatcher) {
        val id = addCans(1.0)

        f.repository.setUseBy(id, f.today.plusDays(10))
        val edited = f.repository.observeItem(id).first()!!.item
        assertEquals(f.today.plusDays(10), edited.useBy)
        assertEquals(true, edited.useByUserSet)

        f.repository.markOpened(id)
        val opened = f.repository.observeItem(id).first()!!.item
        assertEquals(f.now, opened.openedAt)
        assertEquals(Location.FRIDGE, opened.location)
    }

    @Test
    fun `a missing item is null`() = runTest(dispatcher) {
        val id = addCans(1.0)
        f.db.inventoryItemDao().delete(f.item(id)!!)

        assertNull(f.repository.observeItem(id).first())
        assertNull(f.repository.observeItem(9_999).first())
    }
}
