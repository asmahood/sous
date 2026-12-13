package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.asmahood.sous.R
import com.asmahood.sous.di.HiltTestDispatcherRule
import com.asmahood.sous.testing.HiltTestActivity
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.testing.registerHiltTestActivity
import com.asmahood.sous.ui.theme.SousTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A page shared to Sous while it's open opens the import over the current screen (#16 AC1, #324).
 * The shared text has no link, so the import doesn't fetch anything.
 */
@HiltAndroidTest
@RunWith(SousTestRunner::class)
@Config(application = HiltTestApplication::class)
class ShareNavigationTest {

    @get:Rule(order = 0)
    val dispatcherRule = HiltTestDispatcherRule()

    @get:Rule(order = 1)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 2)
    val registerActivity = registerHiltTestActivity()

    @get:Rule(order = 3)
    val composeRule = createAndroidComposeRule<HiltTestActivity>(effectContext = dispatcherRule.dispatcher)

    private lateinit var navController: NavHostController
    private var openImport by mutableStateOf<String?>(null)

    @Before
    fun setUp() {
        hiltRule.inject()
        composeRule.setContent {
            navController = rememberNavController()
            SousTheme {
                SousNavHost(navController = navController, openImport = openImport, onImportOpened = { openImport = null })
            }
        }
    }

    /** Shares [text] as MainActivity's onNewIntent does, and waits for the import to open. */
    private fun share(text: String) {
        composeRule.runOnUiThread { openImport = text }
        composeRule.waitForIdle()
    }

    private fun back() {
        composeRule.runOnUiThread { navController.popBackStack() }
        composeRule.waitForIdle()
    }

    private fun entries(): List<NavBackStackEntry> = navController.currentBackStack.value

    private fun imports() = entries().filter { it.destination.hasRoute(ImportRecipe::class) }

    private fun topImport(): String? = navController.currentBackStackEntry
        ?.takeIf { it.destination.hasRoute(ImportRecipe::class) }
        ?.toRoute<ImportRecipe>()?.sharedText

    private fun onRoute(route: kotlin.reflect.KClass<*>) = navController.currentDestination?.hasRoute(route) == true

    @Test
    fun `a share on Today opens the import over it`() {
        share("Tomato soup")

        assertEquals("Tomato soup", topImport())
        assertNull(openImport)
        back()
        assertTrue(onRoute(TodayHome::class))
    }

    @Test
    fun `a share on another tab opens the import over that tab`() {
        val recipes = composeRule.activity.getString(R.string.tab_recipes)
        composeRule.onNode(hasText(recipes) and isSelectable()).performClick()
        composeRule.waitForIdle()
        assertTrue(onRoute(RecipesHome::class))

        share("Tomato soup")

        assertEquals("Tomato soup", topImport())
        back()
        assertTrue(onRoute(RecipesHome::class))
    }

    @Test
    fun `a second share while an import is open replaces it`() {
        share("Tomato soup")
        share("Leek soup")

        assertEquals("Leek soup", topImport())
        assertEquals(1, imports().size)
        back()
        assertTrue(onRoute(TodayHome::class))
    }

    @Test
    fun `the same text shared twice opens the import both times`() {
        share("Tomato soup")
        back()
        assertTrue(onRoute(TodayHome::class))

        share("Tomato soup")

        assertEquals("Tomato soup", topImport())
        assertNull(openImport)
    }
}
