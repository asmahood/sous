package com.asmahood.sous.ui.usesoon

import com.asmahood.sous.data.inventory.Refreeze
import android.content.Context
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.ui.kitchen.Quantity
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class UseSoonScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val today = LocalDate.of(2026, 12, 8)

    private val calls = mutableListOf<String>()

    private fun row(
        id: Long,
        name: String,
        days: Long,
        location: Location = Location.FRIDGE,
        quantity: Quantity? = Quantity.Amount("500 g"),
        portions: String? = null,
    ) = UseSoonRow(
        itemId = id,
        name = name,
        isLeftover = portions != null,
        isLevel = quantity is Quantity.AtLevel,
        location = location,
        quantity = quantity,
        portions = portions,
        useByDate = today.plusDays(days),
        useBy = UseByDisplay(if (days < 0) UseByStatus.EXPIRED else UseByStatus.USE_SOON, UseByLabel.of(today.plusDays(days), today)!!),
        // Distinct from the item id, so the Recipes action is seen passing the ingredient's.
        ingredientId = if (portions != null) null else INGREDIENT_ID_OFFSET + id,
    )

    private fun show(state: UseSoonUiState) {
        composeRule.setContent {
            SousTheme {
                UseSoonScreen(
                    state = state,
                    onBack = { calls += "back" },
                    actions = UseSoonActions(
                        onOpenItem = { calls += "open $it" },
                        onRecipes = { calls += "recipes $it" },
                        onFreeze = { calls += "freeze $it" },
                        onUsed = { calls += "used $it" },
                        onEat = { calls += "eat $it" },
                        onThrowOut = { calls += "throw out $it" },
                        onStillGood = { calls += "still good $it" },
                        onThrowOutReasonChange = { calls += "reason $it" },
                        onThrowOutConfirm = { calls += "confirm" },
                    ),
                )
            }
        }
    }

    /** Scrolls the list to the node matching [matcher] and returns it. */
    private fun scrollTo(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(matcher)
        return composeRule.onNode(matcher)
    }

    private fun loaded(next: List<UseSoonRow> = emptyList(), past: List<UseSoonRow> = emptyList()) =
        UseSoonUiState.Loaded(nextFewDays = next, pastUseBy = past, today = today)

    @Test
    fun `nothing to use soon shows the empty state`() {
        show(loaded())

        composeRule.onNodeWithText(string(R.string.use_soon_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.use_soon_next_few_days)).assertDoesNotExist()
    }

    @Test
    fun `both sections list their items with amount, place and use-by`() {
        show(
            loaded(
                next = listOf(row(1, "Chicken", 0), row(2, "Chili", 1, quantity = null, portions = "2")),
                past = listOf(row(3, "Cream", -2, quantity = Quantity.AtLevel(Level.LOW))),
            ),
        )

        composeRule.onNode(hasText(string(R.string.use_soon_next_few_days)) and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText("Fridge · 500 g").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.kitchen_use_by_today)).assertIsDisplayed()
        scrollTo(hasText("Fridge · 2 portions")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.kitchen_leftovers_badge)).assertIsDisplayed()
        scrollTo(hasText(string(R.string.use_soon_past_use_by)) and isHeading()).assertIsDisplayed()
        scrollTo(hasText(string(R.string.use_soon_past_use_by_prompt))).assertIsDisplayed()
        scrollTo(hasText("Fridge · Low")).assertIsDisplayed()
    }

    @Test
    fun `a prepared item shows the Made ahead badge and its level, with no Recipes`() {
        val marinade = row(6, "Garlic herb marinade", 1, quantity = Quantity.AtLevel(Level.FULL)).copy(isLevel = false, isPrepared = true, ingredientId = null)
        show(loaded(next = listOf(marinade)))

        composeRule.onNodeWithText(string(R.string.kitchen_made_ahead_badge)).assertIsDisplayed()
        composeRule.onNodeWithText("Fridge · Full").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.use_soon_action_recipes)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.use_soon_action_used)).assertIsDisplayed()
    }

    @Test
    fun `throwing out a prepared item says all of it goes`() {
        val marinade = row(6, "Garlic herb marinade", 1, quantity = Quantity.AtLevel(Level.FULL)).copy(isLevel = false, isPrepared = true, ingredientId = null)
        show(loaded(next = listOf(marinade)).copy(throwOut = ThrowOutRequest(marinade, null)))

        composeRule.onNodeWithText(string(R.string.item_detail_throw_out_prepared_hint)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.item_detail_throw_out_level_hint)).assertDoesNotExist()
    }

    @Test
    fun `items due soon offer recipes, freeze, thrown out and used`() {
        show(loaded(next = listOf(row(1, "Chicken", 0))))

        listOf(
            R.string.use_soon_action_recipes,
            R.string.use_soon_action_freeze,
            R.string.use_soon_action_thrown_out,
            R.string.use_soon_action_used,
        ).forEach { composeRule.onNode(hasText(string(it)) and hasClickAction()).performClick() }
        composeRule.onNodeWithText(string(R.string.use_soon_action_still_good)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.use_soon_action_eat)).assertDoesNotExist()

        assertEquals(listOf("recipes 101", "freeze 1", "throw out 1", "used 1"), calls)
    }

    @Test
    fun `leftovers due soon have no recipes action, and eat a portion instead of used`() {
        show(loaded(next = listOf(row(2, "Chili", 1, quantity = null, portions = "2"))))

        composeRule.onNode(hasText(string(R.string.use_soon_action_eat)) and hasClickAction()).performClick()
        composeRule.onNodeWithText(string(R.string.use_soon_action_used)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.use_soon_action_recipes)).assertDoesNotExist()

        assertEquals(listOf("eat 2"), calls)
    }

    @Test
    fun `leftovers past their use-by eat a portion too`() {
        show(loaded(past = listOf(row(2, "Chili", -1, quantity = null, portions = "2"))))

        composeRule.onNode(hasText(string(R.string.use_soon_action_eat)) and hasClickAction()).performClick()
        composeRule.onNodeWithText(string(R.string.use_soon_action_used)).assertDoesNotExist()

        assertEquals(listOf("eat 2"), calls)
    }

    @Test
    fun `items in the freezer have no freeze action`() {
        show(loaded(next = listOf(row(1, "Peas", 1, location = Location.FREEZER))))

        composeRule.onNodeWithText(string(R.string.use_soon_action_freeze)).assertDoesNotExist()
    }

    @Test
    fun `thawed raw meat has no freeze action and says why`() {
        show(loaded(next = listOf(row(1, "Chicken", 1).copy(refreeze = Refreeze.NOT_ADVISED))))

        composeRule.onNodeWithText(string(R.string.thawed_dont_refreeze), substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.use_soon_action_freeze)).assertDoesNotExist()
    }

    @Test
    fun `other thawed items keep the freeze action with a note`() {
        show(loaded(next = listOf(row(1, "Bread", 1).copy(refreeze = Refreeze.THAWED_EARLIER))))

        composeRule.onNodeWithText(string(R.string.thawed_earlier), substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.use_soon_action_freeze)).assertIsDisplayed()
    }

    @Test
    fun `items past their use-by offer still good, thrown out and used`() {
        show(loaded(past = listOf(row(3, "Spinach", -2))))

        listOf(
            R.string.use_soon_action_still_good,
            R.string.use_soon_action_thrown_out,
            R.string.use_soon_action_used,
        ).forEach { composeRule.onNode(hasText(string(it)) and hasClickAction()).performClick() }
        composeRule.onNodeWithText(string(R.string.use_soon_action_recipes)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.use_soon_action_freeze)).assertDoesNotExist()

        assertEquals(listOf("still good 3", "throw out 3", "used 3"), calls)
    }

    @Test
    fun `tapping an item opens it`() {
        show(loaded(next = listOf(row(1, "Chicken", 0))))

        composeRule.onNodeWithText("Chicken").performClick()

        assertEquals(listOf("open 1"), calls)
    }

    @Test
    fun `actions wait while a change saves`() {
        show(loaded(next = listOf(row(1, "Chicken", 0))).copy(busy = true))

        composeRule.onNodeWithText(string(R.string.use_soon_action_used)).assertIsNotEnabled()
    }

    @Test
    fun `the throw out dialog needs a reason`() {
        val chicken = row(1, "Chicken", 0)
        show(loaded(next = listOf(chicken)).copy(throwOut = ThrowOutRequest(chicken, reason = null)))

        composeRule.onNodeWithText(string(R.string.use_soon_throw_out_title, "Chicken")).assertIsDisplayed()
        composeRule.onNode(hasText(string(R.string.item_detail_throw_out)) and hasClickAction()).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.item_detail_reason_spoiled)).performClick()

        assertEquals(listOf("reason ${DiscardReason.SPOILED}"), calls)
    }

    @Test
    fun `the freezer warning names the item`() {
        val spinach = row(3, "Spinach", -2)
        show(loaded(next = listOf(spinach)).copy(freezerWarning = spinach))

        composeRule.onNodeWithText(string(R.string.item_detail_freezer_warning_title)).assertIsDisplayed()
        composeRule.onNodeWithText("Spinach was due to be used by 6 Dec", substring = true).assertIsDisplayed()
    }

    private companion object {
        const val INGREDIENT_ID_OFFSET = 100L
    }
}
