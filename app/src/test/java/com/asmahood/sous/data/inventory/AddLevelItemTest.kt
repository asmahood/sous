package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Adding level-tracked ingredients: one item per location, updated by later adds. */
@RunWith(RobolectricTestRunner::class)
class AddLevelItemTest {

    private val f = InventoryFixture()

    @Before
    fun setUp() = runTest { f.seed() }

    @After
    fun tearDown() = f.db.close()

    @Test
    fun `the level defaults to full`() = runTest {
        val outcome = f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel())).outcome()

        val item = f.items(f.oil).single()
        assertEquals(AddOutcome.NewBatch(item.id), outcome)
        assertEquals(Level.FULL, item.level)
        assertNull(item.amount)
        assertEquals(f.today.plusDays(365), item.useBy)
        val event = f.events(item.id).single()
        assertEquals(Level.FULL, event.levelAfter)
        assertNull(event.amountDelta)
        assertNull(event.itemSnapshot)
    }

    @Test
    fun `adding again at the same location updates the existing item`() = runTest {
        f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel(Level.LOW), alreadyOpened = true))
        val before = f.items(f.oil).single()
        val later = f.now.plusSeconds(10 * 86_400)
        val repository = OfflineInventoryRepository(f.db, Clock.fixed(later, ZoneOffset.UTC), f.settings)

        val outcome = repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.AtLevel())).outcome()

        val after = f.items(f.oil).single()
        assertEquals(AddOutcome.LevelUpdated(before.id), outcome)
        assertEquals(before.id, after.id)
        assertEquals(Level.FULL, after.level)
        assertEquals(f.today.plusDays(375), after.useBy)
        assertEquals(before.addedAt, after.addedAt)
        assertNull(after.openedAt)
        val event = f.events(after.id).last()
        assertEquals(EventType.ADD, event.type)
        assertEquals(later, event.occurredAt)
        assertEquals(Level.FULL, event.levelAfter)
        assertEquals(Location.PANTRY, event.locationTo)
        assertEquals(before.toModel(), event.itemSnapshot)
    }

    @Test
    fun `another location gets its own item`() = runTest {
        f.repository.addItem(InventoryAdd(f.salt, Location.PANTRY, AddQuantity.AtLevel()))
        f.repository.addItem(InventoryAdd(f.salt, Location.FRIDGE, AddQuantity.AtLevel(Level.LOW)))

        val items = f.items(f.salt)
        assertEquals(listOf(Location.PANTRY, Location.FRIDGE), items.map { it.location })
        assertEquals(listOf(Level.FULL, Level.LOW), items.map { it.level })
    }

    @Test
    fun `an amount for a level-tracked ingredient throws`() = runTest {
        assertThrowsIllegalArgument {
            f.repository.addItem(InventoryAdd(f.oil, Location.PANTRY, AddQuantity.Exact(1.0, "l")))
        }
    }
}
