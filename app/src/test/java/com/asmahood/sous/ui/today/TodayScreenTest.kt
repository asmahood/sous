package com.asmahood.sous.ui.today

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.R
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.suggest.SUGGEST_RECIPE_BUTTON_TAG
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.usesoon.UseSoonSummary
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
// Tall enough that every section fits without scrolling the lazy list.
@Config(qualifiers = "w411dp-h2000dp")
class TodayScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val opened = mutableListOf<Long>()
    private val filters = mutableListOf<RecipeTypeFilter>()
    private val toggled = mutableListOf<Bucket>()
    private var newRecipeTaps = 0

    private var useSoonTaps = 0

    private val openedItems = mutableListOf<Long>()

    private var historyTaps = 0
    private var settingsTaps = 0
    private var askSousTaps = 0
    private var statsTaps = 0

    private val cookedIt = mutableListOf<Pair<Long, Int>>()
    private val cookedWith = mutableListOf<Long?>()

    private val addedToPlan = mutableListOf<Long>()

    private val eaten = mutableListOf<Long>()

    private val rated = mutableListOf<Pair<Long, Map<Long, Rating>>>()
    private val dismissedRatings = mutableListOf<Long>()

    private val cookedMeals = mutableListOf<Long>()
    private val startedMeals = mutableListOf<Long>()

    private val openedMealRecipes = mutableListOf<Pair<Long, Long>>()

    private val openedSuggestions = mutableListOf<Pair<Long, SlotRef>>()

    private fun show(
        state: TodayUiState,
        useSoon: UseSoonSummary? = null,
        leftovers: List<LeftoverLine> = emptyList(),
        eatBusy: Boolean = false,
        rating: RatingCard? = null,
        ratingBusy: Boolean = false,
        tonight: TonightCard? = null,
        aiSubstitutes: Boolean = false,
        suggestNew: Boolean = false,
        fontScale: Float? = null,
    ) {
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
            SousTheme {
                TodayScreen(
                    state = state,
                    useSoon = useSoon,
                    onOpenUseSoon = { useSoonTaps++ },
                    leftovers = leftovers,
                    onOpenItem = { openedItems += it },
                    onEat = { eaten += it },
                    eatBusy = eatBusy,
                    rating = rating,
                    onRate = { meal, ratings -> rated += meal to ratings },
                    onDismissRating = { dismissedRatings += it },
                    ratingBusy = ratingBusy,
                    onFilter = { filters += it },
                    onToggleExpanded = { toggled += it },
                    onOpenRecipe = { opened += it },
                    onNewRecipe = { newRecipeTaps++ },
                    onOpenHistory = { historyTaps++ },
                    onOpenStats = { statsTaps++ },
                    onOpenSettings = { settingsTaps++ },
                    onOpenAskSous = { askSousTaps++ },
                    onCookedIt = { id, portions, seasoningId ->
                        cookedIt += id to portions
                        cookedWith += seasoningId
                    },
                    onAddToPlan = { addedToPlan += it },
                    onAddMissingToList = { addedMissing += it },
                    tonight = tonight,
                    onCookedMeal = { cookedMeals += it },
                    onStartCookingMeal = { startedMeals += it },
                    onOpenMealRecipe = { id, mealId -> openedMealRecipes += id to mealId },
                    onOpenSuggestion = { id, slot -> openedSuggestions += id to slot },
                    onAskSubstitute = if (aiSubstitutes) { id, slot, line -> asked += Triple(id, slot, line) } else null,
                    onSuggestNew = if (suggestNew) { filter, portions -> suggestedNew += filter to portions } else null,
                    onCookAMeal = { cookAMealTaps++ },
                )
            }
            }
        }
    }

    private val suggestedNew = mutableListOf<Pair<RecipeTypeFilter, Int>>()
    private var cookAMealTaps = 0

    private fun text(id: Int, vararg args: Any) = composeRule.onNodeWithText(context.getString(id, *args))

    private fun card(id: Long, name: String, bucket: Bucket, minutes: Int? = null, missing: List<String> = emptyList(), caveats: List<CardCaveat> = emptyList()) =
        RecipeCard(id, name, photoPath = null, totalMinutes = minutes, bucket = bucket, missing = missing, caveats = caveats)

    private fun loaded(vararg sections: TodaySection, filter: RecipeTypeFilter = RecipeTypeFilter.MAINS) =
        TodayUiState.Loaded(portions = 4, filter = filter, sections = sections.toList())

    private val emptySections = Bucket.entries.map { TodaySection(it, emptyList(), 0, expanded = false) }

    @Test
    fun `a card says which substitutes it uses`() {
        val substituted = card(1, "Shallot pasta", Bucket.READY).copy(
            substitutes = listOf(CardSubstitute("onion", "shallot"), CardSubstitute("milk + lemon juice", "buttermilk")),
        )
        show(loaded(TodaySection(Bucket.READY, listOf(substituted), 1, expanded = false), *emptySections.drop(1).toTypedArray()))

        composeRule.onNodeWithText(
            context.getString(R.string.today_substitute, "onion", "shallot") + " · " +
                context.getString(R.string.today_substitute, "milk + lemon juice", "buttermilk"),
        ).assertIsDisplayed()
    }

    @Test
    fun `a card shows its reasons as chips, the time once, and opens with its slot`() {
        val slot = SlotRef(LocalDate.of(2026, 12, 9), MealType.DINNER)
        val reasoned = card(1, "Omelette", Bucket.READY, minutes = 15).copy(
            reasons = listOf(ReasonUi.Quick(15), ReasonUi.CoversDays(6, 3), ReasonUi.MadeRecently(4)),
        )
        show(
            loaded(TodaySection(Bucket.READY, listOf(reasoned), 1, expanded = false), *emptySections.drop(1).toTypedArray()).copy(slot = slot),
        )

        composeRule.onNodeWithText("15 min").assertIsDisplayed()
        composeRule.onAllNodesWithText("15 min", substring = true).assertCountEquals(1)
        composeRule.onNodeWithText("Makes 6 · covers 3 days").assertIsDisplayed()
        composeRule.onNodeWithText("Made 4 days ago").assertIsDisplayed()

        composeRule.onNodeWithText("Omelette").performClick()
        assertEquals(listOf(1L to slot), openedSuggestions)
        assertEquals(emptyList<Long>(), opened)
    }

    @Test
    fun `a card shows its nutrition badges beside its reasons`() {
        val badged = card(1, "Bean chili", Bucket.READY).copy(
            reasons = listOf(ReasonUi.HighIn(NutritionBadge.HIGH_FIBRE), ReasonUi.RatedUp),
            badges = listOf(NutritionBadge.HIGH_IRON, NutritionBadge.CAUTION_SODIUM),
        )
        val plain = card(2, "Omelette", Bucket.READY).copy(badges = listOf(NutritionBadge.HIGH_PROTEIN))
        show(loaded(TodaySection(Bucket.READY, listOf(badged, plain), 2, expanded = false), *emptySections.drop(1).toTypedArray()))

        listOf(
            R.string.nutrition_badge_high_iron,
            R.string.nutrition_badge_caution_sodium,
            R.string.nutrition_badge_high_protein,
            R.string.reason_high_in_fibre,
            R.string.reason_rated_up,
        ).forEach { composeRule.onNodeWithText(context.getString(it), useUnmergedTree = true).assertIsDisplayed() }
    }

    @Test
    fun `a card says which rub it was matched with`() {
        val rubbed = card(1, "Pork chops", Bucket.READY).copy(seasoning = "Cajun rub")
        show(loaded(TodaySection(Bucket.READY, listOf(rubbed), 1, expanded = false), *emptySections.drop(1).toTypedArray()))

        composeRule.onNodeWithText("with Cajun rub").assertIsDisplayed()
    }

    @Test
    fun `the top bar's History action opens History`() {
        show(TodayUiState.NoRecipes)

        composeRule.onNodeWithContentDescription(context.getString(R.string.history_title)).performClick()
        assertEquals(1, historyTaps)
    }

    @Test
    fun `the top bar's Settings action opens Settings`() {
        show(TodayUiState.NoRecipes)

        composeRule.onNodeWithContentDescription(context.getString(R.string.settings_title)).performClick()
        assertEquals(1, settingsTaps)
    }

    @Test
    fun `the top bar's Stats action opens Stats`() {
        show(TodayUiState.NoRecipes)

        composeRule.onNodeWithContentDescription(context.getString(R.string.stats_title)).performClick()
        assertEquals(1, statsTaps)
    }

    @Test
    fun `the Ask Sous button opens the chat (#353 AC1)`() {
        show(TodayUiState.NoRecipes)

        composeRule.onNodeWithContentDescription(context.getString(R.string.ask_sous_title)).performClick()
        assertEquals(1, askSousTaps)
    }

    @Test
    fun `the Ask Sous button is one named, clickable node for TalkBack (#358)`() {
        show(TodayUiState.NoRecipes)
        val label = context.getString(R.string.ask_sous_title)

        composeRule.onAllNodesWithContentDescription(label).assertCountEquals(1)
        composeRule.onNodeWithContentDescription(label).assertIsDisplayed().assertHasClickAction()
        // The visible text is hidden from semantics, so TalkBack reads the label once.
        composeRule.onAllNodesWithText(label, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w320dp-h2000dp")
    fun `the title and all three top bar actions fit a narrow screen`() {
        show(TodayUiState.NoRecipes)

        composeRule.onAllNodesWithText(context.getString(R.string.tab_today)).onFirst().assertIsDisplayed()
        listOf(R.string.history_title, R.string.stats_title, R.string.settings_title).forEach {
            composeRule.onNodeWithContentDescription(context.getString(it)).assertIsDisplayed()
        }
    }

    @Test
    fun `no recipes offers to add one`() {
        show(TodayUiState.NoRecipes)

        text(R.string.today_no_recipes_title).assertIsDisplayed()
        text(R.string.today_add_recipe).performClick()
        assertEquals(1, newRecipeTaps)
    }

    @Test
    fun `loading shows neither sections nor the empty state`() {
        show(TodayUiState.Loading)

        text(R.string.today_what_can_i_make).assertDoesNotExist()
        text(R.string.today_no_recipes_title).assertDoesNotExist()
    }

    @Test
    fun `every section shows its header and an empty line when it has nothing`() {
        show(loaded(*emptySections.toTypedArray()))

        text(R.string.today_what_can_i_make).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.today_dinner_for, 4, 4)).assertIsDisplayed()
        text(R.string.today_section_ready).assertIsDisplayed()
        text(R.string.today_section_almost).assertIsDisplayed()
        text(R.string.today_section_needs_shopping).assertIsDisplayed()
        text(R.string.today_empty_ready).assertIsDisplayed()
        text(R.string.today_empty_almost).assertIsDisplayed()
        text(R.string.today_empty_needs_shopping).assertIsDisplayed()
    }

    @Test
    fun `cards show time, missing ingredients, to-buy count and caveats`() {
        show(
            loaded(
                TodaySection(
                    Bucket.READY,
                    listOf(
                        card(
                            1,
                            "Garlic chicken",
                            Bucket.READY,
                            minutes = 75,
                            caveats = listOf(CardCaveat.Thaw(listOf("chicken thighs")), CardCaveat.Marinade(4.0, 2.25)),
                        ),
                        card(4, "Late marinade", Bucket.READY, caveats = listOf(CardCaveat.Marinade(1.5, 0.0))),
                    ),
                    2,
                    false,
                ),
                TodaySection(Bucket.ALMOST, listOf(card(2, "Risotto", Bucket.ALMOST, 35, listOf("lemon", "parsley"))), 1, false),
                TodaySection(Bucket.NEEDS_SHOPPING, listOf(card(3, "Stew", Bucket.NEEDS_SHOPPING, null, List(6) { "x$it" })), 1, false),
            ),
        )

        composeRule.onNodeWithText("Garlic chicken").assertIsDisplayed()
        composeRule.onNodeWithText("1 h 15 min").assertIsDisplayed()
        text(R.string.today_caveat_thaw, "chicken thighs").assertIsDisplayed()
        text(R.string.today_caveat_marinade, "4 h", "2 h 15 min").assertIsDisplayed()
        text(R.string.today_caveat_marinade_late, "1 h 30 min").assertIsDisplayed()
        composeRule.onNodeWithText("35 min · " + context.getString(R.string.today_missing, "lemon, parsley")).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.today_to_buy, 6, 6)).assertIsDisplayed()
    }

    @Test
    fun `tapping a card opens its recipe`() {
        show(loaded(TodaySection(Bucket.READY, listOf(card(7, "Garlic chicken", Bucket.READY)), 1, false), *emptySections.drop(1).toTypedArray()))

        composeRule.onNodeWithText("Garlic chicken").performClick()

        assertEquals(listOf(7L), opened)
    }

    @Test
    fun `a rubbed card's Cooked it cooks it with the rub the card shows (#389)`() {
        val rubbed = card(7, "Pork chops", Bucket.READY).copy(seasoning = "Cajun rub", seasoningId = 20)
        show(loaded(TodaySection(Bucket.READY, listOf(rubbed), 1, false), *emptySections.drop(1).toTypedArray()))

        composeRule.onNodeWithContentDescription(context.getString(R.string.today_cooked_it_card, "Pork chops")).performClick()

        assertEquals(listOf(7L to 4), cookedIt)
        assertEquals(listOf<Long?>(20L), cookedWith)
    }

    @Test
    fun `a card's Cooked it opens the review at dinner portions, not the recipe`() {
        show(loaded(TodaySection(Bucket.READY, listOf(card(7, "Garlic chicken", Bucket.READY)), 1, false), *emptySections.drop(1).toTypedArray()))

        composeRule.onNodeWithContentDescription(context.getString(R.string.today_cooked_it_card, "Garlic chicken")).performClick()

        assertEquals(listOf(7L to 4), cookedIt)
        assertEquals(emptyList<Long>(), opened)
    }

    @Test
    fun `a card's Add to plan opens the slot picker for its recipe, not the recipe`() {
        show(loaded(TodaySection(Bucket.READY, listOf(card(7, "Garlic chicken", Bucket.READY)), 1, false), *emptySections.drop(1).toTypedArray()))

        composeRule.onNodeWithContentDescription(context.getString(R.string.today_add_to_plan_card, "Garlic chicken")).performClick()

        assertEquals(listOf(7L), addedToPlan)
        assertEquals(emptyList<Long>(), opened)
        assertEquals(emptyList<Pair<Long, Int>>(), cookedIt)
    }

    @Test
    fun `show all and show fewer toggle the section`() {
        val cards = (1..3L).map { card(it, "Main $it", Bucket.ALMOST) }
        show(loaded(emptySections[0], TodaySection(Bucket.ALMOST, cards, 5, false), emptySections[2]))

        text(R.string.today_show_all, 5).performScrollTo().performClick()
        assertEquals(listOf(Bucket.ALMOST), toggled)
    }

    @Test
    fun `an expanded section offers show fewer`() {
        val cards = (1..5L).map { card(it, "Main $it", Bucket.ALMOST) }
        show(loaded(emptySections[0], TodaySection(Bucket.ALMOST, cards, 5, true), emptySections[2]))

        composeRule.onNodeWithText("Main 5").assertIsDisplayed()
        text(R.string.today_show_fewer).performClick()
        assertEquals(listOf(Bucket.ALMOST), toggled)
    }

    @Test
    fun `no show all when the section fits`() {
        val cards = (1..3L).map { card(it, "Main $it", Bucket.ALMOST) }
        show(loaded(emptySections[0], TodaySection(Bucket.ALMOST, cards, 3, false), emptySections[2]))

        text(R.string.today_show_all, 3).assertDoesNotExist()
    }

    @Test
    fun `the switch shows the filter and reports a change`() {
        show(loaded(*emptySections.toTypedArray(), filter = RecipeTypeFilter.MAINS))

        text(R.string.today_filter_mains).assertIsSelected()
        text(R.string.today_filter_sides).performClick()
        text(R.string.today_filter_all).performClick()

        assertEquals(listOf(RecipeTypeFilter.SIDES, RecipeTypeFilter.ALL), filters)
    }

    @Test
    @Config(qualifiers = "w360dp-h2000dp")
    fun `the type chips scroll at 360 dp, every one reachable and the selected one in view`() {
        show(loaded(*emptySections.toTypedArray(), filter = RecipeTypeFilter.DESSERTS))

        // Restored on Desserts, the last chip: it is scrolled fully into the row.
        val row = composeRule.onNodeWithTag(TODAY_TYPE_FILTER_TAG).getUnclippedBoundsInRoot()
        val desserts = text(R.string.today_filter_desserts).assertIsSelected().getUnclippedBoundsInRoot()
        assertTrue("Desserts ends at ${desserts.right}, the row at ${row.right}", desserts.right <= row.right)
        assertTrue(desserts.left >= row.left)

        text(R.string.today_filter_snacks).performClick()
        for (label in listOf(R.string.today_filter_sides, R.string.today_filter_mains)) {
            composeRule.onNodeWithTag(TODAY_TYPE_FILTER_TAG).performScrollToNode(hasText(context.getString(label)))
            text(label).performClick()
        }
        assertEquals(listOf(RecipeTypeFilter.SNACKS, RecipeTypeFilter.SIDES, RecipeTypeFilter.MAINS), filters)
    }

    @Test
    fun `a snack card is made, not planned, at its batch's servings`() {
        val balls = card(9, "Protein balls", Bucket.READY).copy(batchServings = 12)
        show(
            loaded(TodaySection(Bucket.READY, listOf(balls), 1, false), *emptySections.drop(1).toTypedArray(), filter = RecipeTypeFilter.SNACKS),
            suggestNew = true,
        )

        text(R.string.today_one_batch_each).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.today_add_to_plan_card, "Protein balls")).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(context.getString(R.string.today_made_it_card, "Protein balls")).performClick()

        assertEquals(listOf(9L to 12), cookedIt)
        assertEquals(emptyList<Long>(), opened)
    }

    /** The card's buttons, in this order, one below another down the same right edge, right of [name] (#383). */
    private fun assertStackedBeside(name: String, vararg descriptions: String) {
        val nameBounds = composeRule.onNodeWithText(name, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bounds = descriptions.map { composeRule.onNodeWithContentDescription(it).assertIsDisplayed().getUnclippedBoundsInRoot() }
        bounds.zipWithNext().forEach { (above, below) ->
            assertTrue("$below should be below $above", below.top >= above.bottom)
            assertEquals(above.left, below.left)
        }
        bounds.forEach { assertTrue("$it should be right of the name $nameBounds", it.left >= nameBounds.right) }
    }

    @Test
    fun `an Almost card stacks its three buttons down the right edge`() {
        show(loaded(*emptySections.take(1).toTypedArray(), TodaySection(Bucket.ALMOST, listOf(card(1, "Garlic chicken", Bucket.ALMOST, missing = listOf("lemon"))), 1, false), *emptySections.drop(2).toTypedArray()))

        assertStackedBeside(
            "Garlic chicken",
            context.getString(R.string.today_add_missing_card, "Garlic chicken"),
            context.getString(R.string.today_add_to_plan_card, "Garlic chicken"),
            context.getString(R.string.today_cooked_it_card, "Garlic chicken"),
        )
    }

    @Test
    fun `Ask for a substitute sits beside the stacked buttons, not below them, with the chips underneath`() {
        val chili = card(6, "Chili", Bucket.ALMOST, missing = listOf("beans")).copy(askLineId = 61, reasons = listOf(ReasonUi.RatedUp))
        show(loaded(emptySections[0], TodaySection(Bucket.ALMOST, listOf(chili), 1, false), emptySections[2]), aiSubstitutes = true)

        val ask = composeRule.onNodeWithText(context.getString(R.string.recipe_ai_substitute_ask), useUnmergedTree = true).getUnclippedBoundsInRoot()
        val name = composeRule.onNodeWithText("Chili", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val cart = composeRule.onNodeWithContentDescription(context.getString(R.string.today_add_missing_card, "Chili")).getUnclippedBoundsInRoot()
        val cooked = composeRule.onNodeWithContentDescription(context.getString(R.string.today_cooked_it_card, "Chili")).getUnclippedBoundsInRoot()
        val chip = composeRule.onNodeWithText(context.getString(R.string.reason_rated_up), useUnmergedTree = true).getUnclippedBoundsInRoot()

        assertTrue("$ask should be under the name $name", ask.top >= name.bottom)
        assertTrue("$ask should be left of the buttons $cart", ask.right <= cart.left)
        assertTrue("$ask should end by the last button $cooked", ask.bottom <= cooked.bottom)
        assertTrue("$chip should be below the buttons $cooked", chip.top >= cooked.bottom)
    }

    @Test
    fun `Ready and snack cards stack the buttons they have`() {
        val stew = card(1, "Beef stew", Bucket.READY)
        val balls = card(9, "Protein balls", Bucket.ALMOST, missing = listOf("oats")).copy(batchServings = 12)
        show(loaded(TodaySection(Bucket.READY, listOf(stew), 1, false), TodaySection(Bucket.ALMOST, listOf(balls), 1, false), *emptySections.drop(2).toTypedArray()))

        assertStackedBeside("Beef stew", context.getString(R.string.today_add_to_plan_card, "Beef stew"), context.getString(R.string.today_cooked_it_card, "Beef stew"))
        assertStackedBeside("Protein balls", context.getString(R.string.today_add_missing_card, "Protein balls"), context.getString(R.string.today_made_it_card, "Protein balls"))
        composeRule.onNodeWithContentDescription(context.getString(R.string.today_add_to_plan_card, "Protein balls")).assertDoesNotExist()
    }

    @Test
    fun `a long name at a large font keeps the buttons stacked beside it`() {
        val name = "Slow-roasted garlic and lemon chicken thighs with crispy smashed potatoes"
        show(
            loaded(*emptySections.take(1).toTypedArray(), TodaySection(Bucket.ALMOST, listOf(card(1, name, Bucket.ALMOST, minutes = 75, missing = listOf("lemon", "parsley"))), 1, false), *emptySections.drop(2).toTypedArray()),
            fontScale = 2f,
        )

        assertStackedBeside(
            name,
            context.getString(R.string.today_add_missing_card, name),
            context.getString(R.string.today_add_to_plan_card, name),
            context.getString(R.string.today_cooked_it_card, name),
        )
    }

    // Use soon card

    private val summary = UseSoonSummary(UseSoonCount(useSoon = 3, pastUseBy = 1), listOf("Spinach", "Chicken", "Chili"), more = 1)

    @Test
    fun `the use soon card shows the count and the first items, and opens use soon`() {
        show(loaded(*emptySections.toTypedArray()), summary)

        text(R.string.use_soon_title).assertIsDisplayed()
        composeRule.onNodeWithText("3 to use soon · 1 past its use-by").assertIsDisplayed()
        composeRule.onNodeWithText("Spinach, Chicken, Chili and 1 more").assertIsDisplayed().performClick()

        assertEquals(1, useSoonTaps)
    }

    @Test
    fun `the card says only the part that isn't zero, and no more when all are named`() {
        show(loaded(*emptySections.toTypedArray()), UseSoonSummary(UseSoonCount(useSoon = 1, pastUseBy = 0), listOf("Cream"), more = 0))

        composeRule.onNodeWithText("1 to use soon").assertIsDisplayed()
        composeRule.onNodeWithText("Cream").assertIsDisplayed()
    }

    @Test
    fun `no use soon card when nothing needs using soon`() {
        show(loaded(*emptySections.toTypedArray()))

        text(R.string.use_soon_title).assertDoesNotExist()
        text(R.string.today_what_can_i_make).assertIsDisplayed()
    }

    @Test
    fun `the use soon card shows above the no recipes state`() {
        show(TodayUiState.NoRecipes, summary)

        composeRule.onNodeWithText("3 to use soon · 1 past its use-by").assertIsDisplayed().performClick()
        text(R.string.today_no_recipes_title).assertIsDisplayed()
        assertEquals(1, useSoonTaps)
    }

    // Leftovers card

    private val leftovers = listOf(
        previewLeftover(7, "Chili", "3", 1),
        previewLeftover(8, "Lentil soup", "1", null),
    )

    @Test
    fun `the leftovers card lists each leftover with portions and use-by`() {
        show(loaded(*emptySections.toTypedArray()), leftovers = leftovers)

        text(R.string.kitchen_section_leftovers).assertIsDisplayed()
        composeRule.onNodeWithText("Chili").assertIsDisplayed()
        text(R.string.kitchen_portions, "3").assertIsDisplayed()
        text(R.string.kitchen_use_by_tomorrow).assertIsDisplayed()
        composeRule.onNodeWithText("Lentil soup").assertIsDisplayed()
        text(R.string.kitchen_portion_one, "1").assertIsDisplayed()
    }

    @Test
    fun `tapping a leftover opens its item`() {
        show(loaded(*emptySections.toTypedArray()), leftovers = leftovers)

        composeRule.onNodeWithText("Lentil soup").performClick()
        composeRule.onNodeWithText("Chili").performClick()

        assertEquals(listOf(8L, 7L), openedItems)
    }

    @Test
    fun `eat 1 on a leftover row eats a portion without opening it`() {
        show(loaded(*emptySections.toTypedArray()), leftovers = leftovers)

        composeRule.onNodeWithContentDescription(context.getString(R.string.today_leftovers_eat_description, "Lentil soup")).performClick()
        composeRule.onNodeWithContentDescription(context.getString(R.string.today_leftovers_eat_description, "Chili")).performClick()

        assertEquals(listOf(8L, 7L), eaten)
        assertEquals(emptyList<Long>(), openedItems)
    }

    @Test
    fun `eat 1 waits while a portion is being eaten`() {
        show(loaded(*emptySections.toTypedArray()), leftovers = leftovers, eatBusy = true)

        composeRule.onNodeWithContentDescription(context.getString(R.string.today_leftovers_eat_description, "Chili")).assertIsNotEnabled()
    }

    @Test
    fun `no leftovers card when there are none`() {
        show(loaded(*emptySections.toTypedArray()), summary)

        text(R.string.kitchen_section_leftovers).assertDoesNotExist()
        text(R.string.use_soon_title).assertIsDisplayed()
    }

    @Test
    fun `the leftovers card sits below use soon and above what can I make`() {
        show(loaded(*emptySections.toTypedArray()), summary, leftovers)

        val useSoonTop = text(R.string.use_soon_title).getUnclippedBoundsInRoot().top
        val leftoversTop = text(R.string.kitchen_section_leftovers).getUnclippedBoundsInRoot().top
        val whatTop = text(R.string.today_what_can_i_make).getUnclippedBoundsInRoot().top
        assert(useSoonTop < leftoversTop) { "Leftovers should be below Use soon" }
        assert(leftoversTop < whatTop) { "Leftovers should be above What can I make" }
    }

    @Test
    fun `the leftovers card shows above the no recipes state`() {
        show(TodayUiState.NoRecipes, leftovers = leftovers)

        composeRule.onNodeWithText("Chili").assertIsDisplayed().performClick()
        text(R.string.today_no_recipes_title).assertIsDisplayed()
        assertEquals(listOf(7L), openedItems)
    }

    // Rating card

    private val chiliCard = RatingCard(7, "Chili", RatingDish(70, "Chili"), emptyList())
    private val roastCard = RatingCard(
        mealId = 8,
        subject = "Roast chicken + Cajun rub",
        main = RatingDish(80, "Roast chicken"),
        sides = listOf(RatingDish(82, "Roast potatoes"), RatingDish(83, "Green beans")),
    )

    private fun ratingButton(id: Int, dish: String) = composeRule.onNodeWithContentDescription(context.getString(id, dish))

    @Test
    fun `the rating card asks how the meal was, above use soon`() {
        show(loaded(*emptySections.toTypedArray()), summary, rating = roastCard)

        val ratingTop = text(R.string.today_rating_title, "Roast chicken + Cajun rub").assertIsDisplayed().getUnclippedBoundsInRoot().top
        val useSoonTop = text(R.string.use_soon_title).getUnclippedBoundsInRoot().top
        assert(ratingTop < useSoonTop) { "The rating card should be above Use soon" }
    }

    @Test
    fun `a thumb rates the main`() {
        show(loaded(*emptySections.toTypedArray()), rating = chiliCard)

        ratingButton(R.string.today_rating_down, "Chili").performClick()

        assertEquals(listOf(7L to mapOf(70L to Rating.DOWN)), rated)
    }

    @Test
    fun `no Add a note once the main's recipe is gone`() {
        show(loaded(*emptySections.toTypedArray()), rating = chiliCard)

        text(R.string.today_rating_add_note).assertDoesNotExist()
    }

    @Test
    fun `dismiss closes the card`() {
        show(loaded(*emptySections.toTypedArray()), rating = chiliCard)

        composeRule.onNodeWithContentDescription(context.getString(R.string.today_rating_dismiss)).performClick()

        assertEquals(listOf(7L), dismissedRatings)
        assertTrue(rated.isEmpty())
    }

    @Test
    fun `no rate sides without sides`() {
        show(loaded(*emptySections.toTypedArray()), rating = chiliCard)

        text(R.string.today_rating_rate_sides).assertDoesNotExist()
    }

    @Test
    fun `expanding rates each dish, saving the chosen ones once the main is chosen`() {
        show(loaded(*emptySections.toTypedArray()), rating = roastCard)

        text(R.string.today_rating_rate_sides).performClick()
        composeRule.onNodeWithText("Roast potatoes").assertIsDisplayed()
        composeRule.onNodeWithText("Green beans").assertIsDisplayed()
        text(R.string.today_rating_save).assertIsNotEnabled()

        ratingButton(R.string.today_rating_meh, "Green beans").performClick()
        ratingButton(R.string.today_rating_meh, "Green beans").assertIsSelected()
        ratingButton(R.string.today_rating_up, "Green beans").assertIsNotSelected()
        text(R.string.today_rating_save).assertIsNotEnabled()
        ratingButton(R.string.today_rating_up, "Roast chicken").performClick()
        text(R.string.today_rating_save).assertIsEnabled().performClick()

        assertEquals(listOf(8L to mapOf(83L to Rating.MEH, 80L to Rating.UP)), rated)
    }

    @Test
    fun `hiding the sides keeps the choices`() {
        show(loaded(*emptySections.toTypedArray()), rating = roastCard)

        text(R.string.today_rating_rate_sides).performClick()
        ratingButton(R.string.today_rating_down, "Roast potatoes").performClick()
        text(R.string.today_rating_hide_sides).performClick()
        composeRule.onNodeWithText("Roast potatoes").assertDoesNotExist()
        text(R.string.today_rating_rate_sides).performClick()

        ratingButton(R.string.today_rating_down, "Roast potatoes").assertIsSelected()
    }

    private val rubbedCard = RatingCard(
        mealId = 9,
        subject = "Pork chops + Jerk rub",
        main = RatingDish(90, "Pork chops"),
        sides = emptyList(),
        pairing = RatingDish(91, "Pork chops + Jerk rub"),
    )

    @Test
    fun `one tap rates a rubbed main and its pairing alike`() {
        show(loaded(*emptySections.toTypedArray()), rating = rubbedCard)

        text(R.string.today_rating_title, "Pork chops + Jerk rub").assertIsDisplayed()
        ratingButton(R.string.today_rating_up, "Pork chops").performClick()

        assertEquals(listOf(9L to mapOf(90L to Rating.UP, 91L to Rating.UP)), rated)
    }

    @Test
    fun `rate separately gives the pairing its own row, saved with the main`() {
        show(loaded(*emptySections.toTypedArray()), rating = rubbedCard)

        text(R.string.today_rating_rate_sides).assertDoesNotExist()
        text(R.string.today_rating_rate_each).performClick()
        ratingButton(R.string.today_rating_up, "Pork chops").performClick()
        ratingButton(R.string.today_rating_down, "Pork chops + Jerk rub").performClick()
        text(R.string.today_rating_save).performClick()

        assertEquals(listOf(9L to mapOf(90L to Rating.UP, 91L to Rating.DOWN)), rated)
        text(R.string.today_rating_hide_each).assertIsDisplayed()
    }

    @Test
    fun `the pairing row sits between the main and the sides, and is optional`() {
        show(loaded(*emptySections.toTypedArray()), rating = roastCard.copy(pairing = RatingDish(81, "Roast chicken + Cajun rub")))

        text(R.string.today_rating_rate_each).performClick()
        val main = composeRule.onNodeWithText("Roast chicken").getUnclippedBoundsInRoot().top
        val pairing = composeRule.onNodeWithText("Roast chicken + Cajun rub").getUnclippedBoundsInRoot().top
        val side = composeRule.onNodeWithText("Roast potatoes").getUnclippedBoundsInRoot().top
        assert(main < pairing && pairing < side) { "Rows should be main, pairing, sides" }
        ratingButton(R.string.today_rating_meh, "Roast chicken").performClick()
        text(R.string.today_rating_save).performClick()

        assertEquals(listOf(8L to mapOf(80L to Rating.MEH)), rated)
    }

    @Test
    fun `the card waits while a rating is saved`() {
        show(loaded(*emptySections.toTypedArray()), rating = chiliCard, ratingBusy = true)

        ratingButton(R.string.today_rating_up, "Chili").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(context.getString(R.string.today_rating_dismiss)).assertIsNotEnabled()
    }

    @Test
    fun `the rating card shows above the no recipes state`() {
        show(TodayUiState.NoRecipes, rating = chiliCard)

        text(R.string.today_rating_title, "Chili").assertIsDisplayed()
        text(R.string.today_no_recipes_title).assertIsDisplayed()
    }

    // ---- Tonight card (#189) ----

    private val today = java.time.LocalDate.of(2026, 12, 8)

    private fun tonightCook(
        bucket: Bucket = Bucket.READY,
        missing: List<String> = emptyList(),
        mealType: com.asmahood.sous.engine.model.MealType = com.asmahood.sous.engine.model.MealType.DINNER,
        recipeId: Long? = 10,
    ) = TonightCard.Cook(
        slot = com.asmahood.sous.data.plan.SlotRef(today, mealType),
        mealId = 7,
        dishes = listOf("Garlic chicken", "Rice"),
        recipeId = recipeId,
        portions = 4,
        eatsHere = 2,
        bucket = bucket,
        missing = missing,
        thaw = emptyList(),
    )

    @Test
    fun `the tonight card sits above every other card and What can I make`() {
        show(loaded(*emptySections.toTypedArray()), summary, leftovers, rating = chiliCard, tonight = tonightCook())

        val tonightTop = text(R.string.today_tonight_dinner).getUnclippedBoundsInRoot().top
        val ratingTop = composeRule.onNodeWithText("How was", substring = true).getUnclippedBoundsInRoot().top
        val whatTop = text(R.string.today_what_can_i_make).getUnclippedBoundsInRoot().top
        assert(tonightTop < ratingTop) { "Tonight should be above the rating card" }
        assert(ratingTop < whatTop) { "What can I make stays below" }
    }

    @Test
    fun `the tonight card shows the meal, portions and bucket`() {
        show(loaded(*emptySections.toTypedArray()), tonight = tonightCook(Bucket.ALMOST, listOf("Lemon", "Parsley")))

        composeRule.onNodeWithText("Garlic chicken with Rice").assertIsDisplayed()
        composeRule.onNodeWithText("Cooks 4 portions · 2 eaten here").assertIsDisplayed()
        // The chip, and the Almost section's header.
        composeRule.onAllNodesWithText(context.getString(R.string.today_section_almost)).assertCountEquals(2)
        text(R.string.today_missing, "Lemon, Parsley").assertIsDisplayed()
    }

    @Test
    fun `cooked it opens mark as cooked for the meal, open recipe its main for the planned meal`() {
        show(loaded(*emptySections.toTypedArray()), tonight = tonightCook())

        text(R.string.today_tonight_cooked_it).performClick()
        assertEquals(listOf(7L), cookedMeals)

        text(R.string.today_tonight_open_recipe).performClick()
        assertEquals(listOf(10L to 7L), openedMealRecipes)
        assertEquals(emptyList<Long>(), opened)
    }

    @Test
    fun `start cooking opens cook mode for tonight's meal`() {
        show(loaded(*emptySections.toTypedArray()), tonight = tonightCook())

        text(R.string.today_tonight_start_cooking).performClick()

        assertEquals(listOf(7L), startedMeals)
        assertEquals(emptyList<Long>(), cookedMeals)
    }

    @Test
    fun `lunch is labelled lunch`() {
        show(loaded(*emptySections.toTypedArray()), tonight = tonightCook(mealType = com.asmahood.sous.engine.model.MealType.LUNCH))

        text(R.string.today_tonight_lunch).assertIsDisplayed()
        text(R.string.today_tonight_dinner).assertDoesNotExist()
    }

    @Test
    fun `no recipe left means no open recipe`() {
        show(loaded(*emptySections.toTypedArray()), tonight = tonightCook(recipeId = null))

        text(R.string.today_tonight_open_recipe).assertDoesNotExist()
        text(R.string.today_tonight_cooked_it).assertIsDisplayed()
    }

    @Test
    fun `leftovers tonight say where they're from and can't be marked cooked`() {
        val leftoversCard = TonightCard.Leftovers(
            slot = com.asmahood.sous.data.plan.SlotRef(today, com.asmahood.sous.engine.model.MealType.DINNER),
            mealId = 3,
            dishes = listOf("Chili"),
            recipeId = 12,
            from = com.asmahood.sous.ui.plan.SessionRef.Slot(
                com.asmahood.sous.data.plan.SlotRef(today.minusDays(1), com.asmahood.sous.engine.model.MealType.DINNER),
            ),
            portions = 2,
        )
        show(loaded(*emptySections.toTypedArray()), tonight = leftoversCard)

        composeRule.onNodeWithText("Chili").assertIsDisplayed()
        composeRule.onNodeWithText("From last night · 2 portions").assertIsDisplayed()
        text(R.string.today_tonight_cooked_it).assertDoesNotExist()
        text(R.string.today_tonight_start_cooking).assertDoesNotExist()
        text(R.string.today_tonight_open_recipe).performClick()
        assertEquals(listOf(12L), opened)
        assertEquals(emptyList<Pair<Long, Long>>(), openedMealRecipes)
    }

    @Test
    fun `no tonight card when nothing is planned`() {
        show(loaded(*emptySections.toTypedArray()))

        text(R.string.today_tonight_dinner).assertDoesNotExist()
        text(R.string.today_tonight_lunch).assertDoesNotExist()
    }

    @Test
    fun `with no recipes the tonight card still shows`() {
        show(TodayUiState.NoRecipes, tonight = tonightCook())

        text(R.string.today_tonight_dinner).assertIsDisplayed()
        text(R.string.today_no_recipes_title).assertIsDisplayed()
    }

    private val addedMissing = mutableListOf<Long>()

    @Test
    fun `an Almost card's Add missing to list adds its recipe's missing items, not opening it`() {
        show(loaded(emptySections[0], TodaySection(Bucket.ALMOST, listOf(card(6, "Chili", Bucket.ALMOST, missing = listOf("beans"))), 1, false), emptySections[2]))

        composeRule.onNodeWithContentDescription(context.getString(R.string.today_add_missing_card, "Chili")).performClick()

        assertEquals(listOf(6L), addedMissing)
        assertEquals(emptyList<Long>(), opened)
        // Add to plan stays the other way.
        composeRule.onNodeWithContentDescription(context.getString(R.string.today_add_to_plan_card, "Chili")).assertExists()
    }

    @Test
    fun `Ready cards don't offer Add missing to list`() {
        show(loaded(TodaySection(Bucket.READY, listOf(card(7, "Garlic chicken", Bucket.READY)), 1, false), *emptySections.drop(1).toTypedArray()))

        composeRule.onNodeWithContentDescription(context.getString(R.string.today_add_missing_card, "Garlic chicken")).assertDoesNotExist()
    }

    private val asked = mutableListOf<Triple<Long, SlotRef?, Long>>()

    @Test
    fun `an Almost card offers Ask for a substitute for its missing line only while AI can suggest (#50 AC1)`() {
        val chili = card(6, "Chili", Bucket.ALMOST, missing = listOf("beans")).copy(askLineId = 61)
        val state = loaded(emptySections[0], TodaySection(Bucket.ALMOST, listOf(chili), 1, false), emptySections[2])
        show(state, aiSubstitutes = true)

        text(R.string.recipe_ai_substitute_ask).performClick()

        assertEquals(listOf(Triple(6L, null, 61L)), asked)
        assertEquals(emptyList<Long>(), opened)
    }

    @Test
    @Config(qualifiers = "w360dp-h2000dp")
    fun `on a narrow phone an Almost card's Ask for a substitute fits on one line (#345)`() {
        val chili = card(6, "Chili con carne", Bucket.ALMOST, minutes = 45, missing = listOf("kidney beans")).copy(askLineId = 61)
        show(loaded(emptySections[0], TodaySection(Bucket.ALMOST, listOf(chili), 1, false), emptySections[2]), aiSubstitutes = true)

        val results = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText(context.getString(R.string.recipe_ai_substitute_ask), useUnmergedTree = true)
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        assertEquals(1, layout.lineCount)
        assertFalse(layout.isLineEllipsized(0))
    }

    @Test
    fun `without AI an Almost card has no Ask for a substitute`() {
        val chili = card(6, "Chili", Bucket.ALMOST, missing = listOf("beans")).copy(askLineId = 61)
        show(loaded(emptySections[0], TodaySection(Bucket.ALMOST, listOf(chili), 1, false), emptySections[2]))
        text(R.string.recipe_ai_substitute_ask).assertDoesNotExist()
    }

    @Test
    fun `a card with no line to ask about has no Ask for a substitute, even with AI`() {
        val stew = card(7, "Stew", Bucket.ALMOST, missing = listOf("stock"))
        show(loaded(emptySections[0], TodaySection(Bucket.ALMOST, listOf(stew), 1, false), emptySections[2]), aiSubstitutes = true)
        text(R.string.recipe_ai_substitute_ask).assertDoesNotExist()
    }

    // ---- Cook a meal (#394) ----

    @Test
    fun `What can I make offers Cook a meal, even without AI`() {
        show(loaded(*emptySections.toTypedArray()))

        composeRule.onNodeWithTag(TODAY_COOK_A_MEAL_TAG).performScrollTo().assertIsDisplayed()
        text(R.string.today_cook_a_meal).performClick()

        assertEquals(1, cookAMealTaps)
    }

    @Test
    fun `Cook a meal sits beside Suggest something new`() {
        show(loaded(*emptySections.toTypedArray()), suggestNew = true)

        val cook = composeRule.onNodeWithTag(TODAY_COOK_A_MEAL_TAG).performScrollTo().getUnclippedBoundsInRoot()
        val suggest = composeRule.onNodeWithTag(SUGGEST_RECIPE_BUTTON_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(cook.top, suggest.top)
        assertTrue(suggest.left >= cook.right)
    }

    // ---- Suggest something new (#49 AC1) ----

    @Test
    fun `What can I make offers Suggest something new for the type shown and today's portions`() {
        show(loaded(*emptySections.toTypedArray(), filter = RecipeTypeFilter.SIDES), suggestNew = true)

        composeRule.onNodeWithTag(SUGGEST_RECIPE_BUTTON_TAG).performScrollTo().performClick()

        assertEquals(listOf(RecipeTypeFilter.SIDES to 4), suggestedNew)
    }

    @Test
    fun `Snacks and Desserts offer Suggest something new too (#371)`() {
        show(loaded(*emptySections.toTypedArray(), filter = RecipeTypeFilter.SNACKS), suggestNew = true)

        composeRule.onNodeWithTag(SUGGEST_RECIPE_BUTTON_TAG).performScrollTo().performClick()

        assertEquals(RecipeTypeFilter.SNACKS, suggestedNew.single().first)
    }

    @Test
    fun `Suggest something new opens on Meal for Mains and Sides, the last kind for All, else on the snack or dessert shown (#371, #399, #406)`() {
        assertEquals(IdeaKind.MEAL, suggestKind(RecipeTypeFilter.MAINS))
        assertEquals(null, suggestKind(RecipeTypeFilter.ALL))
        assertEquals(IdeaKind.MEAL, suggestKind(RecipeTypeFilter.SIDES))
        assertEquals(IdeaKind.SNACK, suggestKind(RecipeTypeFilter.SNACKS))
        assertEquals(IdeaKind.DESSERT, suggestKind(RecipeTypeFilter.DESSERTS))
    }

    @Test
    fun `without AI there's no Suggest something new`() {
        show(loaded(*emptySections.toTypedArray()))

        composeRule.onNodeWithTag(SUGGEST_RECIPE_BUTTON_TAG).assertDoesNotExist()
    }
}
