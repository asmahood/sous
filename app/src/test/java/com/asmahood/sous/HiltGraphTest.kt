package com.asmahood.sous

import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Clock
import javax.inject.Inject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Verifies the singleton graph builds and the Hilt entry points are wired. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class HiltGraphTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var clock: Clock

    @Inject
    lateinit var sameClock: Clock

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun `clock is a singleton`() {
        assertSame(clock, sameClock)
    }

    @Test
    fun `main activity is a hilt entry point`() {
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            assertNotNull(controller.setup().get())
        }
    }
}
