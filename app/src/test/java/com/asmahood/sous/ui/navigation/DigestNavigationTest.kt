package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.asmahood.sous.testing.HiltTestActivity
import com.asmahood.sous.testing.registerHiltTestActivity
import com.asmahood.sous.ui.theme.SousTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A tap on the digest notification opens the digest screen over the current one (#52 AC6). */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class DigestNavigationTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val registerActivity = registerHiltTestActivity()

    @get:Rule(order = 2)
    val composeRule = createAndroidComposeRule<HiltTestActivity>()

    private lateinit var navController: NavHostController
    private var openDigest by mutableStateOf(false)

    @Before
    fun setUp() {
        hiltRule.inject()
        composeRule.setContent {
            navController = rememberNavController()
            SousTheme {
                SousNavHost(navController = navController, openDigest = openDigest, onDigestOpened = { openDigest = false })
            }
        }
    }

    private fun onDigest() = navController.currentDestination?.hasRoute(Digest::class) == true

    @Test
    fun `opening the digest shows it over Today, and back returns to Today`() {
        composeRule.runOnUiThread { openDigest = true }
        composeRule.waitForIdle()

        assertTrue(onDigest())
        assertFalse(openDigest)
        composeRule.onNode(hasText("Daily digest") and isHeading()).assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        assertTrue(navController.currentDestination?.hasRoute(TodayHome::class) == true)
    }

    @Test
    fun `opening it twice keeps one digest screen`() {
        composeRule.runOnUiThread { openDigest = true }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { openDigest = true }
        composeRule.waitForIdle()

        assertEquals(1, navController.currentBackStack.value.count { it.destination.hasRoute(Digest::class) })
    }
}
