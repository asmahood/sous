package com.asmahood.sous.data.inventory

import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousTestRunner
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

/** The use-by set on every add: shelf life, never-expiring, not usually stored here, already opened. */
@RunWith(SousTestRunner::class)
class UseByTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() = f.db.close()

    private fun chicken(location: Location, useBy: LocalDate? = null) =
        InventoryAdd(f.chicken, location, AddQuantity.Exact(500.0, "g"), useBy = useBy)

    private fun salsa(location: Location, alreadyOpened: Boolean) =
        InventoryAdd(f.salsa, location, AddQuantity.Exact(400.0, "ml"), alreadyOpened = alreadyOpened)

    @Test
    fun `the use-by is the date added plus the shelf life at that location`() = runTest(dispatcher) {
        f.repository.addItem(chicken(Location.FRIDGE))
        f.repository.addItem(chicken(Location.FREEZER))

        assertEquals(listOf(f.today.plusDays(2), f.today.plusDays(270)), f.items(f.chicken).map { it.useBy })
    }

    @Test
    fun `a never-expiring ingredient gets no use-by`() = runTest(dispatcher) {
        f.repository.addItem(InventoryAdd(f.salt, Location.PANTRY, AddQuantity.AtLevel()))

        assertNull(f.items(f.salt).single().useBy)
    }

    @Test
    fun `a location it isn't usually stored at needs a use-by and saves nothing`() = runTest(dispatcher) {
        val problem = f.repository.addItem(chicken(Location.PANTRY)).problem()

        assertEquals(AddProblem.NeedsUseBy(Location.PANTRY), problem)
        assertEquals(0, f.count("inventory_item"))
        assertEquals(0, f.count("inventory_event"))
    }

    @Test
    fun `a use-by from the user is kept and marked user-set`() = runTest(dispatcher) {
        val date = f.today.plusDays(1)
        f.repository.addItem(chicken(Location.PANTRY, useBy = date))
        f.repository.addItem(chicken(Location.FRIDGE, useBy = f.today.plusDays(5)))

        val (pantry, fridge) = f.items(f.chicken)
        assertEquals(date, pantry.useBy)
        assertTrue(pantry.useByUserSet)
        assertEquals(f.today.plusDays(5), fridge.useBy)
        assertTrue(fridge.useByUserSet)
    }

    @Test
    fun `an already-opened add uses the after-opening shelf life and stays where it was put`() = runTest(dispatcher) {
        f.repository.addItem(salsa(Location.PANTRY, alreadyOpened = true))

        val item = f.items(f.salsa).single()
        assertEquals(f.today.plusDays(14), item.useBy)
        assertEquals(f.now, item.openedAt)
        assertEquals(Location.PANTRY, item.location)
        assertFalse(item.useByUserSet)
    }

    @Test
    fun `an unopened add of the same ingredient keeps the unopened shelf life`() = runTest(dispatcher) {
        f.repository.addItem(salsa(Location.PANTRY, alreadyOpened = false))

        val item = f.items(f.salsa).single()
        assertEquals(f.today.plusDays(365), item.useBy)
        assertNull(item.openedAt)
    }

    @Test
    fun `opening an ingredient whose shelf life opening does not change keeps the estimate there`() = runTest(dispatcher) {
        f.repository.addItem(InventoryAdd(f.chicken, Location.FRIDGE, AddQuantity.Exact(1.0, "kg"), alreadyOpened = true))

        val item = f.items(f.chicken).single()
        assertEquals(f.today.plusDays(2), item.useBy)
        assertEquals(f.now, item.openedAt)
    }

    @Test
    fun `opening is capped by a shorter unopened shelf life`() = runTest(dispatcher) {
        val shortLived = f.db.ingredientDao().getById(f.salsa)!!.copy(id = 0, name = "Fresh salsa", fridgeDays = 5)
        val id = f.db.ingredientDao().insert(shortLived)

        f.repository.addItem(InventoryAdd(id, Location.FRIDGE, AddQuantity.Exact(1.0, "l"), alreadyOpened = true))

        assertEquals(f.today.plusDays(5), f.items(id).single().useBy)
    }

    @Test
    fun `an already-opened add with an after-opening shelf life needs no use-by where it isn't usually stored`() = runTest(dispatcher) {
        f.repository.addItem(salsa(Location.FREEZER, alreadyOpened = true))

        assertEquals(f.today.plusDays(14), f.items(f.salsa).single().useBy)
    }

    @Test
    fun `an already-opened level item without an after-opening shelf life uses the shelf life there`() = runTest(dispatcher) {
        f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.LOW), alreadyOpened = true))

        val item = f.items(f.oil).single()
        assertEquals(f.today.plusDays(365), item.useBy)
        assertEquals(f.now, item.openedAt)
    }

    @Test
    fun `a user's use-by on an already-opened add is kept as given, not capped by opening`() = runTest(dispatcher) {
        val date = f.today.plusDays(30)
        f.repository.addItem(salsa(Location.PANTRY, alreadyOpened = true).copy(useBy = date))

        val item = f.items(f.salsa).single()
        assertEquals(date, item.useBy)
        assertTrue(item.useByUserSet)
        assertEquals(f.now, item.openedAt)
    }

    @Test
    fun `a user's use-by on a level add that updates the existing item is user-set`() = runTest(dispatcher) {
        f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.FULL)))
        assertFalse(f.items(f.oil).single().useByUserSet)

        val date = f.today.plusDays(10)
        f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.LOW), useBy = date))

        val item = f.items(f.oil).single()
        assertEquals(date, item.useBy)
        assertTrue(item.useByUserSet)
    }
}
