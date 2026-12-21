package com.asmahood.sous.ui.history

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
@Config(qualifiers = "en-rGB-w411dp-h2000dp")
class HistoryScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val calls = mutableListOf<String>()

    private val dinner = HistoryEntryView(
        mealId = 2,
        date = LocalDate.of(2026, 12, 7),
        mealType = MealType.DINNER,
        portions = 4,
        dishes = listOf(
            HistoryDishView(21, 1, "Roast chicken", DishRole.MAIN, Rating.UP),
            HistoryDishView(22, 2, "Garlic rice", DishRole.SIDE, null),
            HistoryDishView(23, 3, "Cajun rub", DishRole.SEASONING, null),
        ),
    )

    /** Off the plan, and its recipe deleted since. */
    private val oldChili = HistoryEntryView(
        mealId = 1,
        date = LocalDate.of(2026, 11, 2),
        mealType = null,
        portions = 1,
        dishes = listOf(HistoryDishView(11, null, "Old chili", DishRole.MAIN, null)),
    )

    private val options = HistoryFilterOptions(
        recipes = listOf(HistoryOption(1, "Roast chicken"), HistoryOption(2, "Garlic rice")),
        proteins = listOf(Protein.CHICKEN),
    )

    private fun loaded(
        entries: List<HistoryEntryView> = listOf(dinner, oldChili),
        filters: HistoryFilters = HistoryFilters(),
        totalCooks: Int = 2,
    ) = HistoryUiState.Loaded(entries, totalCooks, filters, options)

    private var state by mutableStateOf<HistoryUiState>(HistoryUiState.Loading)
    private var dialog by mutableStateOf<DeleteDialog?>(null)

    private fun show(initial: HistoryUiState) {
        state = initial
        composeRule.setContent {
            SousTheme {
                HistoryScreen(
                    state = state,
                    onBack = { calls += "back" },
                    onFiltersChange = { calls += "filters($it)" },
                    onRate = { mealId, dishId, rating -> calls += "rate($mealId, $dishId, $rating)" },
                    onEntryAction = { calls += "action($it)" },
                    deleteDialog = dialog,
                    onConfirmDelete = { calls += "delete(restore=$it)" },
                    onDismissDelete = { calls += "dismiss" },
                )
            }
        }
    }

    @Test
    fun `a side's glaze shows under the side, the main's rub under the main`() {
        val glazed = dinner.copy(dishes = dinner.dishes + HistoryDishView(24, 4, "Honey glaze", DishRole.SEASONING, null, baseDishId = 22))
        show(loaded(entries = listOf(glazed)))

        val rub = composeRule.onNodeWithText("With Cajun rub").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        val rice = composeRule.onNodeWithText("Garlic rice").fetchSemanticsNode().boundsInRoot.top
        val glaze = composeRule.onNodeWithText("With Honey glaze").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        assert(rub < rice && rice < glaze)
    }

    private fun inMenu(text: String) = composeRule.onNode(hasText(text) and hasAnyAncestor(isPopup()))

    @Test
    fun `each cook shows its date, meal and portions, its main before its sides, and its seasonings`() {
        show(loaded())

        composeRule.onNodeWithText("Mon 7 Dec 2026 · Dinner · 4 portions").assertIsDisplayed()
        composeRule.onNodeWithText("Roast chicken").assertIsDisplayed()
        composeRule.onNodeWithText("Garlic rice").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.history_side)).assertIsDisplayed()
        composeRule.onNodeWithText("With Cajun rub").assertIsDisplayed()
        composeRule.onNodeWithText("Mon 2 Nov 2026 · 1 portion").assertIsDisplayed()
        composeRule.onNodeWithText("Old chili").assertIsDisplayed()
        val chicken = composeRule.onNodeWithText("Roast chicken").fetchSemanticsNode().boundsInRoot.top
        val rice = composeRule.onNodeWithText("Garlic rice").fetchSemanticsNode().boundsInRoot.top
        assert(chicken < rice)
        // Rated dishes show their rating; unrated ones offer Rate. The rub has no rating button.
        composeRule.onNodeWithTag(rateButtonTag(21)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.rating_up)).assertIsDisplayed()
        composeRule.onNodeWithTag(rateButtonTag(23)).assertDoesNotExist()
    }

    @Test
    fun `a cook says which substitutes it used`() {
        show(loaded(entries = listOf(dinner.copy(substitutions = listOf(UsedSubstituteView("onion", "shallot"), UsedSubstituteView("milk + lemon juice", "buttermilk"))))))
        composeRule.onNodeWithText("Used onion for shallot").assertIsDisplayed()
        composeRule.onNodeWithText("Used milk + lemon juice for buttermilk").assertIsDisplayed()
    }

    @Test
    fun `rating an unrated dish, changing a rating and clearing it`() {
        show(loaded())

        composeRule.onNodeWithTag(rateButtonTag(22)).performClick()
        inMenu(string(R.string.history_clear_rating)).assertDoesNotExist()
        inMenu(string(R.string.rating_meh)).performClick()

        composeRule.onNodeWithTag(rateButtonTag(21)).performClick()
        inMenu(string(R.string.rating_down)).performClick()

        composeRule.onNodeWithTag(rateButtonTag(21)).performClick()
        inMenu(string(R.string.history_clear_rating)).performClick()

        assertEquals(listOf("rate(2, 22, MEH)", "rate(2, 21, DOWN)", "rate(2, 21, null)"), calls)
    }

    @Test
    fun `the entry menu opens each dish's recipe that still exists`() {
        show(loaded())

        composeRule.onNodeWithTag(historyEntryTag(2)).assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription(string(R.string.history_entry_more))[0].performClick()
        inMenu(string(R.string.history_open_recipe, "Cajun rub")).assertIsDisplayed()
        inMenu(string(R.string.history_open_recipe, "Garlic rice")).performClick()

        assertEquals(listOf("action(${HistoryEntryAction.OpenRecipe(2, "Garlic rice")})"), calls)
    }

    @Test
    fun `every entry's menu offers Delete, even when its recipe is gone`() {
        show(loaded())

        // Old chili's recipe is gone: Delete is all its menu has.
        composeRule.onAllNodesWithContentDescription(string(R.string.history_entry_more))[1].performClick()
        inMenu(string(R.string.history_open_recipe, "Old chili")).assertDoesNotExist()
        inMenu(string(R.string.action_delete)).performClick()

        assertEquals(listOf("action(${HistoryEntryAction.Delete(1)})"), calls)
    }

    @Test
    fun `a recent cook's confirmation offers to restore the inventory, ticked`() {
        dialog = DeleteDialog(mealId = 2, canRestore = true)
        show(loaded())

        composeRule.onNodeWithText(string(R.string.history_delete_title)).assertIsDisplayed()
        composeRule.onNodeWithTag(RESTORE_CHECKBOX_TAG).assertIsOn()
        composeRule.onNodeWithText(string(R.string.history_delete_inventory_stays)).assertDoesNotExist()
        deleteButton().performClick()

        composeRule.onNodeWithTag(RESTORE_CHECKBOX_TAG).performClick()
        composeRule.onNodeWithTag(RESTORE_CHECKBOX_TAG).assertIsOff()
        deleteButton().performClick()

        assertEquals(listOf("delete(restore=true)", "delete(restore=false)"), calls)
    }

    @Test
    fun `an older cook's confirmation says the inventory stays`() {
        dialog = DeleteDialog(mealId = 1, canRestore = false)
        show(loaded())

        composeRule.onNodeWithTag(RESTORE_CHECKBOX_TAG).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.history_delete_inventory_stays)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.history_delete_expired)).assertDoesNotExist()

        dialog = DeleteDialog(mealId = 1, canRestore = false, expired = true)
        composeRule.onNodeWithText(string(R.string.history_delete_expired)).assertIsDisplayed()
        deleteButton().performClick()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        assertEquals(listOf("delete(restore=false)", "dismiss"), calls)
    }

    private fun deleteButton() = composeRule.onNode(
        hasText(string(R.string.action_delete)) and hasClickAction() and hasAnyAncestor(hasTestTag(DELETE_DIALOG_TAG)),
    )

    @Test
    fun `a filter chip opens its sheet, whose choices change the filters`() {
        show(loaded())

        composeRule.onNodeWithTag(historyFilterChipTag(HistoryFilterField.CUISINE)).assertDoesNotExist()
        composeRule.onNodeWithTag(historyFilterChipTag(HistoryFilterField.RECIPE)).performClick()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.history_filter_count, 2, 2)).assertIsDisplayed()
        // The sheet's chip, not the dish of the same name in the list.
        composeRule.onNode(hasText("Garlic rice") and hasClickAction()).performClick()

        assertEquals(listOf("filters(${HistoryFilters(recipeIds = setOf(2))})"), calls)
    }

    @Test
    fun `a set filter shows on its chip, with Clear all`() {
        show(loaded(entries = listOf(dinner), filters = HistoryFilters(recipeIds = setOf(1))))

        composeRule.onNodeWithTag(historyFilterChipTag(HistoryFilterField.RECIPE)).assert(hasText("Roast chicken"))
        composeRule.onNodeWithText(string(R.string.recipes_filter_clear_all)).performClick()

        assertEquals(listOf("filters(${HistoryFilters()})"), calls)
    }

    @Test
    fun `filters that match nothing offer to clear them`() {
        show(loaded(entries = emptyList(), filters = HistoryFilters(proteins = setOf(Protein.CHICKEN))))

        composeRule.onNodeWithText(string(R.string.history_no_matches)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.history_clear_filters)).performClick()

        assertEquals(listOf("filters(${HistoryFilters()})"), calls)
    }

    @Test
    fun `nothing cooked yet says so, without filters`() {
        show(loaded(entries = emptyList(), totalCooks = 0))

        composeRule.onNodeWithText(string(R.string.history_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithTag(historyFilterChipTag(HistoryFilterField.RECIPE)).assertDoesNotExist()
    }

    @Test
    fun `back goes back`() {
        show(HistoryUiState.Loading)

        composeRule.onNodeWithText(string(R.string.history_title)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        assertEquals(listOf("back"), calls)
    }
}
