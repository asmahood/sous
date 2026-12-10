package com.asmahood.sous.ui.digest

import android.content.Context
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.inventory.Refreeze
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.notifications.digest.MarinadeStart
import com.asmahood.sous.notifications.digest.MealDay
import com.asmahood.sous.notifications.digest.timeText
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class DigestScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val today = LocalDate.of(2026, 12, 8)

    private val calls = mutableListOf<String>()

    private fun useSoon(id: Long, name: String, location: Location = Location.FRIDGE, ingredientId: Long? = 100 + id, leftover: Boolean = false) =
        DigestUseSoonRow(
            itemId = id,
            name = name,
            isLeftover = leftover,
            isPrepared = false,
            location = location,
            useBy = UseByDisplay(UseByStatus.USE_SOON, UseByLabel.of(today, today)!!),
            ingredientId = ingredientId,
        )

    private val salmon = DigestThawRow(
        itemId = 9,
        name = "Salmon",
        amount = "500 g",
        portions = null,
        forMeals = listOf(DigestThawMeal(MealType.DINNER, "Teriyaki salmon")),
        moveAmount = 500.0,
        moveUnit = "g",
    )

    private val tonight = DigestTonightRow(mealId = 7, dishes = listOf("Tray bake chicken", "Rice"), leftovers = false, recipeId = 4)

    private fun show(state: DigestUiState) {
        composeRule.setContent {
            SousTheme {
                DigestScreen(
                    state = state,
                    onBack = { calls += "back" },
                    actions = DigestActions(
                        onOpenRecipe = { id, mealId -> calls += "recipe $id $mealId" },
                        onRecipes = { calls += "recipes $it" },
                        onFreeze = { calls += "freeze $it" },
                        onThawed = { calls += "thawed $it" },
                    ),
                )
            }
        }
    }

    private fun scrollTo(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(matcher)
        return composeRule.onNode(matcher)
    }

    @Test
    fun `nothing to report shows the empty state`() {
        show(DigestUiState.Loaded(today))

        composeRule.onNodeWithText(string(R.string.digest_screen_empty)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.digest_section_tonight)).assertDoesNotExist()
    }

    @Test
    fun `lists tonight, use soon and thaw in order with their details`() {
        show(DigestUiState.Loaded(today, tonight = tonight, useSoon = listOf(useSoon(1, "Spinach")), thaw = listOf(salmon)))

        composeRule.onNode(hasText(string(R.string.digest_section_tonight)) and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText("Tray bake chicken with Rice").assertIsDisplayed()
        composeRule.onNode(hasText("${string(R.string.digest_section_use_soon)} (1)") and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText("Spinach").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.kitchen_use_by_today)).assertIsDisplayed()
        scrollTo(hasText(string(R.string.digest_section_thaw)) and isHeading()).assertIsDisplayed()
        scrollTo(hasText("Freezer · 500 g")).assertIsDisplayed()
        scrollTo(hasText(string(R.string.digest_thaw_for_dinner, "Teriyaki salmon"))).assertIsDisplayed()
    }

    @Test
    fun `thawed raw meat has no Move to freezer and says why, other thawed items keep it with a note`() {
        show(
            DigestUiState.Loaded(
                today,
                useSoon = listOf(
                    useSoon(1, "Chicken").copy(refreeze = Refreeze.NOT_ADVISED),
                    useSoon(2, "Bread").copy(refreeze = Refreeze.THAWED_EARLIER),
                ),
            ),
        )

        composeRule.onNodeWithText("Fridge · ${string(R.string.thawed_dont_refreeze)}").assertIsDisplayed()
        composeRule.onNodeWithText("Fridge · ${string(R.string.thawed_earlier)}").assertIsDisplayed()
        composeRule.onAllNodes(hasText(string(R.string.digest_action_freeze))).assertCountEquals(1)
    }

    private val marinade = DigestMarinadeRow(
        recipeId = 8,
        mealId = 7,
        name = "Teriyaki marinade",
        start = MarinadeStart(MarinadeStart.Day.TONIGHT, LocalTime.of(21, 0)),
        notBefore = LocalTime.of(18, 0),
        minHours = "21",
        maxHours = "24",
        mealDay = MealDay.Tomorrow,
        mealType = MealType.DINNER,
        dish = "Salmon",
    )

    private fun time(hour: Int) = timeText(context.resources, LocalTime.of(hour, 0))

    @Test
    fun `a marinade lists when to start, for how long and for which meal, and opens its recipe`() {
        show(DigestUiState.Loaded(today, marinades = listOf(marinade)))

        composeRule.onNode(hasText(string(R.string.digest_section_marinades)) and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText("Teriyaki marinade").assertIsDisplayed()
        composeRule.onNodeWithText("Start tonight by ${time(21)} · not before ${time(18)}").assertIsDisplayed()
        composeRule.onNodeWithText("Marinate 21–24 h").assertIsDisplayed()
        composeRule.onNodeWithText("For tomorrow’s dinner: Salmon").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.today_tonight_open_recipe)).performClick()

        assertEquals(listOf("recipe 8 null"), calls)
    }

    @Test
    fun `a late marinade says start now, for tonight`() {
        val late = marinade.copy(
            start = MarinadeStart(MarinadeStart.Day.NOW, LocalTime.of(15, 0)),
            notBefore = null,
            maxHours = null,
            mealDay = MealDay.Today,
        )
        show(DigestUiState.Loaded(today, marinades = listOf(late)))

        composeRule.onNodeWithText("Start now, it’s past ${time(15)}").assertIsDisplayed()
        composeRule.onNodeWithText("Marinate at least 21 h").assertIsDisplayed()
        composeRule.onNodeWithText("For tonight’s dinner: Salmon").assertIsDisplayed()
    }

    @Test
    fun `a marinade for a later lunch names its weekday`() {
        // 2026-12-10 is a Thursday.
        show(DigestUiState.Loaded(today, marinades = listOf(marinade.copy(mealDay = MealDay.Later(LocalDate.of(2026, 12, 10)), mealType = MealType.LUNCH))))

        composeRule.onNodeWithText("For Thursday’s lunch: Salmon").assertIsDisplayed()
    }

    @Test
    fun `tonight opens its recipe with the meal, a leftovers night without`() {
        show(DigestUiState.Loaded(today, tonight = tonight))
        composeRule.onNodeWithText(string(R.string.today_tonight_open_recipe)).performClick()
        assertEquals(listOf("recipe 4 7"), calls)
    }

    @Test
    fun `a leftovers night opens the recipe on its own`() {
        show(DigestUiState.Loaded(today, tonight = tonight.copy(dishes = listOf("Chili"), leftovers = true)))

        composeRule.onNodeWithText(string(R.string.kitchen_leftovers_badge)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.today_tonight_open_recipe)).performClick()
        assertEquals(listOf("recipe 4 null"), calls)
    }

    @Test
    fun `tonight whose recipe is gone has nothing to open`() {
        show(DigestUiState.Loaded(today, tonight = tonight.copy(recipeId = null)))

        composeRule.onNodeWithText("Tray bake chicken with Rice").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.today_tonight_open_recipe)).assertDoesNotExist()
        composeRule.onNode(hasText("Tray bake chicken with Rice") and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun `use soon actions pass the ingredient for Recipes and the item for Freeze`() {
        show(DigestUiState.Loaded(today, useSoon = listOf(useSoon(1, "Spinach"))))

        composeRule.onNodeWithText(string(R.string.digest_action_recipes)).performClick()
        composeRule.onNodeWithText(string(R.string.digest_action_freeze)).performClick()

        assertEquals(listOf("recipes 101", "freeze 1"), calls)
    }

    @Test
    fun `no Freeze for a frozen item, no Recipes for leftovers`() {
        show(
            DigestUiState.Loaded(
                today,
                useSoon = listOf(useSoon(1, "Peas", location = Location.FREEZER), useSoon(2, "Chili", ingredientId = null, leftover = true)),
            ),
        )

        composeRule.onNodeWithText(string(R.string.digest_action_freeze)).assertIsDisplayed()
        composeRule.onAllNodes(hasText(string(R.string.digest_action_recipes))).assertCountEquals(1)
        composeRule.onAllNodes(hasText(string(R.string.digest_action_freeze))).assertCountEquals(1)
    }

    @Test
    fun `a made-ahead thaw row shows its badge and just the freezer`() {
        val rub = salmon.copy(itemId = 30, name = "Cajun rub", amount = null, moveAmount = null, moveUnit = null, isPrepared = true)
        show(DigestUiState.Loaded(today, thaw = listOf(rub)))

        composeRule.onNodeWithText("Cajun rub").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.kitchen_made_ahead_badge)).assertIsDisplayed()
        composeRule.onNodeWithText("Freezer").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.digest_action_thawed)).performClick()

        assertEquals(listOf("thawed 30"), calls)
    }

    @Test
    fun `Thawed moves the item, and leftovers say their portions`() {
        show(DigestUiState.Loaded(today, thaw = listOf(salmon, salmon.copy(itemId = 10, name = "Chili", amount = null, portions = "2", moveUnit = null))))

        composeRule.onNodeWithText("Freezer · 2 portions").assertIsDisplayed()
        composeRule.onAllNodes(hasText(string(R.string.digest_action_thawed)))[0].performClick()

        assertEquals(listOf("thawed 9"), calls)
    }

    @Test
    fun `actions wait while a change saves`() {
        show(DigestUiState.Loaded(today, useSoon = listOf(useSoon(1, "Spinach")), thaw = listOf(salmon), busy = true))

        composeRule.onNodeWithText(string(R.string.digest_action_freeze)).assertIsNotEnabled()
        scrollTo(hasText(string(R.string.digest_action_thawed))).assertIsNotEnabled()
    }
}
