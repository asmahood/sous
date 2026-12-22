package com.asmahood.sous.ui.cook

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.recipes.LineStatusView
import com.asmahood.sous.ui.recipes.SubstituteChoices
import com.asmahood.sous.ui.recipes.SubstituteOptionView
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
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
        onMadeAheadLevelChange = { id, level -> calls += "made-ahead $id $level" },
        onConfirm = { calls += "confirm" },
        onUseOtherSlot = { calls += "other slot" },
        onDismissDialog = { calls += "dismiss dialog" },
        onOpenSwitch = { calls += "switch $it" },
        onDismissSwitch = { calls += "dismiss switch" },
        onSwitchSubstitute = { id, substitutionId -> calls += "substitute $id $substitutionId" },
        onNoteChange = { calls += "note $it" },
    )

    private val friday = ReservedMealView(mealId = 9, date = LocalDate.of(2026, 12, 11), daysAway = 3, mealType = MealType.DINNER, name = "Tray bake")

    private val chicken = DeductLineView(
        lineId = 1,
        name = "Chicken",
        text = "800 g chicken",
        amount = "800 g",
        edited = false,
        allocations = listOf(
            AllocationView("600 g", Location.FRIDGE, null, AllocationSourceView.Free, opens = false),
            AllocationView("200 g", Location.FRIDGE, null, AllocationSourceView.Expired, opens = false),
            AllocationView("100 g", Location.FREEZER, null, AllocationSourceView.OtherMeal(friday), opens = true),
        ),
        short = null,
        reserved = listOf(ReservedUseView(friday, "100 g")),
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

    private fun show(state: MarkCookedUiState, note: String = "") = composeRule.setContent {
        SousTheme { MarkCookedScreen(state = state, actions = actions, note = note) }
    }

    @Test
    fun `the note for next time says which recipe it's saved to, and passes on what's typed`() {
        show(state.copy(noteRecipe = "Stew"))

        scrollTo("Saved to the cook notes for Stew")
        composeRule.onNodeWithText(context.getString(R.string.cook_note_label)).assertIsDisplayed()
        composeRule.onNodeWithTag(COOK_NOTE_TAG).performTextInput("Less salt")

        assertEquals(listOf("note Less salt"), calls)
    }

    private fun scrollTo(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = true))
    }

    private val onion = SubstituteOptionView(301, "onion", "150 g onion", "Cook it a little longer")
    private val leek = SubstituteOptionView(302, "leek", "150 g leek", null)
    private val shallotChoices = SubstituteChoices("shallot", LineStatusView.Missing, listOf(onion, leek), originalChosen = false)
    private val byOnion = DeductLineView(
        6, "Onion", "150 g shallot", "150 g", false, emptyList(), null,
        ingredientId = 16, substituteFor = "shallot", substituteNote = "Cook it a little longer",
    )

    @Test
    fun `a line a substitute covers says so, and Switch opens the sheet to choose another`() {
        show(state.copy(lines = listOf(byOnion), substitutes = mapOf(6L to shallotChoices)))
        val row = string(R.string.cook_substitute_amount, string(R.string.cook_substitute_for, "Onion", "shallot"), "150 g")
        assertEquals("Onion for shallot · 150 g", row)
        scrollTo(row)
        composeRule.onNodeWithText(row).assertIsDisplayed()
        composeRule.onNodeWithText("Cook it a little longer").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_switch)).performClick()
        assertEquals(listOf("switch 6"), calls)
    }

    @Test
    fun `the open sheet lists the substitutes and the original, and choosing one switches`() {
        show(state.copy(lines = listOf(byOnion), substitutes = mapOf(6L to shallotChoices), switching = 6))
        composeRule.onNodeWithText(string(R.string.recipe_substitute_sheet_title, "shallot")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_original, "shallot")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_status_substitute, "leek")).performClick()
        composeRule.waitForIdle()
        assertEquals("substitute 6 302", calls.first())
    }

    @Test
    fun `a line on the original by choice offers the substitute in stock`() {
        val shallot = DeductLineView(6, "Shallot", "150 g shallot", "150 g", false, emptyList(), "150 g", ingredientId = 15)
        show(state.copy(lines = listOf(shallot), substitutes = mapOf(6L to shallotChoices.copy(originalChosen = true))))
        val available = string(R.string.recipe_substitute_available, "onion")
        scrollTo(available)
        composeRule.onNodeWithText(available).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_switch)).performClick()
        assertEquals(listOf("switch 6"), calls)
    }

    @Test
    fun `a substitute with no amount to deduct is named among the lines not deducted`() {
        show(
            state.copy(
                notDeducted = listOf(NotDeductedView("shallot, to taste", toTaste = true, lineId = 6, substitute = "Onion", substituteFor = "shallot")),
                substitutes = mapOf(6L to shallotChoices),
            ),
        )
        val row = "Onion for shallot · to taste"
        scrollTo(row)
        composeRule.onNodeWithText(row).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_switch)).performClick()
        assertEquals(listOf("switch 6"), calls)
    }

    @Test
    fun `a line covered by a two-part substitute shows a row per part`() {
        fun part(ingredientId: Long, name: String, amount: String) =
            DeductLineView(4, name, "1 cup buttermilk", amount, false, emptyList(), null, ingredientId = ingredientId)
        show(
            state.copy(
                lines = listOf(part(20, "Milk", "225 ml"), part(21, "Lemon juice", "15 ml")),
                optional = listOf(
                    OptionalLineView(part(22, "Yoghurt", "100 ml").copy(lineId = 5), used = false),
                    OptionalLineView(part(23, "Water", "20 ml").copy(lineId = 5), used = false),
                ),
            ),
        )
        scrollTo("225 ml")
        composeRule.onNodeWithText(string(R.string.cook_line_amount, "225 ml")).assertIsDisplayed()
        scrollTo("15 ml")
        composeRule.onNodeWithText(string(R.string.cook_line_amount, "15 ml")).assertIsDisplayed()
        for (amount in listOf("100 ml", "20 ml")) {
            val wouldUse = string(R.string.cook_optional_would_use, amount)
            scrollTo(wouldUse)
            composeRule.onNodeWithText(wouldUse).assertIsDisplayed()
        }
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
    fun `a snack made is worded for servings, says where the rest go, and confirms as made`() {
        show(
            state.copy(
                title = "Protein balls",
                mealType = null,
                portions = PortionsView(cooked = 12, eaten = 1, leftovers = 11, toFreezer = 0, showLeftovers = true),
                madeKeepDays = 4,
            ),
        )
        composeRule.onNodeWithText(string(R.string.cook_title_made)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_servings_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.cook_made_hint, 4, 4)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_servings_made)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_servings_left)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_title)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.cook_confirm_made)).performClick()
        assertEquals(listOf("confirm"), calls)
    }

    @Test
    fun `lines show where they come from, with flags and shortfalls, and open the editor`() {
        show(state)
        scrollTo("800 g chicken")
        composeRule.onNodeWithText(string(R.string.cook_line_amount, "800 g")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_allocation_expired)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_allocation_reserved)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_allocation_frozen)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_allocation_opens)).assertIsDisplayed()
        scrollTo("4 tomatoes")
        composeRule.onNodeWithText(string(R.string.cook_short, "4")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_none_in_stock)).assertIsDisplayed()
        composeRule.onNodeWithText("800 g chicken").performClick()
        assertEquals(listOf("edit 1"), calls)
    }

    @Test
    fun `a line taking another meal's stock names it, and the summary says it will be short`() {
        show(state)
        val meal = string(R.string.cook_reserved_meal_near, "Friday", "Tray bake")
        scrollTo(string(R.string.cook_reserved_summary_one, meal))
        composeRule.onNodeWithText(string(R.string.cook_reserved_summary_one, meal)).assertIsDisplayed()
        scrollTo("800 g chicken")
        composeRule.onNodeWithText(string(R.string.cook_line_reserved, "chicken", meal, "100 g")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_confirm)).assertIsEnabled().performClick()
        assertEquals(listOf("confirm"), calls)
    }

    @Test
    fun `several meals are counted, and meals out of the week or without dishes read by date or type`() {
        val later = friday.copy(mealId = 10, date = LocalDate.of(2026, 12, 21), daysAway = 13)
        val unnamed = friday.copy(mealId = 11, date = LocalDate.of(2026, 12, 9), daysAway = 1, name = null)
        val line = chicken.copy(reserved = listOf(ReservedUseView(later, "50 g"), ReservedUseView(unnamed, "50 g")))
        show(state.copy(lines = listOf(line)))
        scrollTo(string(R.string.cook_reserved_summary_many, 2))
        composeRule.onNodeWithText(string(R.string.cook_reserved_summary_many, 2)).assertIsDisplayed()
        scrollTo("800 g chicken")
        val laterText = string(R.string.cook_reserved_meal_far, "Tray bake", "Mon 21 Dec")
        composeRule.onNodeWithText(string(R.string.cook_line_reserved, "chicken", laterText, "50 g")).assertIsDisplayed()
        val unnamedText = string(R.string.cook_reserved_meal_near, string(R.string.cook_reserved_day_tomorrow), "dinner")
        composeRule.onNodeWithText(string(R.string.cook_line_reserved, "chicken", unnamedText, "50 g")).assertIsDisplayed()
    }

    @Test
    fun `no summary when nothing reserved is taken`() {
        show(state.copy(lines = listOf(chicken.copy(reserved = emptyList()), tomato)))
        composeRule.onNodeWithText(string(R.string.cook_reserved_summary_one, string(R.string.cook_reserved_meal_near, "Friday", "Tray bake")))
            .assertDoesNotExist()
    }

    @Test
    fun `ingredient names are lower-cased mid-sentence unless they start with an acronym`() {
        assertEquals("chicken thighs", sentenceName("Chicken thighs"))
        assertEquals("BBQ sauce", sentenceName("BBQ sauce"))
        assertEquals("x", sentenceName("X"))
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
        scrollTo(string(R.string.cook_staple_now, string(R.string.level_full)))
        composeRule.onNodeWithText(string(R.string.cook_staple_now, string(R.string.level_full))).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.level_out)).assertIsSelected().performClick()
        composeRule.onNodeWithText(string(R.string.level_low)).performClick()
        assertEquals(listOf("optional 3 true", "staple 13 null", "staple 13 LOW"), calls)
    }

    @Test
    fun `a made-ahead batch shows its level and the default Out, and its chips work like a staple's`() {
        show(state.copy(staples = emptyList(), madeAhead = listOf(MadeAheadView(40, "Lemon marinade", Level.FULL, chosen = Level.OUT))))
        scrollTo(string(R.string.cook_made_ahead_hint))
        composeRule.onNodeWithText(string(R.string.cook_section_made_ahead)).assertIsDisplayed()
        scrollTo(string(R.string.cook_made_ahead_now, string(R.string.level_full)))
        composeRule.onNodeWithText("Lemon marinade").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_made_ahead_now, string(R.string.level_full))).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.level_out)).assertIsSelected().performClick()
        composeRule.onNodeWithText(string(R.string.level_low)).assertIsNotSelected().performClick()
        assertEquals(listOf("made-ahead 40 null", "made-ahead 40 LOW"), calls)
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
