package com.asmahood.sous.data.grocery

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class GroceryCategoryOrderTest {

    private fun category(id: Long, sortOrder: Int) = Category(
        id = id,
        name = "C$id",
        sortOrder = sortOrder,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.GRAM,
        defaultLocation = Location.FRIDGE,
    )

    /** Catalog order is 2, 1, 4, 3 (sort order, then id). */
    private val catalog = listOf(category(1, 2), category(2, 1), category(3, 3), category(4, 2))

    private fun order(saved: List<Long>) = GroceryCategoryOrder.apply(catalog, saved).map { it.id }

    @Test
    fun `no saved order is the catalog's order`() {
        assertEquals(listOf(2L, 1L, 4L, 3L), order(emptyList()))
    }

    @Test
    fun `saved ids come first in saved order, the rest follow in catalog order`() {
        assertEquals(listOf(3L, 4L, 2L, 1L), order(listOf(3, 4)))
        assertEquals(listOf(1L, 3L, 4L, 2L), order(listOf(1, 3, 4, 2)))
    }

    @Test
    fun `unknown and repeated ids are ignored`() {
        assertEquals(listOf(3L, 2L, 1L, 4L), order(listOf(99, 3, 3, 2, 99)))
    }
}
