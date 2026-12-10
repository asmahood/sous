package com.asmahood.sous.ui.plan

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.ui.theme.SousTheme
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class AddMealScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<Any>()

    private val actions = AddMealActions(
        onClose = { calls += "close" },
        onPickMain = { calls += "pickMain" },
        onAddSide = { calls += "addSide" },
        onPickerQueryChange = { calls += "query" to it },
        onDismissPicker = { calls += "dismissPicker" },
        onPick = { calls += "pick" to it },
        onRemoveSide = { calls += "removeSide" to it },
        onPortionsChange = { calls += "portions" to it },
        onSave = { calls += "save" },
        onAcceptSuggestion = { calls += "accept" },
        onPickSlots = { calls += "pickSlots" },
        onDismissPick = { calls += "dismissPick" },
        onToggleSlot = { calls += "toggle" to it },
        onAssign = { calls += "assign" },
        onNotNow = { calls += "notNow" },
        onTooLateKeep = { calls += "keep" },
        onTooLateMove = { calls += "anotherDay" },
        onTooLateOtherMarinade = { calls += "otherMarinade" },
        onDismissTooLateChoice = { calls += "back" },
        onMoveTo = { calls += "moveTo" to it },
    )

    private fun show(state: AddMealUiState) {
        composeRule.setContent { SousTheme { AddMealScreen(state, actions) } }
    }

    private val tonight = ref(0, DINNER)

    private fun form(
        main: RecipeOptionUi? = null,
        sides: List<RecipeOptionUi> = emptyList(),
        portions: Int = 2,
        picker: AddMealPickerUi? = null,
    ) = AddMealUiState.Form(tonight, TODAY, main, sides, portions, eatsHere = 2, picker = picker)

    private fun leftovers(pick: LeftoverPickUi? = null, suggestion: List<LeftoverSlotUi> = listOf(LeftoverSlotUi(ref(1, LUNCH), 1), LeftoverSlotUi(ref(1, DINNER), 2))) =
        AddMealUiState.Leftovers(
            slot = tonight,
            today = TODAY,
            mealId = 1,
            dishes = listOf("Chili", "Rice"),
            total = 4,
            suggestion = suggestion,
            suggestionUnassigned = 1,
            pick = pick,
        )

    private fun date(days: Long) = TODAY.plusDays(days).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))

    @Test
    fun `a marinade too late to marinate is warned about, with its three ways on`() {
        val main = RecipeOptionUi(1, "Pork chops", Bucket.READY)
        show(form(main = main).copy(saving = true, tooLate = TooLateUi("Teriyaki marinade", 12.0, tonight)))

        composeRule.onNodeWithText("Teriyaki marinade needs 12 h before tonight, and there isn’t time now.").assertIsDisplayed()
        composeRule.onNodeWithText("Another day").performClick()
        composeRule.onNodeWithText("Another marinade").performClick()
        composeRule.onNodeWithText("Keep it").performClick()

        assertEquals(listOf<Any>("anotherDay", "otherMarinade", "keep"), calls)
    }

    @Test
    fun `another day lists the slots to move to`() {
        val main = RecipeOptionUi(1, "Pork chops", Bucket.READY)
        show(form(main = main).copy(saving = true, moveTargets = listOf(ref(1, LUNCH))))

        composeRule.onNodeWithText("Move to").assertIsDisplayed()
        composeRule.onNodeWithText("Tomorrow · Lunch").performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        assertEquals(listOf<Any>("moveTo" to ref(1, LUNCH), "back"), calls)
    }

    @Test
    fun `an empty form asks for a main and can't be saved`() {
        show(form())

        composeRule.onNodeWithText("Today · Dinner").assertIsDisplayed()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
        composeRule.onNodeWithText("Pick a main").performClick()
        composeRule.onNodeWithText("Add a side").performClick()

        assertEquals(listOf<Any>("pickMain", "addSide"), calls)
    }

    @Test
    fun `a filled form shows the dishes, the portions left over, and saves`() {
        show(form(main = RecipeOptionUi(100, "Chili", Bucket.READY), sides = listOf(RecipeOptionUi(200, "Rice", null)), portions = 6))

        composeRule.onNodeWithText("Chili").assertIsDisplayed()
        composeRule.onNodeWithText("Ready").assertIsDisplayed()
        composeRule.onNodeWithText("2 eaten here · 4 left over").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Remove Rice").performClick()
        composeRule.onNodeWithContentDescription("More portions").performClick()
        composeRule.onNodeWithContentDescription("Fewer portions").performClick()
        composeRule.onNodeWithText("Save").assertIsEnabled().performClick()

        assertEquals(listOf<Any>("removeSide" to 200L, "portions" to 7, "portions" to 5, "save"), calls)
    }

    @Test
    fun `the picker searches recipes with their buckets`() {
        show(form(picker = AddMealPickerUi(DishRole.SIDE, "", listOf(RecipeOptionUi(200, "Rice", Bucket.READY), RecipeOptionUi(201, "Cornbread", null)))))

        composeRule.onNodeWithText("Add a side").assertIsDisplayed()
        composeRule.onNodeWithText("Ready").assertIsDisplayed()
        composeRule.onNodeWithText("Search recipes").performTextInput("corn")
        composeRule.onNodeWithText("Cornbread").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf<Any>("query" to "corn", "pick" to 201L, "dismissPicker"), calls)
    }

    @Test
    fun `leftovers offer the suggested fill`() {
        show(leftovers())

        composeRule.onNodeWithText("4 leftover portions").assertIsDisplayed()
        composeRule.onNodeWithText("Tomorrow · Lunch").assertIsDisplayed()
        composeRule.onNodeWithText("Tomorrow · Dinner").assertIsDisplayed()
        composeRule.onNodeWithText("1 portion unassigned").assertIsDisplayed()
        composeRule.onNodeWithText("Accept").performClick()
        composeRule.onNodeWithText("Pick slots").performClick()
        composeRule.onNodeWithText("Not now").performClick()

        assertEquals(listOf<Any>("accept", "pickSlots", "notNow"), calls)
    }

    @Test
    fun `with no suggestion there is nothing to accept`() {
        show(leftovers(suggestion = emptyList()))

        composeRule.onNodeWithText("Accept").assertDoesNotExist()
        composeRule.onNodeWithText("Pick slots").assertIsDisplayed()
    }

    @Test
    fun `picked slots show why disabled ones can't take the leftovers, and the portions unassigned`() {
        show(
            leftovers(
                pick = LeftoverPickUi(
                    rows = listOf(
                        LeftoverRowUi(ref(0, LUNCH), 1, false, DisabledReason.BeforeCook),
                        LeftoverRowUi(ref(1, LUNCH), 1, true, null),
                        LeftoverRowUi(ref(1, DINNER), 2, false, DisabledReason.Taken(listOf("Roast chicken"))),
                        LeftoverRowUi(ref(2, LUNCH), 1, false, DisabledReason.PastUseBy(TODAY.plusDays(1))),
                        LeftoverRowUi(ref(2, DINNER), 2, false, DisabledReason.Skipped),
                        LeftoverRowUi(ref(3, LUNCH), 2, false, DisabledReason.NotEnough),
                    ),
                    unassigned = 3,
                ),
            ),
        )

        composeRule.onNodeWithText("Before the cook").assertIsDisplayed()
        composeRule.onNodeWithText("Taken · Roast chicken").assertIsDisplayed()
        composeRule.onNodeWithText("Past use-by (good until ${date(1)})").assertIsDisplayed()
        composeRule.onNodeWithText("Skipped").assertIsDisplayed()
        composeRule.onNodeWithText("Needs 2 portions; not enough left").assertIsDisplayed()
        composeRule.onNodeWithText("3 of 4 portions unassigned").assertIsDisplayed()

        composeRule.onNodeWithText("Taken · Roast chicken").performClick()
        composeRule.onNodeWithText("Tomorrow · Lunch").performClick()
        composeRule.onNodeWithText("Assign").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf<Any>("toggle" to ref(1, LUNCH), "assign", "dismissPick"), calls)
    }

    @Test
    fun `all assigned is said so, and nothing ticked can't be assigned`() {
        show(leftovers(pick = LeftoverPickUi(listOf(LeftoverRowUi(ref(1, LUNCH), 1, false, null)), unassigned = 0)))

        composeRule.onNodeWithText("All leftovers assigned").assertIsDisplayed()
        composeRule.onNodeWithText("Assign").assertIsNotEnabled()
        composeRule.onNodeWithText("Tomorrow · Lunch").assertIsDisplayed()
    }
}
