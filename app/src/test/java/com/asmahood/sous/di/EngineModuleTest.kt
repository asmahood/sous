package com.asmahood.sous.di

import com.asmahood.sous.testing.SousJUnitRunner
import java.time.ZoneId
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class EngineModuleTest {

    private val originalZone: TimeZone = TimeZone.getDefault()

    @After
    fun restoreZone() {
        TimeZone.setDefault(originalZone)
    }

    @Test
    fun `clock uses the device time zone`() {
        assertEquals(ZoneId.systemDefault(), EngineModule.provideClock().zone)
    }

    @Test
    fun `clock follows device time zone changes`() {
        val clock = EngineModule.provideClock()

        TimeZone.setDefault(TimeZone.getTimeZone("America/Toronto"))
        assertEquals(ZoneId.of("America/Toronto"), clock.zone)

        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        assertEquals(ZoneId.of("Asia/Tokyo"), clock.zone)
    }

    @Test
    fun `clock reports the current instant`() {
        val before = System.currentTimeMillis()
        val now = EngineModule.provideClock().millis()
        assertTrue(now in before..System.currentTimeMillis())
    }
}
