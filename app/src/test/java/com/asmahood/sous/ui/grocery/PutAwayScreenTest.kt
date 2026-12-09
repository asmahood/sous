package com.asmahood.sous.ui.grocery

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.asmahood.sous.data.grocery.FreezerSuggestion
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.theme.SousTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class PutAwayScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()

    private val actions = PutAwayActions(
        onClose = { calls += "close" },
        onConfirm = { calls += "confirm" },
        onAmountChange = { k, t -> calls += "amount $k $t" },
        onLocationChange = { k, l -> calls += "location $k $l" },
        onFreezeInstead = { calls += "freeze $it" },
        onResetUseBy = { calls += "reset $it" },
        onRemove = { calls += "remove $it" },
        onStartSearch = { calls += "search" },
        onCancelSearch = { calls += "cancel search" },
        onQueryChange = { calls += "query $it" },
        onPick = { calls += "pick $it" },
        onAddNewIngredient = { calls += "new $it" },
    )

    private val curry = source(7, TODAY.plusDays(4), "Chicken curry", 500.0)

    private fun row(
        key: Int,
        name: String,
        amount: PutAwayAmountUi = PutAwayAmountUi.Amount("500", "g", listOf("g", "kg"), "g"),
        location: Location = Location.FRIDGE,
        useBy: java.time.LocalDate? = TODAY.plusDays(2),
        useByChosen: Boolean = false,
        neverExpires: Boolean = false,
        needsUseBy: Boolean = false,
        suggestion: FreezerSuggestion? = null,
        thaw: PutAwayThaw? = null,
        offList: Boolean = false,
        problem: PutAwayRowProblem? = null,
    ) = PutAwayRowUi(key, key.toLong(), name, amount, location, useBy, useByChosen, neverExpires, needsUseBy, suggestion, thaw, offList, problem)

    private fun show(state: PutAwayUiState) {
        composeRule.setContent { SousTheme { PutAwayScreen(state = state, actions = actions) } }
    }

    private fun loaded(vararg rows: PutAwayRowUi, textRows: List<PutAwayTextRowUi> = emptyList(), hasChanges: Boolean = false) =
        PutAwayUiState(isLoaded = true, today = TODAY, rows = rows.toList(), textRows = textRows, hasChanges = hasChanges)

    private fun scrollTo(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text))
    }

    @Test
    fun `each row shows its amount, location and use-by`() {
        show(loaded(row(0, "Chicken thighs")))

        composeRule.onNodeWithText("Chicken thighs").assertIsDisplayed()
        composeRule.onNodeWithText("500").assertIsDisplayed()
        composeRule.onNodeWithText("Fridge").assertIsDisplayed()
        composeRule.onNodeWithText("Use by Fri 11 Dec").assertIsDisplayed()
        composeRule.onNodeWithText("Put away 1 item").assertIsEnabled()
    }

    @Test
    fun `a use-by in another year shows the year`() {
        show(loaded(row(0, "Stewing beef", location = Location.FREEZER, useBy = TODAY.plusDays(300))))

        composeRule.onNodeWithText("Use by Tue 5 Oct 2027").assertIsDisplayed()
    }

    @Test
    fun `a level row shows Full and a never-expiring one no use-by`() {
        show(loaded(row(0, "Paprika", amount = PutAwayAmountUi.Full, location = Location.PANTRY, useBy = null, neverExpires = true)))

        composeRule.onNodeWithText("Full · no amount needed").assertIsDisplayed()
        composeRule.onNodeWithText("Doesn’t expire").assertIsDisplayed()
    }

    @Test
    fun `plain text items are listed as won't be stored`() {
        show(loaded(row(0, "Chicken thighs"), textRows = listOf(PutAwayTextRowUi(1, "Paper towels", "2 roll"))))

        scrollTo("Paper towels")
        composeRule.onNodeWithText("WON’T BE STORED").assertIsDisplayed()
        composeRule.onNodeWithText("Paper towels").assertIsDisplayed()
    }

    @Test
    fun `only text items clear them from the list`() {
        show(loaded(textRows = listOf(PutAwayTextRowUi(1, "Paper towels", null))))

        composeRule.onNodeWithText("Clear from the list").performClick()
        assertEquals(listOf("confirm"), calls)
    }

    @Test
    fun `the freezer suggestion says why and freezes in one tap`() {
        show(loaded(row(0, "Chicken thighs", suggestion = FreezerSuggestion(TODAY.plusDays(2), curry))))

        composeRule.onNodeWithText("Needed for Sun Chicken curry, after its fridge use-by (Fri)").assertIsDisplayed()
        composeRule.onNodeWithText("Freeze instead").performClick()
        assertEquals(listOf("freeze 0"), calls)
    }

    @Test
    fun `a freezer row shows its thaw reminder`() {
        show(loaded(row(0, "Chicken thighs", location = Location.FREEZER, thaw = PutAwayThaw(TODAY.plusDays(3), "Chicken curry"))))

        composeRule.onNodeWithText("Thaw reminder Sat for Chicken curry").assertIsDisplayed()
    }

    @Test
    fun `location and amount edits go to the view model`() {
        show(loaded(row(0, "Chicken thighs")))

        composeRule.onNodeWithText("Freezer").performClick()
        composeRule.onNodeWithText("500").performTextInput("1")
        assertEquals(listOf("location 0 FREEZER", "amount 0 1500"), calls)
    }

    @Test
    fun `the use-by opens the date picker, and a chosen one can be reset`() {
        show(loaded(row(0, "Chicken thighs", useByChosen = true)))

        composeRule.onNodeWithText("Use estimate").performClick()
        assertEquals(listOf("reset 0"), calls)
        composeRule.onNodeWithText("Use by Fri 11 Dec").performClick()
        composeRule.onNodeWithText("OK").assertIsDisplayed()
    }

    @Test
    fun `a row's problem says what to do`() {
        show(
            loaded(
                row(0, "Cilantro", problem = PutAwayRowProblem.PICK_UNIT),
                row(1, "Paprika", location = Location.FREEZER, useBy = null, needsUseBy = true),
            ),
        )

        composeRule.onNodeWithText("Pick a unit for Cilantro").assertIsDisplayed()
        scrollTo("Not usually kept in the freezer: set a use-by or pick another place")
        composeRule.onNodeWithText("Set use-by").assertIsDisplayed()
    }

    @Test
    fun `an off-list row can be removed`() {
        show(loaded(row(0, "Eggs", offList = true)))

        composeRule.onNodeWithText("Not on the list").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Remove Eggs").performClick()
        assertEquals(listOf("remove 0"), calls)
    }

    @Test
    fun `add something not on the list opens the search`() {
        show(loaded(row(0, "Chicken thighs")))

        scrollTo("Add something not on the list")
        composeRule.onNodeWithText("Add something not on the list").performClick()
        assertEquals(listOf("search"), calls)
    }

    @Test
    fun `the search picks an ingredient or adds a new one`() {
        show(
            loaded(row(0, "Chicken thighs")).copy(
                searching = true,
                query = "Lemongrass",
                results = listOf(IngredientPickerRow(5, "Lemon", detail = "Produce")),
            ),
        )

        composeRule.onNodeWithText("Lemon").performClick()
        composeRule.onNodeWithText("Add “Lemongrass” as a new ingredient").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("pick 5", "new Lemongrass", "cancel search"), calls)
    }

    @Test
    fun `closing with changes asks first`() {
        show(loaded(row(0, "Chicken thighs"), hasChanges = true))

        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.onNodeWithText("Discard changes?").assertIsDisplayed()
        composeRule.onNodeWithText("Discard").performClick()
        assertEquals(listOf("close"), calls)
    }

    @Test
    fun `the Grocery tab offers the put-away undo, and drops it when left`() {
        val store = PutAwayUndoStore()
        val repository = FakePutAwayRepository(com.asmahood.sous.data.grocery.PutAwayDraft(TODAY, emptyList(), emptySet(), emptySet()))
        val viewModel = PutAwayUndoViewModel(store, repository)
        store.offer(PendingPutAway("p1", FakePutAwayRepository.receipt(), stored = 5, cleared = 2))
        var shown by mutableStateOf(true)
        composeRule.setContent {
            SousTheme {
                val host = remember { SnackbarHostState() }
                if (shown) PutAwayUndoEffect(host, viewModel)
                SnackbarHost(host)
            }
        }

        composeRule.onNodeWithText("Put away 5 items, cleared 2 from the list").assertIsDisplayed()
        shown = false
        composeRule.waitForIdle()

        assertNull(store.pending.value)
    }

    @Test
    fun `closing while saving waits for the save`() {
        show(loaded(row(0, "Chicken thighs")).copy(isSaving = true))

        composeRule.onNodeWithContentDescription("Close").performClick()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `an empty cart says so and can't confirm`() {
        show(loaded())

        composeRule.onNodeWithText("Nothing in the cart. Add what you bought that wasn’t on the list.").assertIsDisplayed()
        composeRule.onNodeWithText("Put away 0 items").assertIsNotEnabled()
    }
}
