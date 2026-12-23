package com.asmahood.sous.ui.recipes

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollAction
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.nutrition.UncountedReason
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.nutrition.NutrientRow
import com.asmahood.sous.ui.nutrition.NutritionView
import com.asmahood.sous.ui.nutrition.UncountedView
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.MatchedDish
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.ui.components.NOTE_FIELD_TAG
import com.asmahood.sous.ui.history.UsedSubstituteView
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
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

    /** The pages the screen asked to open. */
    private val opened = mutableListOf<String>()

    private val uriHandler = object : UriHandler {
        override fun openUri(uri: String) {
            opened += uri
        }
    }

    private fun show(
        state: RecipeDetailUiState,
        uriHandler: UriHandler = this.uriHandler,
        aiSheet: AiSubstituteSheet? = null,
    ) {
        composeRule.setContent {
            SousTheme {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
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
                            onCookedIt = { id, portions, _, _ -> calls += "cookedIt($id, $portions)" },
                            onAddToPlan = { calls += "addToPlan($it)" },
                            onComposeMeal = { calls += "compose($it)" },
                            onAddMissingToList = { calls += "addMissing" },
                            onAddLineToList = { calls += "addLine($it)" },
                            onSwitchSubstitute = { line, substitution -> calls += "switch($line, $substitution)" },
                            onUseSubstitute = { calls += "useSubstitute($it)" },
                            onAskSubstitute = { calls += "ask($it)" },
                            onCancelAsk = { calls += "cancelAsk" },
                            onRetryAsk = { calls += "retryAsk" },
                            onUseSuggestion = { calls += "useSuggestion($it)" },
                            onSaveSuggestion = { calls += "saveSuggestion($it)" },
                            onOpenSeasoningPicker = { calls += "openPicker" },
                            onChooseSeasoning = { calls += "chooseSeasoning($it)" },
                            onAddNote = { text, mealId -> calls += "addNote($text, $mealId)" },
                            onEditNote = { id, text -> calls += "editNote($id, $text)" },
                            onDeleteNote = { calls += "deleteNote($it)" },
                            onSaveToLibrary = { calls += "saveToLibrary" },
                            onOpenRecipe = { calls += "openRecipe($it)" },
                        ),
                        aiSheet = aiSheet,
                    )
                }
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
    fun `an imported recipe shows where it came from, and a tap opens the page`() {
        show(recipe.copy(sourceUrl = "https://www.example.com/garlic-chicken"))

        composeRule.onNodeWithText(string(R.string.recipe_detail_source, "example.com")).assertIsDisplayed().performClick()

        composeRule.waitForIdle()
        assertEquals(listOf("https://www.example.com/garlic-chicken"), opened)
    }

    @Test
    fun `a recipe with no source has no From row`() {
        show(recipe)

        composeRule.onAllNodesWithText("From ", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a page no app can open says so`() {
        val noBrowser = object : UriHandler {
            override fun openUri(uri: String) = throw IllegalArgumentException("Can't open $uri.")
        }
        show(RecipeDetailUiState.Loaded(recipe.copy(sourceUrl = "https://example.com/garlic-chicken")), noBrowser)

        composeRule.onNodeWithText(string(R.string.recipe_detail_source, "example.com")).performClick()

        composeRule.onNodeWithText(string(R.string.recipe_detail_source_failed)).assertIsDisplayed()
    }

    @Test
    fun `opened from a suggestion, Why this lists every reason`() {
        show(
            RecipeDetailUiState.Loaded(
                recipe,
                whyThis = listOf(ReasonUi.NotMadeIn(3), ReasonUi.RatedUp, ReasonUi.MadeRecently(1), ReasonUi.ThawNeeded),
            ),
        )

        scrollTo("Thaw needed")
        composeRule.onNodeWithText("Why this").assertIsDisplayed()
        composeRule.onNodeWithText("Not made in 3 weeks").assertIsDisplayed()
        composeRule.onNodeWithText("Liked last time").assertIsDisplayed()
        composeRule.onNodeWithText("Made yesterday").assertIsDisplayed()
        composeRule.onNodeWithText("Thaw needed").assertIsDisplayed()
    }

    @Test
    fun `Why this with no reasons says nothing stands out`() {
        show(RecipeDetailUiState.Loaded(recipe, whyThis = emptyList()))
        scrollTo("Nothing stands out")
        composeRule.onNodeWithText("Nothing stands out").assertIsDisplayed()
    }

    @Test
    fun `no Why this when not opened from a suggestion`() {
        show(recipe)
        composeRule.onAllNodesWithText("Why this").assertCountEquals(0)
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
    fun `the marinade caveat counts minutes under an hour to dinner`() {
        show(recipe.copy(bucket = Bucket.ALMOST, missingCount = 1, caveats = listOf(CaveatView.MarinadeWontFit(2.0, 40 / 60.0))))

        scrollTo("Needs 2 h to marinate")
        composeRule.onNodeWithText("Needs 2 h to marinate; dinner is in 40 min").assertIsDisplayed()
    }

    @Test
    fun `the marinade caveat says it's too late once there's no time left`() {
        show(recipe.copy(bucket = Bucket.ALMOST, missingCount = 1, caveats = listOf(CaveatView.MarinadeWontFit(2.0, 0.0))))

        scrollTo("Too late to marinate")
        composeRule.onNodeWithText("Too late to marinate for tonight’s dinner").assertIsDisplayed()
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
                notes = listOf(NoteView(1, "Less salt next time.", LocalDate.of(2026, 11, 28))),
            ),
        )

        scrollTo(string(R.string.recipe_detail_latest_note))
        composeRule.onNodeWithText("Last cooked Sat 28 Nov 2026 · Loved it").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_detail_latest_note)).assertIsDisplayed()
        composeRule.onAllNodesWithText("Less salt next time.").onFirst().assertIsDisplayed()
    }

    @Test
    fun `the latest note shows at the top, and all notes newest first in Cook notes with their cook dates`() {
        show(
            recipe.copy(
                notes = listOf(
                    NoteView(2, "Rest it longer.", LocalDate.of(2026, 12, 2), cookedOn = LocalDate.of(2026, 12, 1)),
                    NoteView(1, "Less salt.", LocalDate.of(2026, 11, 20), edited = true),
                ),
            ),
        )

        scrollTo(string(R.string.recipe_detail_latest_note))
        composeRule.onNodeWithText(string(R.string.recipe_detail_latest_note)).assertIsDisplayed()
        composeRule.onAllNodesWithText("Rest it longer.").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.recipe_detail_see_all_notes, 2, 2)).performClick()
        scrollTo("Added Fri 20 Nov 2026 · edited")
        composeRule.onNodeWithText("Less salt.").assertIsDisplayed()
        composeRule.onAllNodesWithText("From the Tue 1 Dec 2026 cook").onLast().assertIsDisplayed()
    }

    @Test
    fun `Add note saves a new note, and a cook's Add note links it to that cook`() {
        show(recipe.copy(cookHistory = CookHistoryView(1, listOf(CookEntryView(7, LocalDate.of(2026, 12, 1), MealType.DINNER, 2, null, emptyList())))))

        scrollTo(string(R.string.recipe_detail_no_notes))
        composeRule.onAllNodesWithText(string(R.string.note_add)).onFirst().performClick()
        composeRule.onNodeWithTag(NOTE_FIELD_TAG).performTextInput("Less salt")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()

        val addToCook = string(R.string.recipe_detail_add_cook_note, "Tue 1 Dec 2026")
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasContentDescription(addToCook))
        composeRule.onNodeWithContentDescription(addToCook).performClick()
        composeRule.onNodeWithText("From the Tue 1 Dec 2026 cook").assertExists()
        composeRule.onNodeWithTag(NOTE_FIELD_TAG).performTextInput("Rest it")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()

        assertEquals(listOf("addNote(Less salt, null)", "addNote(Rest it, 7)"), calls)
    }

    @Test
    fun `tapping a note edits it, and Delete asks before deleting`() {
        show(recipe.copy(notes = listOf(NoteView(4, "Less salt.", LocalDate.of(2026, 11, 20)))))

        scrollTo(string(R.string.recipe_detail_latest_note))
        composeRule.onAllNodesWithText("Less salt.").onFirst().performClick()
        composeRule.onNodeWithText(string(R.string.note_edit_title)).assertIsDisplayed()
        composeRule.onNodeWithTag(NOTE_FIELD_TAG).performTextReplacement("Half the salt.")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()

        composeRule.onAllNodesWithText("Less salt.").onFirst().performClick()
        composeRule.onNodeWithText(string(R.string.action_delete)).performClick()
        composeRule.onNodeWithText(string(R.string.note_delete_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_delete)).performClick()

        assertEquals(listOf("editNote(4, Half the salt.)", "deleteNote(4)"), calls)
    }

    @Test
    fun `an unrated cook shows just the date`() {
        show(recipe.copy(lastCooked = LastCooked(LocalDate.of(2026, 11, 28), null)))
        scrollTo("Last cooked")
        composeRule.onNodeWithText("Last cooked Sat 28 Nov 2026").assertIsDisplayed()
    }

    @Test
    fun `a snack says when it was last made, and offers Made it (#368)`() {
        show(recipe.copy(type = RecipeType.SNACK, lastCooked = LastCooked(LocalDate.of(2026, 11, 28), Rating.UP)))
        scrollTo("Last made")
        composeRule.onNodeWithText("Last made Sat 28 Nov 2026", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Last cooked", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.recipe_action_made_it)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.recipe_action_cooked_it)).assertDoesNotExist()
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

        scrollTo("Cooked 2 times")
        composeRule.onNodeWithText("Cooked 2 times").assertIsDisplayed()
        scrollTo("Mon 2 Nov 2026")
        composeRule.onNodeWithText("Thu 3 Dec 2026 · Dinner · 4 portions").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.rating_up)).assertIsDisplayed()
        composeRule.onNodeWithText("With Garlic rub, Rice").assertIsDisplayed()
        composeRule.onNodeWithText("Used onion for shallot").assertIsDisplayed()
        composeRule.onNodeWithText("Mon 2 Nov 2026 · Lunch · 1 portion").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_detail_not_cooked)).assertDoesNotExist()
        composeRule.onNodeWithText("Show all", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a rub lists the bases it was paired with, with their latest pairing rating`() {
        show(
            recipe.copy(
                type = RecipeType.SPICE_RUB,
                cookHistory = CookHistoryView(
                    timesCooked = 3,
                    entries = listOf(CookEntryView(3, LocalDate.of(2026, 12, 3), MealType.DINNER, 2, Rating.DOWN, listOf("Pork chops"))),
                    pairings = listOf(PairingView("Pork chops", 1, Rating.DOWN), PairingView("Roast chicken", 2, null)),
                ),
            ),
        )

        listOf(string(R.string.recipe_detail_paired_with), "Pork chops · once", "Roast chicken · 2 times", string(R.string.recipe_detail_cooks), "With Pork chops")
            .forEach { text ->
                scrollTo(text)
                composeRule.onNodeWithText(text).assertIsDisplayed()
            }
    }

    @Test
    fun `a recipe without pairings has no Paired with`() {
        val entries = listOf(CookEntryView(1, today.minusDays(1), null, 2, null, emptyList()))
        show(recipe.copy(cookHistory = CookHistoryView(1, entries)))
        scrollTo(string(R.string.recipe_detail_see_all_in_history))
        composeRule.onNodeWithText(string(R.string.recipe_detail_paired_with)).assertDoesNotExist()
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
    fun `no Cooked it or Start cooking while Duplicate or Delete is working`() {
        show(RecipeDetailUiState.Loaded(recipe, busy = true))
        composeRule.onNodeWithText(string(R.string.recipe_action_cooked_it)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_action_start_cooking)).assertDoesNotExist()
    }

    @Test
    fun `Start cooking opens cook mode with the chosen portions, substitutes and rub`() {
        var started: List<Any?>? = null
        composeRule.setContent {
            SousTheme {
                RecipeDetailScreen(
                    state = RecipeDetailUiState.Loaded(recipe, portions = 6, substitutes = mapOf(3L to 9L, 4L to null), seasoningId = 12),
                    actions = RecipeDetailActions(
                        onStartCooking = { id, portions, substitutes, seasoning -> started = listOf(id, portions, substitutes, seasoning) },
                        onCookedIt = { _, _, _, _ -> started = listOf("cookedIt") },
                    ),
                )
            }
        }
        composeRule.onNodeWithText(string(R.string.recipe_action_start_cooking)).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf<Any?>(7L, 6, mapOf(3L to 9L, 4L to null), 12L), started)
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
    fun `the menu's Compose a meal starts composing from a main`() {
        show(recipe)
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more)).performClick()
        composeRule.onNodeWithText(string(R.string.compose_meal_entry)).performClick()

        assertEquals(listOf("compose(7)"), calls)
    }

    @Test
    fun `a side has no Compose a meal`() {
        show(recipe.copy(type = RecipeType.SIDE, mainProtein = null))
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more)).performClick()

        composeRule.onNodeWithText(string(R.string.recipe_action_add_to_plan)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.compose_meal_entry)).assertDoesNotExist()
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

    // ---- Seasoning (#14) ----

    private val rubbed = recipe.copy(
        lines = listOf(
            DetailLine(1, "800 g chicken thighs", "Chicken", LineStatusView.InStock, false, false, emptyList()),
            DetailLine(2, "1 tbsp paprika", "Paprika", LineStatusView.MadeAhead(Level.LOW), false, false, emptyList(), dish = MatchedDish.SEASONING),
        ),
        seasoning = SeasoningSlotView(Seasoning.RUBBED, Protein.CHICKEN, "Smoky rub", madeAhead = Level.LOW),
    )

    @Test
    fun `the seasoning slot names the rub, its batch, and lists its lines in their own group`() {
        show(rubbed)

        scrollTo(string(R.string.recipe_seasoning_slot_rub))
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_slot_rub)).assertIsDisplayed()
        composeRule.onAllNodesWithText("Smoky rub").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_seasoning_made_ahead, "Low")).onFirst().assertIsDisplayed()
        // The rub's group, titled with its name, and its line covered by the batch.
        scrollTo("1 tbsp paprika")
        composeRule.onAllNodesWithText("Smoky rub").onLast().assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_status_made_ahead, "Low")).onLast().assertIsDisplayed()
        scrollTo(string(R.string.recipe_seasoning_slot_rub))

        composeRule.onNodeWithContentDescription(string(R.string.recipe_seasoning_change_rub)).performClick()
        assertEquals(listOf("openPicker"), calls)
    }

    @Test
    fun `a rub not chosen this time says None this time`() {
        show(recipe.copy(seasoning = SeasoningSlotView(Seasoning.RUBBED, null, null, noneChosen = true)))
        scrollTo(string(R.string.recipe_seasoning_none_this_time))
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_none_this_time)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_change)).assertIsDisplayed()
    }

    @Test
    fun `a rub with nothing to start from says No rub, with Choose (#389)`() {
        show(recipe.copy(seasoning = SeasoningSlotView(Seasoning.RUBBED, null, null)))
        scrollTo(string(R.string.recipe_seasoning_unset_rub))
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_unset_rub)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_choose)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_none_this_time)).assertDoesNotExist()
    }

    @Test
    fun `the slot says what the recipe comes with, and a tap opens it (#388)`() {
        show(recipe.copy(seasoning = SeasoningSlotView(Seasoning.SAUCED, null, "Honey garlic sauce", comesWith = ComesWithView(9, "Honey garlic sauce"))))
        val text = context.getString(R.string.recipe_seasoning_comes_with, "Honey garlic sauce")
        scrollTo(text)

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_slot_sauce)).assertIsDisplayed()
        composeRule.onNodeWithText(text).performClick()
        assertEquals(listOf("openRecipe(9)"), calls)
    }

    @Test
    fun `a marinated dish without a time says it's not set (#388)`() {
        show(recipe.copy(seasoning = SeasoningSlotView(Seasoning.MARINATED, null, null, marinateNotSet = true)))
        scrollTo(string(R.string.recipe_seasoning_marinate_not_set))

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_marinate_not_set)).assertIsDisplayed()
    }

    @Test
    fun `a trial offers Save to library (#388)`() {
        show(recipe.copy(trial = true))

        composeRule.onNodeWithText(string(R.string.recipe_trial_text)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_trial_save)).performClick()
        assertEquals(listOf("saveToLibrary"), calls)
    }

    @Test
    fun `a library recipe has no Save to library (#388)`() {
        show(recipe)

        composeRule.onNodeWithText(string(R.string.recipe_trial_save)).assertDoesNotExist()
    }

    @Test
    fun `a marinade says how long to marinate`() {
        show(recipe.copy(seasoning = SeasoningSlotView(Seasoning.MARINATED, null, "Yogurt", marinate = MarinateView(4.0, 24.0))))
        scrollTo(string(R.string.recipe_seasoning_marinate_min_max, "4", "24"))

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_slot_marinade)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_marinate_min_max, "4", "24")).assertIsDisplayed()
    }

    @Test
    fun `a marinade with no maximum says only the minimum`() {
        show(recipe.copy(seasoning = SeasoningSlotView(Seasoning.MARINATED, null, "Yogurt", marinate = MarinateView(2.5, null))))
        scrollTo(string(R.string.recipe_seasoning_marinate_min, "2.5"))

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_marinate_min, "2.5")).assertIsDisplayed()
    }

    @Test
    fun `the picker lists Used before and the library with rating and readiness, then None this time`() {
        val picker = SeasoningPickerView(
            kind = Seasoning.RUBBED,
            protein = Protein.CHICKEN,
            usedBefore = listOf(
                UsedSeasoningView(SeasoningOptionView(11, "Lemon rub", Rating.UP, Bucket.READY, 0), LocalDate.of(2026, 12, 3), comesWith = true),
            ),
            library = listOf(
                LibrarySeasoningView(SeasoningOptionView(12, "Smoky rub", null, Bucket.ALMOST, 2, madeAhead = Level.FULL), suits = true),
            ),
            selected = 12,
        )
        show(RecipeDetailUiState.Loaded(rubbed, picker = picker))

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_picker_rub)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_used_before)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_comes_with_label)).assertIsDisplayed()
        composeRule.onNodeWithText("Last used Thu 3 Dec · ${string(R.string.recipe_seasoning_rated_up)}").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_ready)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_try_new)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_from_library)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_suits, "chicken")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_untried)).assertIsDisplayed()
        composeRule.onNodeWithText("Made-ahead batch · Full · With it: missing 2").assertIsDisplayed()
        // No filter switch any more, and no Ask AI until it's offered (#390).
        composeRule.onNode(isToggleable()).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_ask_ai)).assertDoesNotExist()

        composeRule.onNodeWithText("Lemon rub").performClick()
        composeRule.waitUntil(5_000) { "chooseSeasoning(11)" in calls }
        assertEquals(listOf("chooseSeasoning(11)"), calls)
    }

    @Test
    fun `the picker's None this time chooses no rub`() {
        val picker = SeasoningPickerView(Seasoning.RUBBED, null, emptyList(), emptyList(), selected = 12)
        show(RecipeDetailUiState.Loaded(rubbed, picker = picker))

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_none_rub)).assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_seasoning_none_this_time)).onLast().performClick()
        composeRule.waitUntil(5_000) { "chooseSeasoning(null)" in calls }
    }

    @Test
    fun `a glazed side's slot is its Glaze, with Change`() {
        show(recipe.copy(seasoning = SeasoningSlotView(Seasoning.GLAZED, Protein.VEGETABLES, "Honey butter glaze")))

        scrollTo(string(R.string.recipe_seasoning_slot_glaze))
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_slot_glaze)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_slot_rub)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_seasoning_change_glaze)).performClick()
        assertEquals(listOf("openPicker"), calls)
    }

    @Test
    fun `a seasoned side's slot is its Seasoning, and a dressed one's its Dressing`() {
        show(recipe.copy(seasoning = SeasoningSlotView(Seasoning.SEASONED, Protein.VEGETABLES, "Cajun rub")))
        scrollTo(string(R.string.recipe_seasoning_slot_seasoning))
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_slot_seasoning)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_seasoning_change_seasoning)).assertExists()
    }

    @Test
    fun `a dressed side's picker offers dressings that suit vegetables, rated as for mains`() {
        val picker = SeasoningPickerView(
            kind = Seasoning.DRESSED,
            protein = Protein.VEGETABLES,
            usedBefore = emptyList(),
            library = listOf(LibrarySeasoningView(SeasoningOptionView(21, "Lemon vinaigrette", null, Bucket.READY, 0), suits = true)),
            selected = 21,
        )
        show(RecipeDetailUiState.Loaded(recipe.copy(seasoning = SeasoningSlotView(Seasoning.DRESSED, Protein.VEGETABLES, "Lemon vinaigrette")), picker = picker))

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_picker_dressing)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_suits, "vegetables")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_untried)).assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_seasoning_none_this_time)).onLast().assertIsDisplayed()
    }

    @Test
    fun `a glazed side's empty picker says there are no glazes yet`() {
        val picker = SeasoningPickerView(Seasoning.GLAZED, null, emptyList(), emptyList(), selected = null)
        show(RecipeDetailUiState.Loaded(recipe.copy(seasoning = SeasoningSlotView(Seasoning.GLAZED, null, null)), picker = picker))

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_picker_glaze)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_none_glaze)).assertIsDisplayed()
    }

    @Test
    fun `Cooked it passes the rub along`() {
        var cooked: Long? = null
        composeRule.setContent {
            SousTheme {
                RecipeDetailScreen(
                    state = RecipeDetailUiState.Loaded(rubbed, seasoningId = 12),
                    actions = RecipeDetailActions(onCookedIt = { _, _, _, seasoning -> cooked = seasoning }),
                )
            }
        }
        composeRule.onNodeWithText(string(R.string.recipe_action_cooked_it)).performClick()
        assertEquals(12L, cooked)
    }

    // ---- Suggest a rub or marinade (#51) ----

    private val suggested = mutableListOf<RubBase>()

    private fun showSuggest(state: RecipeDetailUiState.Loaded, canSuggestRub: Boolean = true) {
        composeRule.setContent {
            SousTheme {
                RecipeDetailScreen(
                    state = state,
                    actions = RecipeDetailActions(
                        onSuggestRub = { suggested += it },
                        onDismissSeasoningPicker = { calls += "dismissPicker" },
                    ),
                    canSuggestRub = canSuggestRub,
                )
            }
        }
    }

    @Test
    fun `a rubbed recipe's slot offers Suggest a rub for its protein, cuisine and portions`() {
        showSuggest(RecipeDetailUiState.Loaded(rubbed, portions = 3))

        scrollTo(string(R.string.recipe_ai_rub_entry_rub))
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_entry_rub)).performClick()

        assertEquals(listOf(RubBase(SeasoningKind.RUB, Protein.CHICKEN, "Italian", portions = 3)), suggested)
    }

    @Test
    fun `a marinated recipe's slot offers Suggest a marinade`() {
        showSuggest(RecipeDetailUiState.Loaded(recipe.copy(seasoning = SeasoningSlotView(Seasoning.MARINATED, null, null))))

        scrollTo(string(R.string.recipe_ai_rub_entry_marinade))
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_entry_marinade)).performClick()

        assertEquals(SeasoningKind.MARINADE, suggested.single().kind)
    }

    @Test
    fun `a glazed, dressed or seasoned side's slot offers Suggest a glaze, dressing or seasoning (#367)`() {
        var shown by mutableStateOf(Seasoning.GLAZED)
        composeRule.setContent {
            SousTheme {
                RecipeDetailScreen(
                    state = RecipeDetailUiState.Loaded(recipe.copy(seasoning = SeasoningSlotView(shown, null, null))),
                    actions = RecipeDetailActions(onSuggestRub = { suggested += it }),
                    canSuggestRub = true,
                )
            }
        }
        listOf(
            Seasoning.GLAZED to R.string.recipe_ai_rub_entry_glaze,
            Seasoning.DRESSED to R.string.recipe_ai_rub_entry_dressing,
            Seasoning.SEASONED to R.string.recipe_ai_rub_entry_seasoning,
        ).forEach { (seasoning, entry) ->
            shown = seasoning
            scrollTo(string(entry))
            composeRule.onNodeWithText(string(entry)).performClick()
        }

        assertEquals(listOf(SeasoningKind.GLAZE, SeasoningKind.DRESSING, SeasoningKind.SEASONING), suggested.map { it.kind })
    }

    @Test
    fun `without AI, or without a seasoning, there's no Suggest`() {
        showSuggest(RecipeDetailUiState.Loaded(rubbed), canSuggestRub = false)
        scrollTo(string(R.string.recipe_seasoning_slot_rub))
        composeRule.onNodeWithText(string(R.string.recipe_ai_rub_entry_rub)).assertDoesNotExist()
    }

    @Test
    fun `an empty picker offers Suggest a rub, closing the picker`() {
        val picker = SeasoningPickerView(Seasoning.RUBBED, null, emptyList(), emptyList(), selected = null)
        showSuggest(RecipeDetailUiState.Loaded(rubbed, picker = picker))

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_none_rub)).assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_ai_rub_entry_rub)).onLast().performClick()

        assertEquals(listOf("dismissPicker"), calls)
        assertEquals(SeasoningKind.RUB, suggested.single().kind)
    }

    // ---- Nutrition ----

    private val nutrition = NutritionView(
        rows = Nutrient.entries.map { NutrientRow(it, if (it == Nutrient.CHOLESTEROL) null else 2.0, null) }
            .map { if (it.nutrient == Nutrient.SODIUM) NutrientRow(Nutrient.SODIUM, 750.0, 33) else it },
        badges = listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.CAUTION_SODIUM),
        uncounted = listOf(UncountedView("Garlic", UncountedReason.NO_NUTRITION), UncountedView("Salt", UncountedReason.TO_TASTE)),
        optional = listOf("Parsley"),
        saltToTaste = true,
        seasoningName = "Cajun rub",
    )

    @Test
    fun `the Nutrition section shows badges, amounts with percent DV, a dash for not reported, and the notes`() {
        show(recipe.copy(nutrition = nutrition))

        scrollTo(string(R.string.nutrition_salt_to_taste))
        composeRule.onNodeWithText(string(R.string.recipe_detail_nutrition)).assertExists()
        composeRule.onNodeWithText(string(R.string.nutrition_badge_high_fibre)).assertExists()
        composeRule.onNodeWithText(string(R.string.nutrition_badge_caution_sodium)).assertExists()
        composeRule.onNodeWithText(string(R.string.nutrition_per_serving_with, "Cajun rub")).assertExists()
        composeRule.onNodeWithText("750 mg").assertExists()
        composeRule.onNodeWithText(string(R.string.nutrition_percent_dv, 33)).assertExists()
        composeRule.onNodeWithText(string(R.string.nutrition_not_reported)).assertExists()
        composeRule.onNodeWithText("Incomplete — 2 ingredients not counted").assertExists()
        composeRule.onNodeWithText("Garlic · no nutrition data").assertExists()
        composeRule.onNodeWithText("Salt · to taste").assertExists()
        composeRule.onNodeWithText(string(R.string.nutrition_optional_not_included, "Parsley")).assertExists()
        composeRule.onNodeWithText(string(R.string.nutrition_salt_to_taste)).assertExists()
    }

    @Test
    fun `with no nutrition data, one line and the lines not counted instead of rows`() {
        show(recipe.copy(nutrition = nutrition.copy(rows = emptyList(), badges = emptyList(), optional = emptyList(), saltToTaste = false)))

        scrollTo(string(R.string.nutrition_no_data))
        composeRule.onNodeWithText(string(R.string.nutrition_no_data)).assertExists()
        composeRule.onNodeWithText("2 ingredients not counted").assertExists()
        composeRule.onNodeWithText("Garlic · no nutrition data").assertExists()
        composeRule.onNodeWithText(string(R.string.nutrient_calories)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.nutrition_badge_high_fibre)).assertDoesNotExist()
    }

    // ---- Ask for a substitute (#50) ----

    private val missingSalsa = DetailLine(
        8, "100 ml salsa verde", "Salsa", LineStatusView.Missing, false, needsThaw = false, reserved = emptyList(),
        canAskForSubstitute = true,
    )

    @Test
    fun `a missing line offers Ask for a substitute only while AI can suggest`() {
        var ai by mutableStateOf(false)
        composeRule.setContent {
            SousTheme {
                RecipeDetailScreen(
                    state = RecipeDetailUiState.Loaded(recipe.copy(lines = listOf(missingSalsa)), aiSubstitutes = ai),
                    actions = RecipeDetailActions(onAskSubstitute = { calls += "ask($it)" }),
                )
            }
        }
        scrollTo("100 ml salsa")
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_ask)).assertDoesNotExist()

        ai = true
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_ask)).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("ask(8)"), calls)
    }

    @Test
    fun `while asking the sheet shows the model at work, and Cancel stops it`() {
        show(RecipeDetailUiState.Loaded(recipe), aiSheet = AiSubstituteSheet.Asking(8, "salsa", "Gemini Nano"))

        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_title, "salsa")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_asking, "Gemini Nano")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.ai_wait_on_device)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("cancelAsk"), calls)
    }

    @Test
    fun `each suggestion shows its amounts, what they replace and its note, to use this time or save`() {
        val suggestions = listOf(
            AiSuggestionView("1 cup milk + 1 tbsp lemon juice", "1 cup buttermilk", "a little thinner"),
            AiSuggestionView("1 cup plain yogurt", "1 cup buttermilk", null),
        )
        show(RecipeDetailUiState.Loaded(recipe), aiSheet = AiSubstituteSheet.Suggestions(8, "buttermilk", suggestions))

        composeRule.onNodeWithText("1 cup milk + 1 tbsp lemon juice").assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_ai_substitute_for, "1 cup buttermilk")).assertCountEquals(2)
        composeRule.onNodeWithText("a little thinner").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_disclaimer)).assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_ai_substitute_use))[1].performClick()
        composeRule.onAllNodesWithText(string(R.string.recipe_ai_substitute_save))[0].performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("useSuggestion(1)", "saveSuggestion(0)"), calls)
    }

    @Test
    fun `none in stock says so, and a failure offers Try again`() {
        var sheet: AiSubstituteSheet by mutableStateOf(AiSubstituteSheet.NoneInStock(8, "salsa"))
        composeRule.setContent {
            SousTheme {
                RecipeDetailScreen(
                    state = RecipeDetailUiState.Loaded(recipe),
                    actions = RecipeDetailActions(onCancelAsk = { calls += "cancelAsk" }, onRetryAsk = { calls += "retryAsk" }),
                    aiSheet = sheet,
                )
            }
        }
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_none, "salsa")).assertIsDisplayed()

        sheet = AiSubstituteSheet.Failed(8, "salsa")
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_try_again)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_close)).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("retryAsk", "cancelAsk"), calls)
    }
}
