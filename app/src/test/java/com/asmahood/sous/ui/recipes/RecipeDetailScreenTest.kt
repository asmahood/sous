package com.asmahood.sous.ui.recipes

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollAction
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.history.UsedSubstituteView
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
class RecipeDetailScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val calls = mutableListOf<String>()

    /** Mon 7 Dec 2026. */
    private val today = LocalDate.of(2026, 12, 7)

    private val recipe = RecipeDetailView(
        id = 7,
        name = "Garlic chicken",
        type = RecipeType.MAIN,
        servings = 4,
        portions = 4,
        householdPortions = 2,
        prepMinutes = 15,
        cookMinutes = null,
        photoPath = null,
        mainProtein = Protein.CHICKEN,
        suits = emptyList(),
        cuisines = listOf("Italian"),
        tags = listOf("weeknight"),
        bucket = Bucket.READY,
        missingCount = 0,
        caveats = emptyList(),
        lastCooked = null,
        cookHistory = CookHistoryView.NONE,
        notes = emptyList(),
        lines = listOf(
            line("800 g chicken thighs", LineStatusView.InStock),
        ),
        steps = emptyList(),
        today = today,
    )

    private fun line(text: String, status: LineStatusView, optional: Boolean = false) =
        DetailLine(1, text, "Catalog name", status, optional, needsThaw = false, reserved = emptyList())

    private fun show(state: RecipeDetailUiState) {
        composeRule.setContent {
            SousTheme {
                RecipeDetailScreen(
                    state = state,
                    actions = RecipeDetailActions(
                        onBack = { calls += "back" },
                        onEdit = { calls += "edit($it)" },
                        onDuplicate = { calls += "duplicate" },
                        onDelete = { calls += "delete" },
                        onConfirmDelete = { calls += "confirmDelete" },
                        onDismissDialog = { calls += "dismiss" },
                        onPortionsChange = { calls += "portions($it)" },
                        onOpenHistory = { calls += "history($it)" },
                        onCookedIt = { id, portions, _ -> calls += "cookedIt($id, $portions)" },
                        onAddToPlan = { calls += "addToPlan($it)" },
                        onAddMissingToList = { calls += "addMissing" },
                        onAddLineToList = { calls += "addLine($it)" },
                        onSwitchSubstitute = { line, substitution -> calls += "switch($line, $substitution)" },
                        onUseSubstitute = { calls += "useSubstitute($it)" },
                    ),
                )
            }
        }
    }

    private fun show(recipe: RecipeDetailView) = show(RecipeDetailUiState.Loaded(recipe))

    private fun scrollTo(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = true))
    }

    @Test
    fun `shows the basics, cuisines and tags`() {
        show(recipe)

        composeRule.onNodeWithText("Main · Serves 4 · Prep 15 min").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_detail_main_protein, "Chicken")).assertIsDisplayed()
        composeRule.onNodeWithText("Italian").assertIsDisplayed()
        composeRule.onNodeWithText("weeknight").assertIsDisplayed()
    }

    @Test
    fun `a rub shows what it suits`() {
        show(recipe.copy(type = RecipeType.SPICE_RUB, mainProtein = null, suits = listOf(Protein.CHICKEN, Protein.PORK)))

        composeRule.onNodeWithText(string(R.string.recipe_detail_suits, "Chicken, Pork")).assertIsDisplayed()
    }

    @Test
    fun `the banner says Ready when nothing is missing`() {
        show(recipe)
        composeRule.onNodeWithText(string(R.string.recipe_detail_ready)).assertIsDisplayed()
    }

    @Test
    fun `the banner says Almost with the missing count, and the tonight caveats`() {
        show(
            recipe.copy(
                bucket = Bucket.ALMOST,
                missingCount = 2,
                caveats = listOf(CaveatView.Thaw(listOf("Chicken thigh", "Peas")), CaveatView.MarinadeWontFit(4.0, 2.5)),
            ),
        )

        scrollTo("Needs 4 h to marinate")
        composeRule.onNodeWithText("Almost — missing 2").assertIsDisplayed()
        composeRule.onNodeWithText("Thaw first: Chicken thigh, Peas").assertIsDisplayed()
        composeRule.onNodeWithText("Needs 4 h to marinate; dinner is in 2.5 h").assertIsDisplayed()
    }

    @Test
    fun `the banner says Needs shopping with the missing count`() {
        show(recipe.copy(bucket = Bucket.NEEDS_SHOPPING, missingCount = 5))

        composeRule.onNodeWithText("Needs shopping — missing 5").assertIsDisplayed()
    }

    @Test
    fun `each line shows its status`() {
        show(
            recipe.copy(
                lines = listOf(
                    line("800 g chicken thighs", LineStatusView.InStock),
                    line("1 kg potatoes, peeled", LineStatusView.SlightlyShort("900 g", "1 kg")),
                    line("800 g beef mince", LineStatusView.Short("300 g", "800 g")),
                    line("100 ml salsa", LineStatusView.Missing),
                    line("salt to taste", LineStatusView.Staple(Level.LOW)),
                    line("pepper to taste", LineStatusView.Present(toTaste = true)),
                    line("1 cup broccoli florets", LineStatusView.Present(toTaste = false)),
                ),
            ),
        )

        scrollTo("Short: have 300 g of 800 g")
        composeRule.onNodeWithText("Slightly short: have 900 g of 1 kg").assertIsDisplayed()
        composeRule.onNodeWithText("Short: have 300 g of 800 g").assertIsDisplayed()
        scrollTo("Have some")
        composeRule.onNodeWithText(string(R.string.recipe_status_missing)).assertIsDisplayed()
        composeRule.onNodeWithText("Staple: Low").assertIsDisplayed()
        composeRule.onNodeWithText("salt to taste").assertIsDisplayed()
        composeRule.onNodeWithText("Catalog name", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_status_have_some)).assertIsDisplayed()
    }

    @Test
    fun `an optional line is marked, and reservations and thawing are spelled out`() {
        show(
            recipe.copy(
                lines = listOf(
                    line("1 bunch parsley (optional)", LineStatusView.Missing, optional = true),
                    DetailLine(
                        2, "800 g chicken thighs, skin on", "Chicken thigh", LineStatusView.InStock, false, needsThaw = true,
                        reserved = listOf(
                            ReservedView("300 g", today.plusDays(3), MealType.DINNER),
                            ReservedView("200 g", today.plusDays(1), MealType.DINNER),
                            ReservedView("100 g", today.plusDays(10), MealType.LUNCH),
                        ),
                    ),
                ),
            ),
        )

        scrollTo("100 g reserved")
        composeRule.onNodeWithText("1 bunch parsley (optional)").assertIsDisplayed()
        composeRule.onNodeWithText("Optional · Missing").assertIsDisplayed()
        composeRule.onNodeWithText("800 g chicken thighs, skin on").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_status_thaw)).assertIsDisplayed()
        composeRule.onNodeWithText("300 g reserved for Thu").assertIsDisplayed()
        composeRule.onNodeWithText("200 g reserved for tomorrow").assertIsDisplayed()
        composeRule.onNodeWithText("100 g reserved for Thu 17 Dec").assertIsDisplayed()
    }

    @Test
    fun `last cooked, rating and notes show when there are any`() {
        show(
            recipe.copy(
                lastCooked = LastCooked(LocalDate.of(2026, 11, 28), Rating.UP),
                notes = listOf(NoteView("Less salt next time.", LocalDate.of(2026, 11, 28))),
            ),
        )

        scrollTo("Less salt next time.")
        composeRule.onNodeWithText("Last cooked Sat 28 Nov 2026 · Loved it").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_detail_notes)).assertIsDisplayed()
        composeRule.onNodeWithText("Less salt next time.").assertIsDisplayed()
    }

    @Test
    fun `an unrated cook shows just the date`() {
        show(recipe.copy(lastCooked = LastCooked(LocalDate.of(2026, 11, 28), null)))
        scrollTo("Last cooked")
        composeRule.onNodeWithText("Last cooked Sat 28 Nov 2026").assertIsDisplayed()
    }

    @Test
    fun `never cooked shows no history, notes or steps`() {
        show(recipe)

        composeRule.onNodeWithText("Last cooked", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_detail_notes)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_detail_steps)).assertDoesNotExist()
    }

    @Test
    fun `never cooked says so under Cook history`() {
        show(recipe)

        scrollTo(string(R.string.recipe_detail_not_cooked))
        composeRule.onNodeWithText(string(R.string.recipe_detail_cook_history)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_detail_not_cooked)).assertIsDisplayed()
    }

    @Test
    fun `each cook shows its date, meal, portions, rating, pairing and substitutes`() {
        show(
            recipe.copy(
                cookHistory = CookHistoryView(
                    timesCooked = 2,
                    entries = listOf(
                        CookEntryView(
                            2, LocalDate.of(2026, 12, 3), MealType.DINNER, 4, Rating.UP, listOf("Garlic rub", "Rice"),
                            listOf(UsedSubstituteView("onion", "shallot")),
                        ),
                        CookEntryView(1, LocalDate.of(2026, 11, 2), MealType.LUNCH, 1, null, emptyList()),
                    ),
                ),
            ),
        )

        scrollTo("Mon 2 Nov 2026")
        composeRule.onNodeWithText("Cooked 2 times").assertIsDisplayed()
        composeRule.onNodeWithText("Thu 3 Dec 2026 · Dinner · 4 portions").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.rating_up)).assertIsDisplayed()
        composeRule.onNodeWithText("With Garlic rub, Rice").assertIsDisplayed()
        composeRule.onNodeWithText("Used onion for shallot").assertIsDisplayed()
        composeRule.onNodeWithText("Mon 2 Nov 2026 · Lunch · 1 portion").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_detail_not_cooked)).assertDoesNotExist()
        composeRule.onNodeWithText("Show all", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a recipe never cooked has no See all in History`() {
        show(recipe)
        scrollTo(string(R.string.recipe_detail_not_cooked))
        composeRule.onNodeWithText(string(R.string.recipe_detail_see_all_in_history)).assertDoesNotExist()
    }

    @Test
    fun `See all in History opens History for the recipe`() {
        val entries = listOf(CookEntryView(1, today.minusDays(1), null, 2, null, emptyList()))
        show(recipe.copy(cookHistory = CookHistoryView(1, entries)))
        scrollTo(string(R.string.recipe_detail_see_all_in_history))
        composeRule.onNodeWithText(string(R.string.recipe_detail_see_all_in_history)).performClick()

        assertEquals(listOf("history(7)"), calls)
    }

    @Test
    fun `Cooked it opens the review at the chosen portions`() {
        show(recipe.copy(portions = 6))
        composeRule.onNodeWithText(string(R.string.recipe_action_cooked_it)).performClick()

        assertEquals(listOf("cookedIt(7, 6)"), calls)
    }

    @Test
    fun `the stepper and Cooked it use the chosen portions while the lines are still at the old ones`() {
        show(RecipeDetailUiState.Loaded(recipe.copy(portions = 4), portions = 5))
        composeRule.onNodeWithContentDescription(context.resources.getQuantityString(R.plurals.recipe_portions_value, 5, 5)).assertIsDisplayed()

        composeRule.onNodeWithContentDescription(string(R.string.recipe_portions_more)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_action_cooked_it)).performClick()

        assertEquals(listOf("portions(6)", "cookedIt(7, 5)"), calls)
    }

    @Test
    fun `no Cooked it while Duplicate or Delete is working`() {
        show(RecipeDetailUiState.Loaded(recipe, busy = true))
        composeRule.onNodeWithText(string(R.string.recipe_action_cooked_it)).assertDoesNotExist()
    }

    @Test
    fun `a long history shows the latest five until Show all`() {
        val entries = (1..7).map { CookEntryView(it.toLong(), today.minusDays(it.toLong()), null, 2, null, emptyList()) }
        show(recipe.copy(cookHistory = CookHistoryView(7, entries)))

        scrollTo("Show all (7)")
        composeRule.onNodeWithText("Wed 2 Dec 2026 · 2 portions").assertExists()
        composeRule.onNodeWithText("Tue 1 Dec 2026 · 2 portions").assertDoesNotExist()

        composeRule.onNodeWithText("Show all (7)").performClick()
        scrollTo(string(R.string.recipe_detail_show_fewer_cooks))
        composeRule.onNodeWithText("Mon 30 Nov 2026 · 2 portions").assertExists()

        composeRule.onNodeWithText(string(R.string.recipe_detail_show_fewer_cooks)).performClick()
        scrollTo("Show all (7)")
        composeRule.onNodeWithText("Mon 30 Nov 2026 · 2 portions").assertDoesNotExist()
    }

    @Test
    fun `steps are numbered`() {
        show(recipe.copy(steps = listOf("Brown the chicken.", "Serve.")))

        scrollTo("Serve.")
        composeRule.onNodeWithText(string(R.string.recipe_detail_steps)).assertIsDisplayed()
        composeRule.onNodeWithText("1.").assertIsDisplayed()
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()
        composeRule.onNodeWithText("2.").assertIsDisplayed()
    }

    @Test
    fun `the top bar offers Back, Edit, Duplicate and Delete`() {
        show(recipe)

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_action_edit)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_action_duplicate)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_action_delete)).performClick()

        assertEquals(listOf("back", "edit(7)", "duplicate", "delete"), calls)
    }

    @Test
    fun `the menu's Add to plan opens the slot picker for a main or a side`() {
        show(recipe)
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_action_add_to_plan)).performClick()

        assertEquals(listOf("addToPlan(7)"), calls)
    }

    @Test
    fun `a rub or marinade has no Add to plan`() {
        show(recipe.copy(type = RecipeType.MARINADE, mainProtein = null, suits = listOf(Protein.CHICKEN)))
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more)).performClick()

        composeRule.onNodeWithText(string(R.string.recipe_action_duplicate)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_action_add_to_plan)).assertDoesNotExist()
    }

    @Test
    fun `while loading, Edit and the menu are off`() {
        show(RecipeDetailUiState.Loading)
        composeRule.onNodeWithContentDescription(string(R.string.recipe_action_edit)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more)).assertIsNotEnabled()
    }

    @Test
    fun `while busy, Edit and the menu are off`() {
        show(RecipeDetailUiState.Loaded(recipe, busy = true))
        composeRule.onNodeWithContentDescription(string(R.string.recipe_action_edit)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more)).assertIsNotEnabled()
    }

    @Test
    fun `the Delete confirmation lists the planned days that will change`() {
        val days = listOf(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12))
        show(RecipeDetailUiState.Loaded(recipe, confirmDelete = ConfirmDelete("Garlic chicken", days)))

        composeRule.onNodeWithText(string(R.string.recipe_delete_title, "Garlic chicken")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_delete_planned)).assertIsDisplayed()
        composeRule.onNodeWithText("• Thu 10 Dec").assertIsDisplayed()
        composeRule.onNodeWithText("• Sat 12 Dec").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_delete_history)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_action_delete)).performClick()

        assertEquals(listOf("dismiss", "confirmDelete"), calls)
    }

    @Test
    fun `the Delete confirmation without planned days doesn't mention plans`() {
        show(RecipeDetailUiState.Loaded(recipe, confirmDelete = ConfirmDelete("Garlic chicken", emptyList())))

        composeRule.onNodeWithText(string(R.string.recipe_delete_planned)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_delete_history)).assertIsDisplayed()
    }

    // ---- Portions (#153) ---------------------------------------------------------------------------

    @Test
    fun `the portions control starts at the recipe's yield, with quick picks for the household and twice the yield`() {
        show(recipe)

        composeRule.onNodeWithContentDescription("4 portions").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_portions_recipe, 4)).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.recipe_portions_household, 2)).assertIsNotSelected()
        composeRule.onNodeWithText(string(R.string.recipe_portions_double, 8)).assertIsNotSelected()
        composeRule.onNodeWithText("Scaled from", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the stepper and quick picks ask for new portions`() {
        show(recipe)

        composeRule.onNodeWithContentDescription(string(R.string.recipe_portions_more)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_portions_fewer)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_portions_household, 2)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_portions_double, 8)).performClick()

        assertEquals(listOf("portions(5)", "portions(3)", "portions(2)", "portions(8)"), calls)
    }

    @Test
    fun `scaled portions select their pick and say what they're scaled from`() {
        show(recipe.copy(portions = 2, lines = listOf(line("400 g chicken thighs", LineStatusView.InStock))))

        composeRule.onNodeWithText(string(R.string.recipe_portions_household, 2)).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.recipe_portions_recipe, 4)).assertIsNotSelected()
        composeRule.onNodeWithText("Scaled from 4 servings").assertIsDisplayed()
        // The header still gives the recipe's own yield.
        composeRule.onNodeWithText("Main · Serves 4 · Prep 15 min").assertIsDisplayed()
        scrollTo("400 g chicken thighs")
        composeRule.onNodeWithText("400 g chicken thighs").assertIsDisplayed()
    }

    @Test
    fun `fewer is off at one portion`() {
        show(recipe.copy(portions = 1))

        composeRule.onNodeWithContentDescription(string(R.string.recipe_portions_fewer)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("1 portion").assertIsDisplayed()
    }

    @Test
    fun `a household pick that matches the recipe's yield isn't shown twice`() {
        show(recipe.copy(householdPortions = 4))

        composeRule.onNodeWithText(string(R.string.recipe_portions_recipe, 4)).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.recipe_portions_household, 4)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_portions_double, 8)).assertIsDisplayed()
    }

    // ---- Adding to the grocery list (#33 AC1, #26 AC4) -----------------------------------------------

    private val almost = recipe.copy(
        bucket = Bucket.ALMOST,
        missingCount = 1,
        lines = listOf(line("800 g chicken thighs", LineStatusView.InStock), line("100 ml salsa", LineStatusView.Missing)),
    )

    @Test
    fun `an Almost recipe offers Add to plan and Add missing to list`() {
        show(almost)

        composeRule.onNodeWithText(string(R.string.recipe_action_add_missing)).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(string(R.string.recipe_action_add_to_plan)).assertIsDisplayed().performClick()

        assertEquals(listOf("addMissing", "addToPlan(7)"), calls)
    }

    @Test
    fun `an Almost rub offers Add missing to list but not Add to plan`() {
        show(almost.copy(type = RecipeType.SPICE_RUB, mainProtein = null))

        composeRule.onNodeWithText(string(R.string.recipe_action_add_missing)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_action_add_to_plan)).assertDoesNotExist()
    }

    @Test
    fun `Ready and Needs shopping recipes don't offer Add missing to list`() {
        show(recipe)
        composeRule.onNodeWithText(string(R.string.recipe_action_add_missing)).assertDoesNotExist()
    }

    @Test
    fun `each line can be added to the list`() {
        show(almost)

        scrollTo("100 ml salsa")
        composeRule.onAllNodesWithContentDescription(string(R.string.recipe_line_add_to_list, "Catalog name"))[1].performClick()

        assertEquals(listOf("addLine(1)"), calls)
    }

    // ---- Substitutes (#30 AC2, AC3) ----

    private val onion = SubstituteOptionView(21, "onion", "1 onion", "Milder; use a little less")
    private val leek = SubstituteOptionView(22, "leek", "½ leek", null)

    private fun substituted(choices: SubstituteChoices, status: LineStatusView) =
        DetailLine(5, "2 shallots, chopped", "Shallot", status, false, needsThaw = false, reserved = emptyList(), substitute = choices)

    @Test
    fun `a substituted line says what to use instead, with its amount and note, and Switch picks another or the original`() {
        val choices = SubstituteChoices("shallot", LineStatusView.Missing, listOf(onion, leek), originalChosen = false)
        show(recipe.copy(lines = listOf(substituted(choices, LineStatusView.Substitute(onion)))))

        scrollTo("2 shallots")
        composeRule.onNodeWithText("${string(R.string.recipe_status_substitute, "onion")} · 1 onion").assertIsDisplayed()
        composeRule.onNodeWithText("Milder; use a little less").assertIsDisplayed()

        composeRule.onNodeWithText(string(R.string.recipe_substitute_switch)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_sheet_title, "shallot")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_original, "shallot")).assertIsDisplayed()
        composeRule.onNodeWithText("½ leek").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_status_substitute, "leek")).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("switch(5, 22)"), calls)

        composeRule.onNodeWithText(string(R.string.recipe_substitute_switch)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_original, "shallot")).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("switch(5, 22)", "switch(5, null)"), calls)
    }

    @Test
    fun `a line on the original by choice offers the substitute back`() {
        val choices = SubstituteChoices("shallot", LineStatusView.Missing, listOf(onion), originalChosen = true)
        show(recipe.copy(lines = listOf(substituted(choices, LineStatusView.Missing))))

        scrollTo(string(R.string.recipe_substitute_available, "onion"))
        composeRule.onNodeWithText(string(R.string.recipe_status_missing)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_available, "onion")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_switch)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_substitute_use)).performClick()
        assertEquals(listOf("useSubstitute(5)"), calls)
    }
}
