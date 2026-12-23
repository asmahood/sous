package com.asmahood.sous.ui.plan

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.SkipReason
import com.asmahood.sous.data.week.SkippedSession
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.recipes.LibrarySeasoningView
import com.asmahood.sous.ui.recipes.SeasoningOptionView
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class SlotDetailSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<Any>()

    private val actions = SlotDetailActions(
        onCookNow = { calls += "cookNow" to it },
        onStartCooking = { calls += "startCooking" to it },
        onOpenRecipe = { recipe, meal -> calls += "recipe" to (recipe to meal) },
        onOpenSlot = { calls += "slot" to it },
        onPickSwap = { calls += "pickSwap" to it },
        onPickerQueryChange = { calls += "query" to it },
        onDismissPicker = { calls += "dismissPicker" },
        onSwap = { calls += "swap" to it },
        onMove = { calls += "move" to it },
        onSetPortions = { calls += "portions" to it },
        onSkipMeal = { calls += "skipMeal" },
        onRemove = { calls += "remove" },
        onSkipSlot = { calls += "skipSlot" },
        onClearSkip = { calls += "clearSkip" },
        onUnassign = { calls += "unassign" },
        onAddMeal = { calls += "addMeal" to it },
        onComposeMeal = { calls += "compose" to it },
        onAssignLeftovers = { calls += "assign" to it },
        onSuggest = { slot, recipe -> calls += "suggest" to (slot to recipe) },
        onSetBuyOriginal = { ingredient, buy -> calls += "buyOriginal" to (ingredient to buy) },
        onOpenSeasoningPicker = { calls += if (it == 11L) "openSeasoning(side)" else "openSeasoning" },
        onChooseSeasoning = { calls += "chooseSeasoning" to it },
        onDismissTooLate = { calls += "dismissTooLate" },
        onTooLateOtherMarinade = { calls += "otherMarinade" },
        onSetSlotPortions = { calls += "slotPortions" to (it ?: "default") },
        onScaleCook = { calls += "scaleCook" },
        onDismissSlotPortionsPrompt = { calls += "dismissPrompt" },
    )

    private val week = WeekUi(
        0,
        TODAY,
        (0L until 7L).map { DayUi(TODAY.plusDays(it), emptyList(), SlotUi.Empty(ref(it, LUNCH)), SlotUi.Empty(ref(it, DINNER))) },
    )

    private fun show(
        detail: SlotDetailUi,
        picker: RecipePickerUi? = null,
        message: PlanMessage? = null,
        seasoningPicker: SeasoningPickerView? = null,
        tooLate: TooLateUi? = null,
        slotPortionsPrompt: SlotPortionsPrompt? = null,
    ) {
        composeRule.setContent {
            SousTheme {
                PlanScreen(
                    state = PlanUiState.Week(
                        TODAY,
                        listOf(week),
                        detail = detail,
                        picker = picker,
                        seasoningPicker = seasoningPicker,
                        tooLate = tooLate,
                        slotPortionsPrompt = slotPortionsPrompt,
                    ),
                    onSlotClick = {},
                    onToggleEarlier = {},
                    actions = actions,
                    message = message,
                )
            }
        }
    }

    private fun cook(
        ref: SlotRef = ref(0, DINNER),
        cooked: Boolean = false,
        canCookNow: Boolean = true,
        missing: List<MissingUi> = emptyList(),
        bucket: Bucket? = Bucket.READY,
        substitutes: List<SubstituteUi> = emptyList(),
        pairing: PairingUi? = null,
        slotPortions: SlotPortionsUi? = null,
        pairings: List<PairingUi> = listOfNotNull(pairing),
    ) = SlotDetailUi.Cook(
        ref = ref,
        mealId = 1,
        dishes = listOf(DishUi(10, 100, "Chili", DishRole.MAIN), DishUi(11, null, "Rice", DishRole.SIDE)),
        portions = 6,
        eatsHere = null,
        cooked = cooked,
        leftoverSlots = listOf(ref(1, LUNCH)),
        unassigned = 3,
        bucket = bucket,
        missing = missing,
        canCookNow = canCookNow,
        moveTargets = listOf(ref(3, DINNER)),
        substitutes = substitutes,
        pairings = pairings,
        slotPortions = slotPortions,
    )

    @Test
    fun `a planned meal shows its dishes, portions, leftovers, bucket and what's missing`() {
        show(cook(missing = listOf(MissingUi.Short("Chicken", "300 g"), MissingUi.Out("Olive oil")), bucket = Bucket.ALMOST))

        composeRule.onNodeWithText("Today · Dinner").assertIsDisplayed()
        composeRule.onNodeWithText("Chili with Rice").assertIsDisplayed()
        composeRule.onNodeWithText("Cooks 6 portions").assertIsDisplayed()
        composeRule.onNodeWithText("Leftovers: tomorrow’s lunch").assertIsDisplayed()
        composeRule.onNodeWithText("Almost").assertIsDisplayed()
        composeRule.onNodeWithText("Chicken: 300 g short").assertIsDisplayed()
        composeRule.onNodeWithText("Olive oil: out").assertIsDisplayed()
        composeRule.onNodeWithText("Recipe deleted").assertIsDisplayed()
    }

    @Test
    fun `a planned meal's substitutes offer the original, and a bought one offers the substitute back`() {
        show(
            cook(
                substitutes = listOf(
                    SubstituteUi(5, "shallot", "onion", boughtOriginal = false),
                    SubstituteUi(6, "lemon", "lime", boughtOriginal = true),
                ),
            ),
        )

        composeRule.onNodeWithText("Substitutes").assertIsDisplayed()
        composeRule.onNodeWithText("Use onion instead of shallot").assertIsDisplayed()
        composeRule.onNodeWithText("Buying lemon instead of lime").assertIsDisplayed()
        composeRule.onNodeWithText("Buy shallot instead").performClick()
        composeRule.onNodeWithText("Use lime").performClick()

        assertEquals(listOf<Any>("buyOriginal" to (5L to true), "buyOriginal" to (6L to false)), calls)
    }

    @Test
    fun `a rubbed meal's pairing row opens the picker`() {
        show(cook(pairing = PairingUi(Seasoning.RUBBED, 100, 310, "Cajun rub", null)))

        composeRule.onNodeWithText("Rub: Cajun rub").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Change the rub").performClick()

        assertEquals(listOf<Any>("openSeasoning"), calls)
    }

    @Test
    fun `a side's glaze row sits under the side and its Change opens the side's picker`() {
        show(
            cook(
                pairings = listOf(
                    PairingUi(Seasoning.RUBBED, 100, 310, "Cajun rub", null, dishId = 10),
                    PairingUi(Seasoning.GLAZED, 200, 330, "Honey glaze", Protein.VEGETABLES, dishId = 11, forDishId = 11),
                ),
            ),
        )

        val rice = composeRule.onNodeWithText("Rice").getUnclippedBoundsInRoot().top
        val glaze = composeRule.onNodeWithText("Glaze: Honey glaze").assertIsDisplayed().getUnclippedBoundsInRoot().top
        assertTrue(glaze > rice)
        composeRule.onNodeWithContentDescription("Change the glaze").performClick()

        assertEquals(listOf<Any>("openSeasoning(side)"), calls)
    }

    @Test
    fun `a planned dressed side without one says No dressing, with Choose (#389)`() {
        show(cook(pairings = listOf(PairingUi(Seasoning.DRESSED, 200, null, null, null, dishId = 11, forDishId = 11))))

        composeRule.onNodeWithText("No dressing").assertIsDisplayed()
        composeRule.onNodeWithText("Choose").assertIsDisplayed()
        composeRule.onNodeWithText("Dressing: None this time").assertDoesNotExist()
    }

    @Test
    fun `a marinated meal without one says None this time, and a cooked one can't change it`() {
        show(cook(cooked = true, bucket = null, pairing = PairingUi(Seasoning.MARINATED, 100, null, null, null)))

        composeRule.onNodeWithText("Marinade: None this time").assertIsDisplayed()
        composeRule.onAllNodesWithText("Change").assertCountEquals(0)
    }

    @Test
    fun `the seasoning picker opens over the sheet`() {
        show(
            cook(pairing = PairingUi(Seasoning.RUBBED, 100, 310, "Cajun rub", null)),
            seasoningPicker = SeasoningPickerView(
                kind = Seasoning.RUBBED,
                protein = null,
                usedBefore = emptyList(),
                library = listOf(LibrarySeasoningView(SeasoningOptionView(311, "Jerk rub", null, Bucket.READY, 0), suits = true)),
                selected = 310,
            ),
        )

        composeRule.onNodeWithText("Choose a rub").assertIsDisplayed()
        composeRule.onNodeWithText("Jerk rub").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf<Any>("chooseSeasoning" to 311L), calls)
    }

    @Test
    fun `the too-late warning offers another day, another marinade or keeping it`() {
        val tooLate = TooLateUi("Teriyaki marinade", 12.0, ref(0, DINNER))
        show(cook(pairing = PairingUi(Seasoning.MARINATED, 100, 320, "Teriyaki marinade", null)), tooLate = tooLate)

        composeRule.onNodeWithText("Too late to marinate").assertIsDisplayed()
        composeRule.onNodeWithText("Teriyaki marinade needs 12 h before tonight, and there isn’t time now.").assertIsDisplayed()
        composeRule.onNodeWithText("Another marinade").performClick()
        composeRule.onNodeWithText("Keep it").performClick()
        composeRule.onNodeWithText("Another day").performClick()

        assertEquals(listOf<Any>("otherMarinade", "dismissTooLate", "dismissTooLate"), calls)
        // Another day opens the Move dialog.
        composeRule.onNodeWithText("Move to").assertIsDisplayed()
    }

    @Test
    fun `cook now, opening a recipe and swapping call through`() {
        show(cook())

        composeRule.onNodeWithText("Cook now").performClick()
        composeRule.onNodeWithText("Chili").performClick()
        composeRule.onNodeWithContentDescription("Swap Rice").performClick()

        assertEquals(listOf<Any>("cookNow" to 1L, "recipe" to (100L to 1L), "pickSwap" to 11L), calls)
    }

    @Test
    fun `start cooking opens cook mode for the meal`() {
        show(cook())

        composeRule.onNodeWithText("Start cooking").performClick()

        assertEquals(listOf<Any>("startCooking" to 1L), calls)
    }

    @Test
    fun `cook now and start cooking are only offered today`() {
        show(cook(ref = ref(1, DINNER), canCookNow = false))
        composeRule.onNodeWithText("Cook now").assertDoesNotExist()
        composeRule.onNodeWithText("Start cooking").assertDoesNotExist()
        composeRule.onNodeWithText("Move").assertIsDisplayed()
    }

    @Test
    fun `a cooked meal has no plan actions`() {
        show(cook(cooked = true, canCookNow = false, bucket = null))

        composeRule.onNodeWithText("Cooked").assertIsDisplayed()
        composeRule.onNodeWithText("Start cooking").assertDoesNotExist()
        composeRule.onNodeWithText("Chili").performClick()
        assertEquals(listOf<Any>("recipe" to (100L to null)), calls)
        composeRule.onNodeWithText("Move").assertDoesNotExist()
        composeRule.onNodeWithText("Remove").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Swap Chili").assertDoesNotExist()
    }

    @Test
    fun `portions are changed with a stepper`() {
        show(cook())

        composeRule.onNodeWithText("Change portions cooked").performClick()
        composeRule.onNodeWithContentDescription("Fewer portions").performClick()
        composeRule.onNodeWithContentDescription("Fewer portions").performClick()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf<Any>("portions" to 4), calls)
    }

    // ---- Portions eaten at a slot (#39) ----

    @Test
    fun `an empty slot's portions start at the default, with no reset`() {
        show(SlotDetailUi.Empty(ref(2, DINNER), portions = 2, slotPortions = SlotPortionsUi(2, 2, overridden = false)))

        composeRule.onNodeWithText("Portions here: 2").assertIsDisplayed()
        composeRule.onNodeWithText("Default").assertIsDisplayed()
        composeRule.onNodeWithText("Portions here: 2").performClick()
        composeRule.onNodeWithText("Portions eaten here").assertIsDisplayed()
        composeRule.onNodeWithText("Default: 2").assertIsDisplayed()
        composeRule.onNodeWithText("Reset to default").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("More portions").performClick()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf<Any>("slotPortions" to 3), calls)
    }

    @Test
    fun `an overridden slot says its default and can be reset`() {
        show(SlotDetailUi.Empty(ref(2, DINNER), portions = 6, slotPortions = SlotPortionsUi(6, 2, overridden = true)))

        composeRule.onNodeWithText("Default is 2").assertIsDisplayed()
        composeRule.onNodeWithText("Portions here: 6").performClick()
        composeRule.onNodeWithText("Reset to default").performClick()

        assertEquals(listOf<Any>("slotPortions" to "default"), calls)
        composeRule.onNodeWithText("Portions eaten here").assertDoesNotExist()
    }

    @Test
    fun `a planned meal sets the portions eaten here apart from those it cooks`() {
        show(cook(slotPortions = SlotPortionsUi(2, 2, overridden = false)))

        composeRule.onNodeWithText("Eaten here: 2").performClick()
        composeRule.onNodeWithContentDescription("More portions").performClick()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf<Any>("slotPortions" to 3), calls)
    }

    @Test
    fun `a leftovers slot shows the meal's unassigned portions and sets its own`() {
        show(
            SlotDetailUi.Leftovers(
                ref(1, LUNCH), 1, listOf("Chili"), SessionRef.Slot(ref(0, DINNER)), portions = 2, unassigned = 1,
                slotPortions = SlotPortionsUi(2, 1, overridden = true),
            ),
        )

        composeRule.onNodeWithText("1 portion unassigned").assertIsDisplayed()
        composeRule.onNodeWithText("Portions here: 2").performClick()
        composeRule.onNodeWithContentDescription("Fewer portions").performClick()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf<Any>("slotPortions" to 1), calls)
    }

    @Test
    fun `the scale prompt offers to cook what's eaten, naming the slots otherwise short`() {
        show(
            cook(slotPortions = SlotPortionsUi(6, 2, overridden = true)),
            slotPortionsPrompt = SlotPortionsPrompt.ScaleCook(ref(0, DINNER), 1, cooks = 6, eaten = 7, uncovered = listOf(ref(1, LUNCH))),
        )

        composeRule.onNodeWithText("Cook 7 portions instead of 6?").assertIsDisplayed()
        composeRule.onNodeWithText("7 are eaten here and in its leftover slots.").assertIsDisplayed()
        composeRule.onNodeWithText("Otherwise its leftovers won’t cover tomorrow’s lunch.").assertIsDisplayed()
        composeRule.onNodeWithText("Keep 6").performClick()
        composeRule.onNodeWithText("Cook 7").performClick()

        assertEquals(listOf<Any>("dismissPrompt", "scaleCook"), calls)
    }

    @Test
    fun `the leftovers warning names the slots no longer covered`() {
        show(
            SlotDetailUi.Leftovers(ref(1, LUNCH), 1, listOf("Chili", "Rice"), SessionRef.Slot(ref(0, DINNER)), portions = 3),
            slotPortionsPrompt = SlotPortionsPrompt.Uncovered(ref(1, LUNCH), listOf("Chili", "Rice"), listOf(ref(2, LUNCH), ref(3, LUNCH))),
        )

        composeRule.onNodeWithText("Not enough leftovers").assertIsDisplayed()
        composeRule.onNodeWithText("There aren’t enough leftovers of Chili with Rice for ${day(2)} lunch and ${day(3)} lunch.").assertIsDisplayed()
        composeRule.onNodeWithText("OK").performClick()

        assertEquals(listOf<Any>("dismissPrompt"), calls)
    }

    @Test
    fun `a failed save says so`() {
        show(cook(), message = PlanMessage.SaveFailed)

        composeRule.onNodeWithText("Couldn’t change the plan. Try again.").assertIsDisplayed()
    }

    @Test
    fun `moving picks an empty slot`() {
        show(cook())

        composeRule.onNodeWithText("Move").performClick()
        composeRule.onNodeWithText("Move to").assertIsDisplayed()
        composeRule.onNodeWithText(dayTitle(3, "Dinner")).performClick()

        assertEquals(listOf<Any>("move" to ref(3, DINNER)), calls)
    }

    @Test
    fun `skip and remove are confirmed, naming the leftovers they empty`() {
        show(cook())

        composeRule.onNodeWithText("Skip").performClick()
        composeRule.onNodeWithText("Skip tonight?").assertIsDisplayed()
        composeRule.onNodeWithText("Its leftovers on tomorrow’s lunch will be emptied too.").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Skip").performClick()
        composeRule.onNodeWithText("Skip tonight?").assertIsDisplayed()
        composeRule.onAllNodesWithText("Skip").let { it[it.fetchSemanticsNodes().size - 1].performClick() }

        composeRule.onNodeWithText("Remove").performClick()
        composeRule.onNodeWithText("Remove Chili with Rice?").assertIsDisplayed()
        composeRule.onAllNodesWithText("Remove").let { it[it.fetchSemanticsNodes().size - 1].performClick() }

        assertEquals(listOf<Any>("skipMeal", "remove"), calls)
    }

    @Test
    fun `the recipe picker searches and swaps`() {
        show(
            cook(),
            picker = RecipePickerUi(10, DishRole.MAIN, "", listOf(RecipeOptionUi(101, "Beef stew", Bucket.READY), RecipeOptionUi(102, "Bean chili", null))),
        )

        composeRule.onNodeWithText("Swap the main").assertIsDisplayed()
        composeRule.onNodeWithText("Ready").assertIsDisplayed()
        composeRule.onNodeWithText("Search recipes").performTextInput("be")
        composeRule.onNodeWithText("Beef stew").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf<Any>("query" to "be", "swap" to 101L, "dismissPicker"), calls)
    }

    @Test
    fun `a leftovers slot opens its session and unassigns`() {
        show(SlotDetailUi.Leftovers(ref(1, LUNCH), 1, listOf("Chili", "Rice"), SessionRef.Slot(ref(0, DINNER)), portions = 1))

        composeRule.onNodeWithText("Chili with Rice").assertIsDisplayed()
        composeRule.onNodeWithText("1 portion").assertIsDisplayed()
        composeRule.onNodeWithText("From tonight").performClick()
        composeRule.onNodeWithText("Unassign leftovers").performClick()

        assertEquals(listOf<Any>("slot" to ref(0, DINNER), "unassign"), calls)
    }

    @Test
    fun `a skip slot can be cleared`() {
        show(SlotDetailUi.Skip(ref(2, DINNER)))
        composeRule.onNodeWithText("Clear skip").performClick()

        assertEquals(listOf<Any>("clearSkip"), calls)
    }

    @Test
    fun `an empty slot can be skipped`() {
        show(SlotDetailUi.Empty(ref(2, LUNCH), portions = 1))

        composeRule.onNodeWithText("Nothing planned").assertIsDisplayed()
        composeRule.onNodeWithText("Skip this slot").performClick()

        assertEquals(listOf<Any>("skipSlot"), calls)
    }

    @Test
    fun `an empty slot opens Add meal`() {
        show(SlotDetailUi.Empty(ref(2, LUNCH), portions = 1))

        composeRule.onNodeWithText("Add meal").performClick()

        assertEquals(listOf<Any>("addMeal" to ref(2, LUNCH)), calls)
    }

    @Test
    fun `an empty slot opens Compose a meal for it`() {
        show(SlotDetailUi.Empty(ref(2, LUNCH), portions = 1))

        composeRule.onNodeWithText("Compose a meal").performClick()

        assertEquals(listOf<Any>("compose" to ref(2, LUNCH)), calls)
    }

    @Test
    fun `an empty slot lists leftovers to assign`() {
        show(
            SlotDetailUi.Empty(
                ref(2, LUNCH),
                portions = 1,
                leftovers = listOf(
                    LeftoverOptionUi(1, "Chili & Rice", 2, TODAY.plusDays(3), frozen = true, toCook = false),
                    LeftoverOptionUi(2, "Lasagne", 1, null, frozen = false, toCook = true),
                ),
            ),
        )

        composeRule.onNodeWithText("Leftovers").assertIsDisplayed()
        composeRule.onNodeWithText("2 portions").assertIsDisplayed()
        composeRule.onNodeWithText("Good until ${shortDay(3)} · Frozen").assertIsDisplayed()
        composeRule.onNodeWithText("Not cooked yet").assertIsDisplayed()
        composeRule.onNodeWithText("Lasagne").performClick()

        assertEquals(listOf<Any>("assign" to 2L), calls)
    }

    @Test
    fun `an empty slot suggests mains with their bucket and reason chips, opening Add meal`() {
        show(
            SlotDetailUi.Empty(
                ref(2, DINNER),
                portions = 2,
                suggestions = listOf(
                    SuggestionUi(
                        100, "Chicken curry", Bucket.READY,
                        listOf(ReasonUi.UsesSoon("chicken", UseByLabel.of(TODAY.plusDays(1), TODAY)), ReasonUi.NotMadeIn(3)),
                    ),
                    SuggestionUi(
                        101, "Beef stew", Bucket.ALMOST, listOf(ReasonUi.NeverTried, ReasonUi.OverTime(90, weekend = false)),
                        badges = listOf(NutritionBadge.HIGH_IRON, NutritionBadge.CAUTION_SODIUM),
                    ),
                    SuggestionUi(102, "Pasta", Bucket.NEEDS_SHOPPING, badges = listOf(NutritionBadge.HIGH_FIBRE)),
                ),
            ),
        )

        composeRule.onNodeWithText("Suggestions for 2 portions").assertIsDisplayed()
        composeRule.onNodeWithText("Uses chicken · expires tomorrow").assertIsDisplayed()
        composeRule.onNodeWithText("Not made in 3 weeks").assertIsDisplayed()
        composeRule.onNodeWithText("Never tried").assertIsDisplayed()
        composeRule.onNodeWithText("1 h 30 min on a weeknight").assertIsDisplayed()
        composeRule.onNodeWithText("High in iron", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("⚠ High in sodium", useUnmergedTree = true).assertIsDisplayed()
        // Badges alone still show, without reason chips.
        composeRule.onNodeWithText("High in fibre", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Ready").assertIsDisplayed()
        composeRule.onNodeWithText("Beef stew").performClick()

        assertEquals(listOf<Any>("suggest" to (ref(2, DINNER) to 101L)), calls)
    }

    @Test
    fun `an empty slot with nothing to offer has no sections`() {
        show(SlotDetailUi.Empty(ref(2, LUNCH), portions = 1))

        composeRule.onAllNodesWithText("Leftovers").assertCountEquals(0)
        composeRule.onAllNodesWithText("Suggestions", substring = true).assertCountEquals(0)
    }

    @Test
    fun `assigned leftovers show a snackbar`() {
        show(SlotDetailUi.Skip(ref(2, DINNER)), message = PlanMessage.LeftoversAssigned("Chili", ref(1, LUNCH)))

        composeRule.onNodeWithText("Chili leftovers planned for tomorrow’s lunch").assertIsDisplayed()
    }

    @Test
    fun `leftovers that can't fill the slot say so`() {
        show(SlotDetailUi.Skip(ref(2, DINNER)), message = PlanMessage.LeftoversUnavailable)

        composeRule.onNodeWithText("Those leftovers can’t fill this slot any more").assertIsDisplayed()
    }

    @Test
    fun `a meal added shows a snackbar with its leftover slots`() {
        show(SlotDetailUi.Empty(ref(2, LUNCH), portions = 1), message = PlanMessage.MealAdded(listOf("Chili", "Rice"), ref(0, DINNER), listOf(ref(1, LUNCH), ref(2, LUNCH))))

        composeRule.onNodeWithText(
            "Chili with Rice planned for tonight · leftovers on tomorrow’s lunch and ${day(2)} lunch",
        ).assertIsDisplayed()
    }

    @Test
    fun `an accepted week says what was added, skipped and kept`() {
        val accepted = WeekAccepted(
            sessions = 2,
            skipped = listOf(SkippedSession(TODAY.plusDays(2), SkipReason.DINNER_TAKEN), SkippedSession(TODAY, SkipReason.RECIPE_GONE)),
            keptSlots = listOf(ref(1, LUNCH)),
        )
        show(SlotDetailUi.Empty(ref(2, LUNCH), portions = 1), message = PlanMessage.WeekAccepted(accepted))

        composeRule.onNodeWithText(
            "Added 2 cook sessions to your plan · skipped ${day(2)} dinner (already planned) and tonight (recipe deleted)" +
                " · kept 1 slot already planned",
        ).assertIsDisplayed()
    }

    @Test
    fun `an accepted week with nothing written says so`() {
        show(
            SlotDetailUi.Empty(ref(2, LUNCH), portions = 1),
            message = PlanMessage.WeekAccepted(WeekAccepted(0, listOf(SkippedSession(TODAY, SkipReason.PAST)), emptyList())),
        )

        composeRule.onNodeWithText("Nothing was added to your plan · skipped tonight (now past)").assertIsDisplayed()
    }

    @Test
    fun `a plan change shows a snackbar with the leftover slots it cleared`() {
        show(cook(), message = PlanMessage.Moved(ref(1, DINNER), listOf(ref(2, LUNCH), ref(3, LUNCH))))

        composeRule.onNodeWithText(
            "Moved to tomorrow’s dinner · cleared leftovers on ${day(2)} lunch and ${day(3)} lunch",
        ).assertIsDisplayed()
    }

    private fun shortDay(days: Long) =
        TODAY.plusDays(days).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.getDefault()))

    private fun day(days: Long) = TODAY.plusDays(days).format(java.time.format.DateTimeFormatter.ofPattern("EEE", java.util.Locale.getDefault()))

    private fun dayTitle(days: Long, mealType: String) =
        "${TODAY.plusDays(days).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.getDefault()))} · $mealType"
}
