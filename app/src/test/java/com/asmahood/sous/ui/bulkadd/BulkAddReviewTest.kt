package com.asmahood.sous.ui.bulkadd

import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.garlic
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.milk
import com.asmahood.sous.ui.bulkadd.BulkAddFixtures.salt
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class BulkAddReviewTest {

    private val today = LocalDate.of(2026, 12, 7)

    @Test
    fun `without an edit a row is at the usual location with the browse amount`() {
        val row = reviewRow(milk, 300.0, edit = null, units = emptyList(), today = today)

        assertEquals(Location.FRIDGE, row.location)
        assertEquals("300", row.amount)
        assertEquals("ml", row.unit)
        assertFalse(row.needsUseBy)
        assertNull(row.problem)
        assertEquals(InventoryAdd(milk.id, Location.FRIDGE, AddQuantity.Exact(300.0, "ml")), row.toAdd())
    }

    @Test
    fun `an edit overlays the defaults`() {
        val edit = ReviewEdit(location = Location.PANTRY, amount = "1.5", unit = "l", unitChosen = true)

        val row = reviewRow(milk, 300.0, edit, emptyList(), today)

        assertEquals(InventoryAdd(milk.id, Location.PANTRY, AddQuantity.Exact(1.5, "l")), row.toAdd())
    }

    @Test
    fun `a chosen plain count is kept as null`() {
        val row = reviewRow(garlic, 1.0, ReviewEdit(unit = null, unitChosen = true), emptyList(), today)

        assertNull(row.unit)
    }

    @Test
    fun `no shelf life at the location needs a use-by, sent only then`() {
        val date = today.plusDays(20)

        val freezer = reviewRow(salt, 0.0, ReviewEdit(location = Location.FREEZER, useByEpochDay = date.toEpochDay()), emptyList(), today)
        assertTrue(freezer.needsUseBy)
        assertEquals(InventoryAdd(salt.id, Location.FREEZER, AddQuantity.AtLevel(Level.FULL), useBy = date), freezer.toAdd())

        val fridge = reviewRow(salt, 0.0, ReviewEdit(location = Location.FRIDGE, useByEpochDay = date.toEpochDay()), emptyList(), today)
        assertFalse(fridge.needsUseBy)
        assertNull(fridge.toAdd().useBy)
    }

    @Test
    fun `a use-by the save asked for is needed even where there is an estimate`() {
        val row = reviewRow(salt, 0.0, ReviewEdit(useByRequired = true), emptyList(), today)

        assertEquals(ReviewProblem.NEEDS_USE_BY, row.problem)
    }

    @Test
    fun `plain numbers drop a trailing zero`() {
        assertEquals("100", plainNumber(100.0))
        assertEquals("1.5", plainNumber(1.5))
    }
}
