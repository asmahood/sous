package com.asmahood.sous.ui.setup

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.MainActivity
import com.asmahood.sous.R
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.data.tag.insertRecipe
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.ui.navigation.TopLevelTab
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * First-launch setup (#19 AC5), driven through the real [MainActivity]: where the app opens, and
 * where skipping and setting up with bulk add lead.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class SetupNavigationTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    @Inject
    lateinit var db: SousDatabase

    @Inject
    lateinit var settings: SettingsRepository

    @Inject
    lateinit var inventory: InventoryRepository

    private lateinit var scenario: ActivityScenario<MainActivity>

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun plural(id: Int, count: Int) = context.resources.getQuantityString(id, count, count)

    private fun tab(tab: TopLevelTab): SemanticsMatcher = hasText(string(tab.label)) and isSelectable()

    private fun title(@StringRes id: Int): SemanticsMatcher = hasText(string(id)) and isHeading()

    private fun waitForNode(matcher: SemanticsMatcher) = composeRule.waitUntil(timeoutMillis = 5_000) {
        composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @After
    fun tearDown() {
        if (::scenario.isInitialized) scenario.close()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun setupCompleted() = runBlocking { settings.settings.first().setupCompleted }

    /** Whether something in the app handles Back; if not, Back leaves the app. */
    private fun backIsHandled(): Boolean {
        var handled = false
        scenario.onActivity { handled = it.onBackPressedDispatcher.hasEnabledCallbacks() }
        return handled
    }

    private fun pressBack() = scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    /** A seeded catalog with two starter staples (salt, white rice) and one other ingredient. */
    private fun seedCatalog(): Long = runBlocking {
        val pantry = db.categoryDao().insertAll(listOf(category("Pantry"))).single()
        db.ingredientDao().insert(ingredient(pantry, name = "Salt", seedKey = "salt"))
        db.ingredientDao().insert(ingredient(pantry, name = "White rice", seedKey = "white-rice"))
        db.ingredientDao().insert(ingredient(pantry, name = "Garlic", seedKey = "garlic"))
    }

    private fun assertOnWelcome() {
        waitForNode(title(R.string.setup_title))
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }
    }

    private fun assertOnToday() {
        waitForNode(title(R.string.tab_today))
        composeRule.onNode(tab(TopLevelTab.TODAY)).assertIsSelected()
        composeRule.onNode(title(R.string.setup_title)).assertDoesNotExist()
    }

    @Test
    fun `first launch opens on the welcome, and back leaves the app`() {
        seedCatalog()
        launch()

        assertOnWelcome()
        composeRule.onNodeWithText(string(R.string.setup_action_set_up)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.setup_action_skip)).assertIsDisplayed()
        // The welcome is the only screen: nothing (Today included) is behind it.
        assertEquals(false, backIsHandled())
        assertEquals(false, setupCompleted())
    }

    @Test
    fun `skipping opens Today and the welcome doesn't come back`() {
        seedCatalog()
        launch()
        assertOnWelcome()

        composeRule.onNodeWithText(string(R.string.setup_action_skip)).performClick()

        assertOnToday()
        assertEquals(true, setupCompleted())
        // Today replaced the welcome, so Back leaves the app.
        assertEquals(false, backIsHandled())

        // Tabs still keep their own stacks after starting on the welcome.
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        waitForNode(title(R.string.tab_kitchen))
        composeRule.onNode(tab(TopLevelTab.TODAY)).performClick()
        assertOnToday()
        assertEquals(false, backIsHandled())

        scenario.close()
        launch()
        assertOnToday()
    }

    @Test
    fun `setting up with bulk add starts with the staples ticked and lands on the kitchen`() {
        seedCatalog()
        launch()
        assertOnWelcome()

        composeRule.onNodeWithText(string(R.string.setup_action_set_up)).performClick()

        waitForNode(title(R.string.title_bulk_add))
        val salt = hasText("Salt") and isToggleable()
        waitForNode(salt)
        composeRule.onNode(salt).assertIsOn()
        composeRule.onNode(hasText("White rice") and isToggleable()).assertIsOn()
        composeRule.onNodeWithText(plural(R.plurals.bulk_add_review, 2)).performClick()

        waitForNode(title(R.string.title_bulk_add_review))
        composeRule.onNodeWithText(plural(R.plurals.bulk_add_save_all, 2)).performClick()

        // The kitchen lists the new items and says how many.
        waitForNode(title(R.string.tab_kitchen))
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).assertIsSelected()
        waitForNode(hasText(plural(R.plurals.kitchen_msg_bulk_added, 2)))
        waitForNode(hasText("Salt"))
        waitForNode(hasText("White rice"))
        assertEquals(true, setupCompleted())

        // Back goes to Today, then leaves the app.
        assertEquals(true, backIsHandled())
        pressBack()
        assertOnToday()
        assertEquals(false, backIsHandled())
    }

    @Test
    fun `closing bulk add returns to the welcome`() {
        seedCatalog()
        launch()
        assertOnWelcome()
        composeRule.onNodeWithText(string(R.string.setup_action_set_up)).performClick()
        waitForNode(hasText("Salt") and isToggleable())

        // The staples are ticked, so closing asks first.
        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()
        composeRule.onNodeWithText(string(R.string.action_discard)).performClick()

        assertOnWelcome()
        assertEquals(false, setupCompleted())
    }

    @Test
    fun `an install with kitchen items opens on Today`() {
        val garlic = seedCatalog()
        runBlocking { inventory.addItem(InventoryAdd(garlic, Location.PANTRY, AddQuantity.Exact(1.0, null))) }

        launch()

        assertOnToday()
        assertEquals(true, setupCompleted())
    }

    @Test
    fun `an install with recipes opens on Today`() {
        seedCatalog()
        runBlocking { db.insertRecipe("Dal") }

        launch()

        assertOnToday()
        assertEquals(true, setupCompleted())
    }

    @Test
    fun `once set up, the app opens on Today`() {
        seedCatalog()
        runBlocking { settings.setSetupCompleted(true) }

        launch()

        assertOnToday()
    }
}
