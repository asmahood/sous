package com.asmahood.sous.di

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class EngineModuleTest {

    @Test
    fun `clock uses the device time zone`() {
        assertEquals(ZoneId.systemDefault(), EngineModule.provideClock().zone)
    }
}
