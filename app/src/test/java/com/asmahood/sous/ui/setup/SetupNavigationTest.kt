package com.asmahood.sous.ui.setup

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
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
import com.asmahood.sous.notifications.digest.DigestStateStore
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.navigation.TopLevelTab
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import com.asmahood.sous.di.HiltTestDispatcherRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * First-launch setup (#54 AC2, #19 AC5), driven through the real [MainActivity]: where the app
 * opens, its steps (portions, the digest and its notification permission, the kitchen), and where
 * skipping and setting up with bulk add lead.
 */
@HiltAndroidTest
@RunWith(SousTestRunner::class)
@Config(application = HiltTestApplication::class)
class SetupNavigationTest {

    // The app's dispatchers, scope, database and settings run on this one test clock, which the
    // Compose rule drives: nothing in the app runs on a real thread (#279).
    @get:Rule(order = 0)
    val dispatcherRule = HiltTestDispatcherRule()

    @get:Rule(order = 1)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 2)
    val composeRule = createEmptyComposeRule(effectContext = dispatcherRule.dispatcher)

    @Inject
    lateinit var db: SousDatabase

    @Inject
    lateinit var settings: SettingsRepository

    @Inject
    lateinit var inventory: InventoryRepository

    @Inject
    lateinit var digestState: DigestStateStore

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

    /**
     * Runs [block] on the test clock (where the app's database and settings run) and returns its
     * result. The Compose rule drives the clock while it waits, so the main thread never blocks.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> onClock(block: suspend CoroutineScope.() -> T): T {
        val result = CoroutineScope(dispatcherRule.dispatcher).async(block = block)
        composeRule.waitUntil(timeoutMillis = 5_000) { result.isCompleted }
        return result.getCompleted()
    }

    private fun setupCompleted() = onClock { settings.settings.first().setupCompleted }

    /** Whether something in the app handles Back; if not, Back leaves the app. */
    private fun backIsHandled(): Boolean {
        var handled = false
        scenario.onActivity { handled = it.onBackPressedDispatcher.hasEnabledCallbacks() }
        return handled
    }

    private fun pressBack() = scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    /** A seeded catalog with two starter staples (salt, white rice) and one other ingredient. */
    private fun seedCatalog(): Long = onClock {
        val pantry = db.categoryDao().insertAll(listOf(category("Pantry"))).single()
        db.ingredientDao().insert(ingredient(pantry, name = "Salt", seedKey = "salt"))
        db.ingredientDao().insert(ingredient(pantry, name = "White rice", seedKey = "white-rice"))
        db.ingredientDao().insert(ingredient(pantry, name = "Garlic", seedKey = "garlic"))
    }

    private fun assertOnWelcome() = assertOnStep(R.string.setup_title)

    private fun assertOnStep(@StringRes titleId: Int) {
        waitForNode(title(titleId))
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }
    }

    private fun clickText(@StringRes id: Int) = composeRule.onNodeWithText(string(id)).performClick()

    private fun allowNotifications() =
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    /** Answers the notification permission request the activity made last. */
    private fun answerNotifications(granted: Boolean) {
        // Asked once setup has read whether it asked before, off the main thread.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            var asked = false
            scenario.onActivity { asked = shadowOf(it).lastRequestedPermission != null }
            asked
        }
        scenario.onActivity { activity ->
            val request = shadowOf(activity).lastRequestedPermission
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), request.requestedPermissions.toList())
            if (granted) allowNotifications()
            val result = if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
            // What the system calls with the answer; the activity hands it to the result launcher.
            @Suppress("DEPRECATION")
            activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(result))
        }
    }

    private fun digestStore() = onClock { digestState.state.first() }

    /** Waits for the prompt to be saved as answered. */
    private fun awaitPromptAnswered() {
        onClock { digestState.state.first { it.promptAnswered } }
    }

    /** From the welcome, through portions and the digest (notifications already allowed) to the kitchen step. */
    private fun goToKitchenStep() {
        clickText(R.string.setup_action_next)
        assertOnStep(R.string.setup_digest_title)
        clickText(R.string.setup_action_next)
        assertOnStep(R.string.setup_kitchen_title)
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
        composeRule.onNodeWithText(string(R.string.setup_step, 1, 3)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.settings_dinner_portions)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.setup_action_next)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.setup_action_skip_setup)).assertIsDisplayed()
        // The welcome is the only screen: nothing (Today included) is behind it.
        assertEquals(false, backIsHandled())
        assertEquals(false, setupCompleted())
    }

    @Test
    fun `a page shared before setup waits for it, then opens the import`() {
        seedCatalog()
        // No link, so the import settles without fetching anything.
        val share = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "Dinner at 7?")
        scenario = ActivityScenario.launch(share)

        assertOnWelcome()
        composeRule.onNode(title(R.string.import_recipe_title)).assertDoesNotExist()

        clickText(R.string.setup_action_skip_setup)

        waitForNode(title(R.string.import_recipe_title))
        assertEquals(true, setupCompleted())
        // Back from the import returns to Today, which replaced the welcome.
        pressBack()
        assertOnToday()
    }

    @Test
    fun `skipping opens Today and the welcome doesn't come back`() {
        seedCatalog()
        launch()
        assertOnWelcome()

        clickText(R.string.setup_action_skip_setup)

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
        allowNotifications()
        launch()
        assertOnWelcome()
        goToKitchenStep()

        clickText(R.string.setup_action_set_up)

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
    fun `closing bulk add returns to the kitchen step`() {
        seedCatalog()
        allowNotifications()
        launch()
        assertOnWelcome()
        goToKitchenStep()
        clickText(R.string.setup_action_set_up)
        waitForNode(hasText("Salt") and isToggleable())

        // The staples are ticked, so closing asks first.
        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()
        composeRule.onNodeWithText(string(R.string.action_discard)).performClick()

        assertOnStep(R.string.setup_kitchen_title)
        assertEquals(false, setupCompleted())
    }

    @Test
    fun `portions are saved, and back walks back through the steps`() {
        seedCatalog()
        allowNotifications()
        launch()
        assertOnWelcome()

        composeRule.onNodeWithContentDescription(string(R.string.settings_step_more, string(R.string.settings_dinner_portions)))
            .performClick()
        clickText(R.string.setup_action_next)
        assertOnStep(R.string.setup_digest_title)
        composeRule.onNodeWithText(string(R.string.setup_step, 2, 3)).assertIsDisplayed()
        assertEquals(3, onClock { settings.settings.first().dinnerPortions })

        assertEquals(true, backIsHandled())
        pressBack()
        assertOnWelcome()
        composeRule.onNodeWithText("3").assertIsDisplayed()
        assertEquals(false, backIsHandled())
    }

    @Test
    fun `declining notifications keeps the digest, and Today doesn't ask again`() {
        seedCatalog()
        launch()
        assertOnWelcome()
        clickText(R.string.setup_action_next)
        assertOnStep(R.string.setup_digest_title)

        clickText(R.string.setup_action_next)
        answerNotifications(granted = false)

        waitForNode(hasText(string(R.string.setup_digest_declined)))
        awaitPromptAnswered()
        clickText(R.string.setup_action_next)
        assertOnStep(R.string.setup_kitchen_title)
        clickText(R.string.setup_action_skip)

        assertOnToday()
        assertEquals(true, onClock { settings.settings.first().digestEnabled })
        composeRule.onNodeWithText(string(R.string.digest_prompt_allow)).assertDoesNotExist()
    }

    @Test
    fun `allowing notifications goes on to the kitchen step`() {
        seedCatalog()
        launch()
        assertOnWelcome()
        clickText(R.string.setup_action_next)
        assertOnStep(R.string.setup_digest_title)

        clickText(R.string.setup_action_next)
        answerNotifications(granted = true)

        assertOnStep(R.string.setup_kitchen_title)
        awaitPromptAnswered()
    }

    @Test
    fun `skipping on the digest step keeps the digest without asking, and Today still offers the prompt`() {
        seedCatalog()
        launch()
        assertOnWelcome()
        clickText(R.string.setup_action_next)
        assertOnStep(R.string.setup_digest_title)

        clickText(R.string.setup_action_skip_setup)

        assertOnToday()
        assertEquals(true, setupCompleted())
        assertEquals(false, digestStore().promptAnswered)
        scenario.onActivity { assertEquals(null, shadowOf(it).lastRequestedPermission) }
        waitForNode(hasText(string(R.string.digest_prompt_allow)))
    }

    @Test
    fun `an install with kitchen items opens on Today`() {
        val garlic = seedCatalog()
        onClock { inventory.addItem(InventoryAdd(garlic, Location.PANTRY, AddQuantity.Exact(1.0, null))) }

        launch()

        assertOnToday()
        assertEquals(true, setupCompleted())
    }

    @Test
    fun `an install with recipes opens on Today`() {
        seedCatalog()
        onClock { db.insertRecipe("Dal") }

        launch()

        assertOnToday()
        assertEquals(true, setupCompleted())
    }

    @Test
    fun `once set up, the app opens on Today`() {
        seedCatalog()
        onClock { settings.setSetupCompleted(true) }

        launch()

        assertOnToday()
    }
}
