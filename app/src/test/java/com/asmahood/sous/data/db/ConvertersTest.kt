package com.asmahood.sous.data.db

import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.testing.SousJUnitRunner
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class ConvertersTest {

    private val converters = Converters()

    @Test
    fun `local date is stored as epoch day`() {
        val date = LocalDate.of(2026, 11, 30)

        assertEquals(date.toEpochDay(), converters.localDateToEpochDay(date))
        assertEquals(date, converters.epochDayToLocalDate(date.toEpochDay()))
    }

    @Test
    fun `instant is stored as epoch millis`() {
        val instant = Instant.parse("2026-11-30T17:05:00.123Z")

        assertEquals(instant.toEpochMilli(), converters.instantToEpochMillis(instant))
        assertEquals(instant, converters.epochMillisToInstant(instant.toEpochMilli()))
    }

    @Test
    fun `inventory item snapshot round-trips through json`() {
        val item = InventoryItem(
            id = 7,
            kind = InventoryKind.INGREDIENT,
            ingredientId = 3,
            location = Location.FRIDGE,
            amount = 250.0,
            useBy = LocalDate.of(2026, 12, 4),
            addedAt = Instant.parse("2026-11-30T17:05:00Z"),
        )

        val json = converters.inventoryItemToJson(item)!!

        assertEquals(item, converters.jsonToInventoryItem(json))
    }

    @Test
    fun `snapshot with a field the model no longer has still loads`() {
        val json = """{"kind":"LEFTOVER","mealId":2,"name":"Curry","location":"FRIDGE","amount":2.0,"useBy":"2026-12-03",""" +
            """"addedAt":"2026-11-30T17:05:00Z","retiredField":true}"""

        assertEquals(2L, converters.jsonToInventoryItem(json)!!.mealId)
    }

    @Test
    fun `nulls stay null`() {
        assertNull(converters.localDateToEpochDay(null))
        assertNull(converters.epochDayToLocalDate(null))
        assertNull(converters.instantToEpochMillis(null))
        assertNull(converters.epochMillisToInstant(null))
        assertNull(converters.inventoryItemToJson(null))
        assertNull(converters.jsonToInventoryItem(null))
    }
}
