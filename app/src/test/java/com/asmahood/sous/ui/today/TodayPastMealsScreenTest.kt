package com.asmahood.sous.ui.today

import com.asmahood.sous.testing.SousTestRunner
import java.time.Clock
import kotlinx.coroutines.flow.flowOf
import com.asmahood.sous.notifications.digest.FakeDigestNotifications
import com.asmahood.sous.notifications.digest.FakeDigestStateStore
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.grocery.FakeGroceryAdds
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.InventoryEntry
import com.asmahood.sous.data.inventory.UseSoonList
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.MutableClock
import com.asmahood.sous.data.plan.RemoveMealResult
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.plan.FakePlanRepository
import com.asmahood.sous.ui.plan.PlanFixture
import com.asmahood.sous.ui.plan.TODAY
import com.asmahood.sous.ui.plan.ref
import com.asmahood.sous.ui.theme.SousTheme
import java.time.ZoneOffset
import com.asmahood.sous.testing.MainDispatcherRule
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The missed meal cards, the leftovers marked eaten and the short-slot warning on Today. */
@RunWith(SousTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class TodayPastMealsScreenTest {

    @get:Rule(order = 0)
    val main = MainDispatcherRule(StandardTestDispatcher())

    @get:Rule(order = 1)
    val composeRule = createComposeRule(effectContext = main.dispatcher)

    private val cookedMeals = mutableListOf<Long>()
    private val moved = mutableListOf<Long>()
    private val removed = mutableListOf<Long>()
    private val notEaten = mutableListOf<RolledLeftovers>()

    private val loaded = TodayUiState.Loaded(
        portions = 2,
        filter = RecipeTypeFilter.MAINS,
        sections = Bucket.entries.map { TodaySection(it, emptyList(), 0, false) },
    )

    private val chicken = MissedMeal(1, ref(-1, MealType.DINNER), listOf("Garlic chicken", "Rice"))
    private val chili = RolledLeftovers(ref(-1, MealType.LUNCH), 2, listOf("Chili"))

    private fun show(state: TodayUiState = loaded, missed: List<MissedMeal> = listOf(chicken), rolled: List<RolledLeftovers> = listOf(chili), busy: Boolean = false) {
        composeRule.setContent {
            SousTheme {
                TodayScreen(
                    state = state,
                    useSoon = null,
                    onOpenUseSoon = {},
                    onFilter = {},
                    onToggleExpanded = {},
                    onOpenRecipe = {},
                    onNewRecipe = {},
                    onCookedMeal = { cookedMeals += it },
                    past = PastMeals(
                        today = TODAY,
                        missed = missed,
                        rolled = rolled,
                        busy = busy,
                        onMove = { moved += it },
                        onRemove = { removed += it },
                        onNotEaten = { notEaten += it },
                    ),
                )
            }
        }
    }

    @Test
    fun `a missed meal asks whether it was cooked, and Cooked it opens Mark as cooked for it`() {
        show()

        composeRule.onNodeWithText("Garlic chicken with Rice").assertIsDisplayed()
        composeRule.onNodeWithText("Planned for last night. Did you cook it?").assertIsDisplayed()
        composeRule.onNodeWithText("Cooked it").performClick()

        assertEquals(listOf(1L), cookedMeals)
    }

    @Test
    fun `move asks for the meal's new slot`() {
        show()

        composeRule.onNodeWithText("Move").performClick()

        assertEquals(listOf(1L), moved)
    }

    @Test
    fun `remove asks first`() {
        show()

        composeRule.onNodeWithText("Remove").performClick()
        composeRule.onNodeWithText("Remove Garlic chicken with Rice?").assertIsDisplayed()
        assertEquals(emptyList<Long>(), removed)

        composeRule.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<Long>(), removed)

        composeRule.onNodeWithText("Remove").performClick()
        composeRule.onNode(hasText("Remove") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf(1L), removed)
    }

    @Test
    fun `leftovers marked eaten can be corrected to didn't eat`() {
        show()

        composeRule.onNodeWithText("Leftovers marked eaten").assertIsDisplayed()
        composeRule.onNodeWithText("Planned for yesterday’s lunch").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Didn’t eat Chili, yesterday’s lunch").performClick()

        assertEquals(listOf(chili), notEaten)
    }

    @Test
    fun `the corrections wait while one is saved`() {
        show(busy = true)

        composeRule.onNodeWithText("Move").assertIsNotEnabled()
        composeRule.onNodeWithText("Remove").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Didn’t eat Chili, yesterday’s lunch").assertIsNotEnabled()
    }

    @Test
    fun `with no recipes the cards still show`() {
        show(state = TodayUiState.NoRecipes)

        composeRule.onNodeWithText("Garlic chicken with Rice").assertIsDisplayed()
        composeRule.onNodeWithText("Leftovers marked eaten").assertIsDisplayed()
    }

    @Test
    fun `nothing missed and nothing eaten shows neither card`() {
        show(missed = emptyList(), rolled = emptyList())

        composeRule.onNodeWithText("Missed").assertDoesNotExist()
        composeRule.onNodeWithText("Leftovers marked eaten").assertDoesNotExist()
    }

    @Test
    fun `removing a missed meal names the leftovers slots it emptied`() {
        val plan = FakePlanRepository().apply { removeResult = RemoveMealResult.Removed(listOf(ref(1, MealType.LUNCH))) }
        val viewModel = viewModel(plan = plan)
        composeRule.setContent {
            SousTheme {
                TodayScreen(onOpenRecipe = {}, onNewRecipe = {}, onOpenUseSoon = {}, onOpenItem = {}, viewModel = viewModel, digestViewModel = hiddenDigest(main.dispatcher), aiViewModel = noAi(), suggestViewModel = noSuggest())
            }
        }

        viewModel.onRemoveMissed(1)

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Meal removed · cleared leftovers on tomorrow’s lunch").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `eating that leaves a slot short says so in the undo snackbar`() {
        val inventory = FakeInventoryRepository()
        val plan = FakePlanRepository()
        var eaten = false
        inventory.onAdjust = { eaten = true; AdjustResult.Updated(it.itemId, removed = false, lowOnStock = false, actionId = "eat-1") }
        plan.uncovered = { if (eaten) listOf(PlanSlot(TODAY.plusDays(1), MealType.LUNCH, SlotKind.LEFTOVERS, 1)) else emptyList() }
        val viewModel = viewModel(
            inventory,
            plan,
            listOf(InventoryEntry.Leftover(1, 1, "Chili", Location.FRIDGE, 2.0, TODAY.plusDays(2), false, TODAY.atStartOfDay().toInstant(ZoneOffset.UTC), null)),
        )
        composeRule.setContent {
            SousTheme {
                TodayScreen(onOpenRecipe = {}, onNewRecipe = {}, onOpenUseSoon = {}, onOpenItem = {}, viewModel = viewModel, digestViewModel = hiddenDigest(main.dispatcher), aiViewModel = noAi(), suggestViewModel = noSuggest())
            }
        }

        composeRule.onNodeWithText("Eat 1").performClick()

        composeRule.waitUntil(5_000) { viewModel.undoAction != null }
        assertEquals("Ate 1 portion of chili. Not enough left for tomorrow’s lunch.", viewModel.undoAction?.message)
    }

    /** A real Today view model over fakes, with the cards loaded and [leftovers] in stock. */
    private fun viewModel(
        inventory: FakeInventoryRepository = FakeInventoryRepository(),
        plan: FakePlanRepository = FakePlanRepository(),
        leftovers: List<InventoryEntry> = emptyList(),
    ): TodayViewModel {
        val ratings = FakeRatingRepository()
        // Replayed flows: tryEmit always succeeds, no suspending needed.
        for (day in -1L..1L) assertTrue(inventory.useSoon(TODAY.plusDays(day)).tryEmit(UseSoonList(emptyList(), emptyList())))
        assertTrue(inventory.inventory(null).tryEmit(leftovers))
        assertTrue(ratings.unratedMeals.tryEmit(emptyList()))
        return TodayViewModel(
            FakeKitchenStateRepository().apply { state.value = PlanFixture().kitchen() }, SavedStateHandle(), inventory,
            DayTicker { MutableStateFlow(TODAY) }, FakeSettingsRepository(), ratings,
            main.dispatcher, plan, MutableClock(TODAY.atTime(20, 0).toInstant(ZoneOffset.UTC)), FakeDayRollover(), FakeGroceryAdds(), com.asmahood.sous.data.note.FakeCookNoteRepository(),
        )
    }
}

/** A digest view model that shows nothing: the digest is off. Runs on [dispatcher], the test's Main. */
internal fun hiddenDigest(dispatcher: CoroutineDispatcher) = DigestCardViewModel(
    FakeSettingsRepository(Settings(digestEnabled = false)),
    FakeDigestStateStore(),
    FakeDigestNotifications(),
    FakeKitchenStateRepository(),
    DayTicker { flowOf(TODAY) },
    Clock.systemUTC(),
    dispatcher,
)

/** Almost cards' Ask for a substitute stays hidden: no AI provider. */
private fun noAi() = AiSubstitutesViewModel(
    com.asmahood.sous.ai.AiRouter(com.asmahood.sous.ui.kitchen.FakeSettingsRepository(), emptySet()),
)

/** What can I make's Suggest something new stays hidden: no AI provider. */
private fun noSuggest() = com.asmahood.sous.ui.suggest.SuggestRecipeViewModel(
    com.asmahood.sous.ui.suggest.AiRecipeIdeas(
        com.asmahood.sous.ai.AiRouter(FakeSettingsRepository(), emptySet()),
        com.asmahood.sous.ui.catalog.FakeCatalogRepository(),
        FakeKitchenStateRepository(),
        com.asmahood.sous.ui.tags.FakeTagRepository(),
    ),
    com.asmahood.sous.ui.suggest.SuggestedMeals(
        FakeKitchenStateRepository(),
        com.asmahood.sous.ui.catalog.FakeCatalogRepository(),
        com.asmahood.sous.ui.recipes.FakeRecipeRepository(),
        com.asmahood.sous.ui.tags.FakeTagRepository(),
        com.asmahood.sous.ui.grocery.FakeGroceryRepository(),
        com.asmahood.sous.data.grocery.FakeGroceryAdds(),
    ),
    com.asmahood.sous.ui.tags.FakeTagRepository(),
    FakeSettingsRepository(),
    com.asmahood.sous.data.importer.ImportedRecipeStore(),
    com.asmahood.sous.ai.gemini.FakeGeminiAccount(),
    com.asmahood.sous.ui.suggest.SuggestMemory(),
)
