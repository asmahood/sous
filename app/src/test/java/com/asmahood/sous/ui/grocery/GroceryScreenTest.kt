package com.asmahood.sous.ui.grocery

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class GroceryScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val ticked = mutableListOf<String>()
    private val unticked = mutableListOf<String>()
    private val removed = mutableListOf<String>()
    private val toggled = mutableListOf<String>()
    private val bought = mutableListOf<Triple<String, Double, String?>>()
    private val buyOriginal = mutableListOf<Triple<Long, Long, Boolean>>()
    private var putAways = 0

    private fun row(
        key: String,
        name: String,
        amount: String? = null,
        state: GroceryRowState? = null,
        meals: List<GroceryMealLine> = emptyList(),
        inCart: Boolean = false,
        bought: String? = null,
        expanded: Boolean = false,
        notes: List<String> = emptyList(),
        recipes: List<String> = emptyList(),
        unitChoices: List<String?>? = listOf("g", "kg"),
        covered: List<GroceryCoveredLine> = emptyList(),
    ) = GroceryRow(
        key = key, target = GroceryTarget.Ingredient(key.removePrefix("i:").toLongOrNull() ?: 0), name = name, amount = amount,
        state = state, meals = meals, notes = notes, recipes = recipes, inCart = inCart, bought = bought, expanded = expanded,
        removal = GroceryRemoval.DISMISS, unitChoices = unitChoices, defaultUnit = unitChoices?.firstOrNull(), covered = covered,
    )

    private val meals = listOf(
        GroceryMealLine(7, TODAY.plusDays(2), MealType.DINNER, "Tray bake", "600 g"),
        GroceryMealLine(8, TODAY.plusDays(3), MealType.DINNER, "Curry", "400 g"),
        GroceryMealLine(9, TODAY.plusDays(5), MealType.LUNCH, "Wraps", null),
    )

    private fun show(state: GroceryUiState, putAway: Boolean = false) {
        composeRule.setContent {
            SousTheme {
                GroceryContent(
                    state = state,
                    onTick = { ticked += it.key },
                    onUntick = { unticked += it.key },
                    onSetAmountBought = { r, a, u -> bought += Triple(r.key, a, u) },
                    onRemove = { removed += it.key },
                    onToggleMeals = { toggled += it },
                    onSetBuyOriginal = { meal, ingredient, buy -> buyOriginal += Triple(meal, ingredient, buy) },
                    onPutAway = if (putAway) ({ putAways++ }) else null,
                )
            }
        }
    }

    private fun loaded(sections: List<GrocerySection> = emptyList(), inCart: List<GroceryRow> = emptyList()) =
        GroceryUiState(isLoaded = true, today = TODAY, sections = sections, inCart = inCart)

    @Test
    fun `empty list says there is nothing to buy`() {
        show(loaded())
        composeRule.onNodeWithText("Nothing to buy").assertIsDisplayed()
    }

    @Test
    fun `rows show their section, amount, state and meals`() {
        show(
            loaded(
                sections = listOf(
                    GrocerySection("c:4", "Meat", listOf(row("i:1", "Chicken thighs", "1 kg", meals = meals))),
                    GrocerySection("c:5", "Spices", listOf(row("i:2", "Paprika", state = GroceryRowState.Staple(Level.LOW)))),
                    GrocerySection("c:6", "Dairy", listOf(row("i:3", "Eggs", "4 eggs", state = GroceryRowState.KeepStocked("2", "6")))),
                    GrocerySection("c:none", null, listOf(row("t:1", "Foil", notes = listOf("wide"), recipes = listOf("Chili")))),
                ),
            ),
        )
        composeRule.onNode(hasText("Meat") and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText("1 kg").assertIsDisplayed()
        composeRule.onNodeWithText("Fri Tray bake, Sat Curry +1 more").assertIsDisplayed()
        composeRule.onNodeWithText("Paprika — low").assertIsDisplayed()
        composeRule.onNodeWithText("Eggs — 2 left, keep 6").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Other") and isHeading())
        composeRule.onNode(hasText("Other") and isHeading()).assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("wide · for Chili"))
    }

    @Test
    fun `tapping the meals toggles them and expanded rows list every meal`() {
        show(loaded(sections = listOf(GrocerySection("c:4", "Meat", listOf(row("i:1", "Chicken thighs", meals = meals, expanded = true))))))
        composeRule.onNodeWithText("Fri 11 Dec · Dinner · Tray bake — 600 g").assertIsDisplayed()
        composeRule.onNodeWithText("Mon 14 Dec · Lunch · Wraps").assertExists()
        composeRule.onNodeWithText("Fri 11 Dec · Dinner · Tray bake — 600 g").performClick()
        assertEquals(listOf("i:1"), toggled)
    }

    @Test
    fun `expanded meal lines offer the substitute back, or the original for a meal it covers`() {
        val lines = listOf(GroceryMealLine(7, TODAY.plusDays(2), MealType.DINNER, "Tray bake", "50 g", instead = "onion"))
        val covered = listOf(GroceryCoveredLine(8, TODAY.plusDays(3), MealType.DINNER, "Curry", "onion"))
        show(loaded(sections = listOf(GrocerySection("c:4", "Veg", listOf(row("i:4", "Shallot", meals = lines, expanded = true, covered = covered))))))

        composeRule.onNodeWithText("Fri 11 Dec · Dinner · Tray bake — 50 g (instead of onion)").assertIsDisplayed()
        composeRule.onNodeWithText("Sat 12 Dec · Dinner · Curry: using onion").assertIsDisplayed()
        composeRule.onNodeWithText("Use onion").performClick()
        composeRule.onNodeWithText("Buy instead").performClick()

        assertEquals(listOf(Triple(7L, 4L, false), Triple(8L, 4L, true)), buyOriginal)
    }

    @Test
    fun `a row a substitute covers for every meal says so collapsed`() {
        val covered = listOf(GroceryCoveredLine(8, TODAY.plusDays(3), MealType.DINNER, "Curry", "onion"))
        show(loaded(sections = listOf(GrocerySection("c:4", "Veg", listOf(row("i:4", "Shallot", state = GroceryRowState.KeepStocked("1", "4"), covered = covered))))))

        composeRule.onNodeWithText("Sat Curry: using onion").assertIsDisplayed()
    }

    @Test
    fun `tapping a row ticks it, tapping an in-cart row unticks it`() {
        show(
            loaded(
                sections = listOf(GrocerySection("c:4", "Meat", listOf(row("i:1", "Chicken thighs")))),
                inCart = listOf(row("i:2", "Paprika", inCart = true)),
            ),
            putAway = true,
        )
        composeRule.onNodeWithText("Chicken thighs").performClick()
        composeRule.onNodeWithText("Paprika").performClick()
        assertEquals(listOf("i:1"), ticked)
        assertEquals(listOf("i:2"), unticked)
        composeRule.onNode(hasText("In cart (1)") and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText("Put away").performClick()
        assertEquals(1, putAways)
    }

    @Test
    fun `put away is a stub until wired`() {
        show(loaded(inCart = listOf(row("i:2", "Paprika", inCart = true))))
        composeRule.onNodeWithText("Put away").performClick()
        composeRule.onNodeWithText("Coming soon").assertIsDisplayed()
    }

    @Test
    fun `in-cart rows enter the amount bought`() {
        show(loaded(inCart = listOf(row("i:2", "Chicken thighs", inCart = true))))
        composeRule.onNodeWithText("Add amount").performClick()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction() and hasText("Amount")).performTextInput("1.2")
        composeRule.onNodeWithText("Save").assertIsEnabled().performClick()
        assertEquals(listOf(Triple("i:2", 1.2, "g")), bought)
    }

    @Test
    fun `an entered amount shows on the in-cart row`() {
        show(loaded(inCart = listOf(row("i:2", "Chicken thighs", inCart = true, bought = "1.2 kg"))))
        composeRule.onNodeWithText("Bought 1.2 kg").assertIsDisplayed()
    }

    @Test
    fun `long-pressing a row to buy ticks it with an amount`() {
        show(loaded(sections = listOf(GrocerySection("c:none", null, listOf(row("t:1", "Paper towels", unitChoices = null))))))
        composeRule.onNodeWithText("Paper towels").performTouchInput { longClick() }
        composeRule.onNode(hasSetTextAction() and hasText("Amount")).performTextInput("2")
        composeRule.onNode(hasSetTextAction() and hasText("Unit")).performTextInput("rolls")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(listOf(Triple("t:1", 2.0, "rolls")), bought)
        assertEquals(emptyList<String>(), ticked)
    }

    @Test
    fun `the row menu removes it`() {
        show(loaded(sections = listOf(GrocerySection("c:4", "Meat", listOf(row("i:1", "Chicken thighs"))))))
        composeRule.onNodeWithContentDescription("More options for Chicken thighs").performClick()
        composeRule.onNodeWithText("Remove").performClick()
        assertEquals(listOf("i:1"), removed)
    }

    @Test
    fun `add item and reorder are stubs`() {
        show(loaded())
        composeRule.onNodeWithText("Add item", useUnmergedTree = true).performClick()
        composeRule.onAllNodesWithText("Coming soon")[0].assertIsDisplayed()
        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.onNodeWithText("Reorder categories").assertIsDisplayed()
    }

    @Test
    fun `reorder categories opens the reorder screen`() {
        var reorders = 0
        composeRule.setContent {
            SousTheme {
                GroceryContent(
                    state = loaded(),
                    onTick = {}, onUntick = {}, onSetAmountBought = { _, _, _ -> }, onRemove = {}, onToggleMeals = {},
                    onReorderCategories = { reorders++ },
                )
            }
        }
        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.onNodeWithText("Reorder categories").performClick()
        assertEquals(1, reorders)
        composeRule.onNodeWithText("Coming soon").assertDoesNotExist()
    }

    private val edits = mutableListOf<List<ManualItemEdit>>()

    private fun showEditable(r: GroceryRow) {
        composeRule.setContent {
            SousTheme {
                GroceryContent(
                    state = loaded(sections = listOf(GrocerySection("c:4", "Meat", listOf(r)))),
                    onTick = {}, onUntick = {}, onSetAmountBought = { _, _, _ -> }, onRemove = {}, onToggleMeals = {},
                    onEdit = { edits += it },
                )
            }
        }
    }

    @Test
    fun `auto-only rows have no Edit`() {
        show(loaded(sections = listOf(GrocerySection("c:4", "Meat", listOf(row("i:1", "Chicken thighs"))))))
        composeRule.onNodeWithContentDescription("More options for Chicken thighs").performClick()
        composeRule.onNodeWithText("Remove").assertIsDisplayed()
        composeRule.onNodeWithText("Edit").assertDoesNotExist()
    }

    @Test
    fun `editing a text item saves its new name and amount`() {
        val item = EditableItem(4, "Paper towels", 2.0, "roll", null, null, null)
        showEditable(row("t:4", "Paper towels", unitChoices = null).copy(target = GroceryTarget.Text(4), editable = listOf(item)))
        composeRule.onNodeWithContentDescription("More options for Paper towels").performClick()
        composeRule.onNodeWithText("Edit").performClick()
        composeRule.onNode(hasSetTextAction() and hasText("Paper towels")).performTextReplacement("Kitchen roll")
        composeRule.onNode(hasSetTextAction() and hasText("2")).performTextReplacement("")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(listOf(listOf(ManualItemEdit(4, "Kitchen roll", null, null, null))), edits)
    }

    @Test
    fun `a row with several items edits each, saving only what changed`() {
        val mine = EditableItem(5, null, 200.0, "g", null, null, listOf("g", "kg"))
        val forCurry = EditableItem(6, null, 1.0, "kg", null, "Curry", listOf("g", "kg"))
        showEditable(row("i:1", "Chicken thighs").copy(editable = listOf(mine, forCurry)))
        composeRule.onNodeWithContentDescription("More options for Chicken thighs").performClick()
        composeRule.onNodeWithText("Edit").performClick()
        composeRule.onNodeWithText("Added by you").assertIsDisplayed()
        composeRule.onNodeWithText("For Curry").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction() and hasText("200")).performTextReplacement("0")
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction() and hasText("0")).performTextReplacement("300")
        composeRule.onNodeWithText("Save").assertIsEnabled().performClick()
        assertEquals(listOf(listOf(ManualItemEdit(5, null, 300.0, "g", null))), edits)
    }
}
