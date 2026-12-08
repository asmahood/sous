package com.asmahood.sous.ui.cook

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB")
class MarkCookedScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val calls = mutableListOf<String>()

    private val actions = MarkCookedActions(
        onClose = { calls += "close" },
        onCookedChange = { calls += "cooked $it" },
        onEatenChange = { calls += "eaten $it" },
        onLeftoversChange = { calls += "leftovers $it" },
        onToFreezerChange = { calls += "freezer $it" },
        onEditAmount = { calls += "edit $it" },
        onAmountChange = { id, amount -> calls += "amount $id $amount" },
        onResetAmount = { calls += "reset $it" },
        onDismissEdit = { calls += "dismiss edit" },
        onOptionalUsedChange = { id, used -> calls += "optional $id $used" },
        onStapleLevelChange = { id, level -> calls += "staple $id $level" },
        onConfirm = { calls += "confirm" },
        onUseOtherSlot = { calls += "other slot" },
        onDismissDialog = { calls += "dismiss dialog" },
    )

    private val chicken = DeductLineView(
        lineId = 1,
        name = "Chicken",
        text = "800 g chicken",
        amount = "800 g",
        edited = false,
        allocations = listOf(
            AllocationView("600 g", Location.FRIDGE, null, AllocationSourceView.Free, opens = false),
            AllocationView("200 g", Location.FRIDGE, null, AllocationSourceView.Expired, opens = false),
            AllocationView("100 g", Location.FREEZER, null, AllocationSourceView.OtherMeal(LocalDate.of(2026, 12, 11), MealType.DINNER), opens = true),
        ),
        short = null,
    )

    private val tomato = DeductLineView(2, "Tomato", "4 tomatoes", "4", edited = true, allocations = emptyList(), short = "4")

    private val state = MarkCookedUiState.Loaded(
        title = "Stew",
        mealType = MealType.DINNER,
        planned = false,
        portions = PortionsView(cooked = 4, eaten = 2, leftovers = 2, toFreezer = 1, showLeftovers = true),
        lines = listOf(chicken, tomato),
        optional = listOf(OptionalLineView(DeductLineView(3, "Sour cream", "100 ml sour cream (optional)", "100 ml", false, emptyList(), null), used = false)),
        staples = listOf(StapleView(13, "Salt", Level.FULL, chosen = Level.OUT)),
        notDeducted = listOf(NotDeductedView("pepper, to taste", toTaste = true)),
    )

    private fun show(state: MarkCookedUiState) = composeRule.setContent {
        SousTheme { MarkCookedScreen(state = state, actions = actions) }
    }

    private fun scrollTo(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = true))
    }

    @Test
    fun `shows portions, the slot and the fridge and freezer split`() {
        show(state)
        composeRule.onNodeWithText("Stew").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_slot_dinner)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_portions_split, 1, 1)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.cook_portions_more, string(R.string.cook_portions_eaten))).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.cook_portions_fewer, string(R.string.cook_portions_cooked))).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.cook_portions_more, string(R.string.cook_portions_to_freezer))).performClick()
        assertEquals(listOf("eaten 3", "cooked 3", "freezer 2"), calls)
    }

    @Test
    fun `a rub on its own has no eaten or leftovers`() {
        show(state.copy(mealType = null, portions = PortionsView(1, 1, 0, 0, showLeftovers = false)))
        composeRule.onNodeWithText(string(R.string.cook_made_ahead)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_portions_eaten)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.cook_portions_leftovers)).assertDoesNotExist()
    }

    @Test
    fun `lines show where they come from, with flags and shortfalls, and open the editor`() {
        show(state)
        scrollTo("800 g chicken")
        composeRule.onNodeWithText(string(R.string.cook_line_amount, "800 g")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_allocation_expired)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_allocation_other_meal, "Fri", "dinner")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_allocation_frozen)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_allocation_opens)).assertIsDisplayed()
        scrollTo("4 tomatoes")
        composeRule.onNodeWithText(string(R.string.cook_short, "4")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_none_in_stock)).assertIsDisplayed()
        composeRule.onNodeWithText("800 g chicken").performClick()
        assertEquals(listOf("edit 1"), calls)
    }

    @Test
    fun `the edit dialog saves a number and resets`() {
        show(state.copy(editing = EditAmountView(1, "Chicken", "800 g chicken", "g", 800.0, 800.0, "800 g")))
        composeRule.onNodeWithText(string(R.string.cook_edit_recipe, "800 g")).assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("650.5")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_edit_reset)).performClick()
        assertEquals(listOf("amount 1 650.5", "reset 1"), calls)
    }

    @Test
    fun `the edit dialog won't save what isn't a number`() {
        show(state.copy(editing = EditAmountView(1, "Chicken", "800 g chicken", "g", 800.0, 800.0, "800 g")))
        composeRule.onNode(hasSetTextAction()).performTextReplacement("lots")
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `optional lines toggle and staples set a level`() {
        show(state)
        scrollTo("100 ml sour cream")
        val used = string(R.string.cook_optional_used)
        composeRule.onNodeWithContentDescription("$used: Sour cream").assertIsOff().performClick()
        scrollTo(string(R.string.cook_staples_hint))
        scrollTo("Salt")
        composeRule.onNodeWithText(string(R.string.cook_staple_now, string(R.string.level_full))).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.level_out)).assertIsSelected().performClick()
        composeRule.onNodeWithText(string(R.string.level_low)).performClick()
        assertEquals(listOf("optional 3 true", "staple 13 null", "staple 13 LOW"), calls)
    }

    @Test
    fun `confirm saves`() {
        show(state)
        composeRule.onNodeWithText(string(R.string.cook_confirm)).performClick()
        assertEquals(listOf("confirm"), calls)
    }

    @Test
    fun `confirm is off while saving`() {
        show(state.copy(saving = true))
        composeRule.onNodeWithText(string(R.string.cook_confirm)).assertIsNotEnabled()
    }

    @Test
    fun `a taken slot offers the other`() {
        show(state.copy(dialog = CookDialog.SlotTaken(MealType.DINNER, MealType.LUNCH)))
        composeRule.onNodeWithText(string(R.string.cook_slot_taken_title, "dinner")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_slot_taken_confirm, "lunch")).performClick()
        assertEquals(listOf("other slot"), calls)
    }

    @Test
    fun `already cooked says so and OK dismisses`() {
        show(state.copy(dialog = CookDialog.AlreadyCooked))
        composeRule.onNodeWithText(string(R.string.cook_already_cooked)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_ok)).performClick()
        assertEquals(listOf("dismiss dialog"), calls)
    }

    @Test
    fun `close closes`() {
        show(MarkCookedUiState.Loading)
        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()
        assertEquals(listOf("close"), calls)
    }
}
