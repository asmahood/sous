package com.asmahood.sous

import com.asmahood.sous.SplashGate.MAX_WAIT_FOR_TODAY_MS
import com.asmahood.sous.SplashGate.keepOnScreen
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.navigation.Setup
import com.asmahood.sous.ui.navigation.TodayGraph
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class SplashGateTest {

    @Test
    fun `stays while the start is undecided`() {
        assertTrue(keepOnScreen(start = null, todayReady = false, waitForToday = true, elapsedMs = 0))
        // The cap is only for Today's content: the start decision always comes first.
        assertTrue(keepOnScreen(start = null, todayReady = true, waitForToday = false, elapsedMs = MAX_WAIT_FOR_TODAY_MS))
    }

    @Test
    fun `goes as soon as the welcome is decided`() {
        assertFalse(keepOnScreen(start = Setup, todayReady = false, waitForToday = true, elapsedMs = 0))
    }

    @Test
    fun `stays on Today until its content is ready`() {
        assertTrue(keepOnScreen(start = TodayGraph, todayReady = false, waitForToday = true, elapsedMs = 100))
        assertFalse(keepOnScreen(start = TodayGraph, todayReady = true, waitForToday = true, elapsedMs = 100))
    }

    @Test
    fun `stops waiting for Today after the cap`() {
        assertTrue(keepOnScreen(start = TodayGraph, todayReady = false, waitForToday = true, elapsedMs = MAX_WAIT_FOR_TODAY_MS - 1))
        assertFalse(keepOnScreen(start = TodayGraph, todayReady = false, waitForToday = true, elapsedMs = MAX_WAIT_FOR_TODAY_MS))
    }

    @Test
    fun `doesn't wait for Today when another screen shows first`() {
        assertFalse(keepOnScreen(start = TodayGraph, todayReady = false, waitForToday = false, elapsedMs = 0))
    }
}
