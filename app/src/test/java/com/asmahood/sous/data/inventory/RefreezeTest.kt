package com.asmahood.sous.data.inventory

import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousJUnitRunner
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The refreeze rule (#216): thawed raw meat, poultry and seafood stay out of the freezer. */
@RunWith(SousJUnitRunner::class)
class RefreezeTest {

    private val thawed = Instant.parse("2026-12-01T10:00:00Z")

    @Test
    fun `never thawed is OK anywhere`() {
        Location.entries.forEach { location ->
            assertEquals(Refreeze.OK, Refreeze.of(InventoryKind.INGREDIENT, "Meat & Poultry", location, thawedAt = null))
        }
    }

    @Test
    fun `in the freezer is OK even if it was thawed before`() {
        assertEquals(Refreeze.OK, Refreeze.of(InventoryKind.INGREDIENT, "Seafood", Location.FREEZER, thawed))
    }

    @Test
    fun `thawed raw meat, poultry and seafood is not advised`() {
        listOf("Meat & Poultry", "Seafood").forEach { category ->
            listOf(Location.FRIDGE, Location.PANTRY).forEach { location ->
                assertEquals(Refreeze.NOT_ADVISED, Refreeze.of(InventoryKind.INGREDIENT, category, location, thawed))
            }
        }
    }

    @Test
    fun `other thawed ingredients, leftovers and prepared items may go back with a note`() {
        assertEquals(Refreeze.THAWED_EARLIER, Refreeze.of(InventoryKind.INGREDIENT, "Grains & Baking", Location.FRIDGE, thawed))
        assertEquals(Refreeze.THAWED_EARLIER, Refreeze.of(InventoryKind.INGREDIENT, "Frozen", Location.FRIDGE, thawed))
        assertEquals(Refreeze.THAWED_EARLIER, Refreeze.of(InventoryKind.LEFTOVER, null, Location.FRIDGE, thawed))
        assertEquals(Refreeze.THAWED_EARLIER, Refreeze.of(InventoryKind.PREPARED, null, Location.FRIDGE, thawed))
    }
}
