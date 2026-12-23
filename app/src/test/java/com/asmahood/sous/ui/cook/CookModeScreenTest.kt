package com.asmahood.sous.ui.cook

import android.content.Context
import android.text.format.DateFormat
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.cook.CookStep
import com.asmahood.sous.engine.cook.StepDuration
import com.asmahood.sous.engine.cook.StepDurations
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.notifications.timer.TickingClock
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.recipes.DetailLine
import com.asmahood.sous.ui.recipes.LineStatusView
import com.asmahood.sous.ui.recipes.NoteView
import com.asmahood.sous.ui.recipes.SubstituteOptionView
import com.asmahood.sous.ui.theme.SousTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cook mode's checklist, step pages, Back/Next/Done, screen-on, dish tabs, seasoning labels and
 * latest note (#47 AC1, AC2, AC3, AC5, AC6, AC7).
 */
@RunWith(SousTestRunner::class)
class CookModeScreenTest {

    @get:Rule(order = 0)
    val main = MainDispatcherRule(StandardTestDispatcher())

    @get:Rule(order = 1)
    val composeRule = createComposeRule(effectContext = main.dispatcher)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val calls = mutableListOf<String>()

    private val chicken = DetailLine(1, "800 g chicken thighs", "Chicken", LineStatusView.InStock, false, false, emptyList())
    private val shallot = DetailLine(
        2,
        "2 shallots, chopped",
        "Shallot",
        LineStatusView.Substitute(SubstituteOptionView(substitutionId = 7, names = "onion", amounts = "1 onion", note = "Milder")),
        false,
        false,
        emptyList(),
    )

    private fun tab(
        steps: List<CookStep> = listOf(CookStep.Text(1, "Brown the chicken.", emptyList()), CookStep.Text(1, "Roast for 40 minutes.", emptyList())),
        page: Int = 0,
        seasonings: Map<Long, CookSeasoning> = emptyMap(),
        latestNote: NoteView? = null,
    ) = CookModeTab(
        recipeId = 1,
        name = "Garlic chicken",
        role = DishRole.MAIN,
        lines = listOf(chicken, shallot),
        steps = steps,
        seasonings = seasonings,
        latestNote = latestNote,
        page = page,
    )

    private val rice = CookModeTab(
        recipeId = 5,
        name = "Rice",
        role = DishRole.SIDE,
        lines = listOf(DetailLine(9, "150 g rice", "Rice", LineStatusView.InStock, false, false, emptyList())),
        steps = listOf(CookStep.Text(5, "Rinse the rice.", emptyList()), CookStep.Text(5, "Steam it.", emptyList())),
        seasonings = emptyMap(),
        latestNote = null,
        page = 2,
    )

    private val rub = CookSeasoning("Cajun rub", Seasoning.RUBBED)
    private val marinade = CookSeasoning("Lemon marinade", Seasoning.MARINATED)
    private val wontFit = TonightCaveat.MarinadeWontFit(marinateMinHours = 4.0, hoursUntilDinner = 1.5)
    private val note = NoteView(3, "Less salt next time.", addedOn = LocalDate.of(2026, 12, 2), cookedOn = LocalDate.of(2026, 12, 1))

    private fun loaded(tab: CookModeTab = tab(), ticked: Set<Long> = emptySet()) =
        CookModeUiState.Loaded(title = "Garlic chicken", portions = 2, tabs = listOf(tab), tab = 0, ticked = ticked)

    private fun meal(selected: Int = 0) =
        CookModeUiState.Loaded(title = "Garlic chicken & Rice", portions = 2, tabs = listOf(tab(), rice), tab = selected, ticked = emptySet())

    private var state by mutableStateOf<CookModeUiState>(CookModeUiState.Loading)

    private val actions = CookModeActions(
        onClose = { calls += "close" },
        onTickedChange = { id, ticked ->
            calls += "tick $id $ticked"
            (state as? CookModeUiState.Loaded)?.let { state = it.copy(ticked = if (ticked) it.ticked + id else it.ticked - id) }
        },
        onTabChange = { index ->
            calls += "tab $index"
            (state as? CookModeUiState.Loaded)?.let { state = it.copy(tab = index) }
        },
        onPageChange = { calls += "page $it" },
        onDone = { calls += "done" },
    )

    private fun show(initial: CookModeUiState = loaded()) {
        state = initial
        composeRule.setContent { SousTheme { CookModeScreen(state = state, actions = actions) } }
    }

    @Test
    fun `the checklist shows each line with its substitute and title`() {
        show()

        composeRule.onNodeWithText("Garlic chicken").assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.cook_mode_portions, 2, 2)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_ingredients)).assertIsDisplayed()
        composeRule.onNodeWithText("800 g chicken thighs").assertIsDisplayed()
        composeRule.onNodeWithText("2 shallots, chopped").assertIsDisplayed()
        composeRule.onNodeWithText("${string(R.string.recipe_status_substitute, "onion")} · 1 onion").assertIsDisplayed()
        composeRule.onNodeWithText("Milder").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_back)).assertDoesNotExist()
    }

    @Test
    fun `tapping a line ticks it off and tapping again ticks it back on`() {
        show()

        composeRule.onNodeWithText("800 g chicken thighs").performClick()
        composeRule.onNodeWithText("800 g chicken thighs").assertIsOn()
        composeRule.onNodeWithText("2 shallots, chopped").assertIsOff()
        composeRule.onNodeWithText("800 g chicken thighs").performClick()
        composeRule.onNodeWithText("800 g chicken thighs").assertIsOff()

        assertEquals(listOf("tick 1 true", "tick 1 false"), calls.filter { it.startsWith("tick") })
    }

    @Test
    fun `Start steps and Next go forward, Back goes back`() {
        show()

        composeRule.onNodeWithText(string(R.string.cook_mode_start_steps)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_mode_step_of, 1, 2)).assertIsDisplayed()
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_next)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_mode_step_of, 2, 2)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_back)).performClick()
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_back)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_mode_ingredients)).assertIsDisplayed()

        assertEquals(listOf("page 0", "page 1", "page 2", "page 1", "page 0"), calls.filter { it.startsWith("page") })
    }

    @Test
    fun `swiping moves between the checklist and the steps`() {
        show()

        composeRule.onRoot().performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()
        composeRule.onRoot().performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Roast for 40 minutes.").assertIsDisplayed()
        composeRule.onRoot().performTouchInput { swipeRight() }
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()

        assertEquals(listOf("page 0", "page 1", "page 2", "page 1"), calls.filter { it.startsWith("page") })
    }

    @Test
    fun `it opens on the saved page and Done on the last step opens the review`() {
        show(loaded(tab(page = 2)))

        composeRule.onNodeWithText("Roast for 40 minutes.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_next)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.cook_mode_done)).performClick()

        assertTrue("done" in calls)
    }

    @Test
    fun `steps without text are worded`() {
        show(loaded(tab(steps = listOf(CookStep.UseMadeAhead(3), CookStep.NoSteps(1)), page = 1, seasonings = mapOf(3L to marinade))))

        composeRule.onNodeWithText(string(R.string.cook_mode_use_made_ahead, "Lemon marinade")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_detail_marinade, "Lemon marinade")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_next)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_mode_no_steps)).assertIsDisplayed()
    }

    @Test
    fun `a rub cooked on its own uses its own name for its made-ahead batch`() {
        show(loaded(tab(steps = listOf(CookStep.UseMadeAhead(1)), page = 1)))

        composeRule.onNodeWithText(string(R.string.cook_mode_use_made_ahead, "Garlic chicken")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_detail_rub, "Garlic chicken")).assertDoesNotExist()
    }

    // ---- Dish tabs ----

    @Test
    fun `a single dish has no tabs`() {
        show()

        composeRule.onNodeWithText("Garlic chicken").assertIsDisplayed()
        composeRule.onNodeWithText("Rice").assertDoesNotExist()
    }

    @Test
    fun `picking a dish's tab shows its own checklist and page, and back again`() {
        show(meal())

        composeRule.onNodeWithText(string(R.string.cook_mode_ingredients)).assertIsDisplayed()
        composeRule.onNodeWithText("Rice").performClick()
        composeRule.onNodeWithText("Steam it.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_step_of, 2, 2)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_back)).performClick()
        composeRule.onNodeWithText("Rinse the rice.").assertIsDisplayed()
        composeRule.onNodeWithText("Garlic chicken").performClick()
        composeRule.onNodeWithText("800 g chicken thighs").assertIsDisplayed()

        assertEquals(listOf("tab 1", "tab 0"), calls.filter { it.startsWith("tab") })
    }

    @Test
    fun `a tab picked from the state opens on that dish's page`() {
        show(meal(selected = 1))

        composeRule.onNodeWithText("Steam it.").assertIsDisplayed()
        composeRule.onNodeWithText("800 g chicken thighs").assertDoesNotExist()
    }

    // ---- Seasoning first ----

    @Test
    fun `a rub's steps are labelled with the rub, the main's are not`() {
        val steps = listOf(CookStep.Text(2, "Mix the spices.", emptyList()), CookStep.Text(1, "Roast for 40 minutes.", emptyList()))
        show(loaded(tab(steps = steps, page = 1, seasonings = mapOf(2L to rub))))

        composeRule.onNodeWithText(string(R.string.plan_detail_rub, "Cajun rub")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_next)).performClick()
        composeRule.onNodeWithText("Roast for 40 minutes.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_detail_rub, "Cajun rub")).assertDoesNotExist()
    }

    @Test
    fun `a side's glaze, dressing or seasoning is labelled as such`() {
        val steps = listOf(CookStep.Text(2, "Warm the honey and butter.", emptyList()), CookStep.Text(1, "Roast the carrots.", emptyList()))
        show(loaded(tab(steps = steps, page = 1, seasonings = mapOf(2L to CookSeasoning("Honey butter glaze", Seasoning.GLAZED)))))
        composeRule.onNodeWithText(string(R.string.plan_detail_glaze, "Honey butter glaze")).assertIsDisplayed()
        composeRule.onNodeWithText("Glaze: Honey butter glaze").assertIsDisplayed()
    }

    @Test
    fun `a side's rub reads as its Seasoning`() {
        val steps = listOf(CookStep.Text(2, "Mix the spices.", emptyList()), CookStep.Text(1, "Roast the carrots.", emptyList()))
        show(loaded(tab(steps = steps, page = 1, seasonings = mapOf(2L to CookSeasoning("Cajun rub", Seasoning.SEASONED)))))
        composeRule.onNodeWithText("Seasoning: Cajun rub").assertIsDisplayed()
    }

    @Test
    fun `a marinade that won't fit warns on its first step only`() {
        val steps = listOf(
            CookStep.Text(4, "Whisk the lemon and oil.", emptyList(), wontFit),
            CookStep.Text(4, "Marinate the chicken.", emptyList()),
        )
        show(loaded(tab(steps = steps, page = 1, seasonings = mapOf(4L to marinade))))
        val warning = string(R.string.recipe_detail_marinade, "4", "1.5")

        composeRule.onNodeWithText(string(R.string.plan_detail_marinade, "Lemon marinade")).assertIsDisplayed()
        composeRule.onNodeWithText(warning).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_next)).performClick()
        composeRule.onNodeWithText("Marinate the chicken.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.plan_detail_marinade, "Lemon marinade")).assertIsDisplayed()
        composeRule.onNodeWithText(warning).assertDoesNotExist()
    }

    // ---- Latest note ----

    @Test
    fun `the latest note is on the checklist and the first step, dated as on the recipe`() {
        show(loaded(tab(latestNote = note)))
        val dated = string(R.string.recipe_detail_note_from_cook, "Tue 1 Dec 2026")

        composeRule.onNodeWithText(string(R.string.cook_mode_latest_note)).assertIsDisplayed()
        composeRule.onNodeWithText("Less salt next time.").assertIsDisplayed()
        composeRule.onNodeWithText(dated).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_start_steps)).performClick()
        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()
        composeRule.onNodeWithText("Less salt next time.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_next)).performClick()
        composeRule.onNodeWithText("Roast for 40 minutes.").assertIsDisplayed()
        composeRule.onNodeWithText("Less salt next time.").assertDoesNotExist()
    }

    @Test
    fun `without a note no note is shown`() {
        show()

        composeRule.onNodeWithText(string(R.string.cook_mode_latest_note)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.cook_mode_start_steps)).performClick()
        composeRule.onNodeWithText(string(R.string.cook_mode_latest_note)).assertDoesNotExist()
    }

    @Test
    fun `close leaves cook mode`() {
        show()

        composeRule.onNodeWithContentDescription(string(R.string.cook_mode_close)).performClick()

        assertEquals("close", calls.last())
    }

    @Test
    fun `the screen stays on while cook mode is shown and not after`() {
        var shown by mutableStateOf(true)
        lateinit var view: View
        state = loaded()
        composeRule.setContent {
            view = LocalView.current
            SousTheme { if (shown) CookModeScreen(state = state, actions = actions) }
        }

        composeRule.runOnIdle { assertTrue(view.keepScreenOn) }
        shown = false
        composeRule.runOnIdle { assertFalse(view.keepScreenOn) }
    }

    // ---- Step timers (#47 AC4) ----

    private val simmer = "Simmer 20 minutes."
    private val simmerDuration = StepDurations.find(simmer).single()

    private fun timerTab() = tab(
        steps = listOf(CookStep.Text(1, "Brown the chicken.", emptyList()), CookStep.Text(1, simmer, listOf(simmerDuration))),
        page = 2,
    )

    @Test
    fun `tapping a duration in a step starts a timer for it`() {
        val started = mutableListOf<Triple<Int, Int, StepDuration>>()
        state = loaded(timerTab())
        composeRule.setContent {
            SousTheme { CookModeScreen(state = state, actions = actions.copy(onStartTimer = { t, s, d -> started += Triple(t, s, d) })) }
        }

        composeRule.onNodeWithText(string(R.string.cook_mode_timer_hint)).assertIsDisplayed()
        composeRule.onNodeWithText(simmer).performFirstLinkClick()

        composeRule.runOnIdle { assertEquals(listOf(Triple(0, 1, simmerDuration)), started) }
        // No timers running: no bar.
        composeRule.onNodeWithText(string(R.string.cook_mode_timer_cancel, "Stew · 20 minutes")).assertDoesNotExist()
    }

    @Test
    fun `a step without a duration has no timer hint`() {
        show(loaded(tab(page = 1)))

        composeRule.onNodeWithText("Brown the chicken.").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_timer_hint)).assertDoesNotExist()
    }

    @Test
    fun `a running timer counts down above the steps and cancels`() {
        val cancelled = mutableListOf<Int>()
        val t0 = Instant.parse("2026-12-12T22:00:00Z")
        composeRule.mainClock.autoAdvance = false
        val start = composeRule.mainClock.currentTime
        val clock = TickingClock { t0.plusMillis(composeRule.mainClock.currentTime - start) }
        val timer = CookTimerView(7, "Stew · 20 minutes", t0.plusSeconds(1200))
        state = loaded(timerTab())
        composeRule.setContent {
            SousTheme {
                CookModeScreen(
                    state = state,
                    actions = actions.copy(onCancelTimer = { cancelled += it }),
                    timers = listOf(timer),
                    clock = clock,
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithText("Stew · 20 minutes").assertIsDisplayed()
        composeRule.onNodeWithText("20:00").assertIsDisplayed()

        composeRule.mainClock.advanceTimeBy(2_000)
        composeRule.onNodeWithText("19:58").assertIsDisplayed()

        composeRule.onNodeWithContentDescription(string(R.string.cook_mode_timer_cancel, "Stew · 20 minutes")).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(listOf(7), cancelled)
    }

    @Test
    fun `countdowns round up to the second and show hours from an hour`() {
        assertEquals("20:00", countdownText(Duration.ofSeconds(1200)))
        assertEquals("20:00", countdownText(Duration.ofMillis(1_199_001)))
        assertEquals("19:59", countdownText(Duration.ofMillis(1_199_000)))
        assertEquals("1:30:00", countdownText(Duration.ofMinutes(90)))
        assertEquals("00:00", countdownText(Duration.ofSeconds(-3)))
    }

    // ---- The Start times strip (#395) ----

    private val t0: Instant = Instant.parse("2026-12-12T22:00:00Z")

    /** The chicken (60 min) starts now, the rice (25) at 22:28, ready at 23:00, unless [shifted]. */
    private fun withStartTimes(shifted: Boolean = false, riceUnknown: Boolean = false, selected: Int = 0) = meal(selected).copy(
        startTimes = StartTimesView(
            eatAt = t0.plusSeconds(3600),
            readyAt = t0.plusSeconds(3600),
            shifted = shifted,
            dishes = listOf(
                StartTimeRow(recipeId = 1, tab = 0, name = "Garlic chicken", startAt = t0, minutes = 60, recipeMinutes = 60),
                StartTimeRow(
                    recipeId = 5,
                    tab = 1,
                    name = "Rice",
                    startAt = if (riceUnknown) t0 else t0.plusSeconds(28 * 60),
                    minutes = if (riceUnknown) null else 25,
                    recipeMinutes = if (riceUnknown) null else 25,
                    unknown = riceUnknown,
                ),
            ),
        ),
    )

    private val stripCalls = mutableListOf<String>()

    /** Shows [initial] on a clock that moves with the compose clock, which only moves when told (the strip ticks forever). */
    private fun showStrip(initial: CookModeUiState.Loaded, planWithAi: PlanWithAiView = PlanWithAiView()) {
        state = initial
        composeRule.mainClock.autoAdvance = false
        val start = composeRule.mainClock.currentTime
        val clock = TickingClock { t0.plusMillis(composeRule.mainClock.currentTime - start) }
        composeRule.setContent {
            SousTheme {
                CookModeScreen(
                    state = state,
                    actions = actions.copy(
                        onEatAtChange = { stripCalls += "eat at $it" },
                        onDishMinutesChange = { id, minutes -> stripCalls += "minutes $id $minutes" },
                        onStopCooking = { stripCalls += "stop" },
                        onPlanWithAi = { stripCalls += "plan with AI" },
                        onBackToSimpleTimes = { stripCalls += "back to simple" },
                        onAiNoticeAccept = { stripCalls += "notice accepted" },
                        onTabChange = { stripCalls += "tab $it" },
                    ),
                    clock = clock,
                    planWithAi = planWithAi,
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
    }

    /** [time] as the strip shows a clock time on this device. */
    private fun clockText(hour: Int, minute: Int): String {
        val pattern = if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm a"
        return LocalTime.of(hour, minute).format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    }

    @Test
    fun `the strip shows the ready time and each dish's start, and a dish not started yet is Later`() {
        showStrip(withStartTimes())

        composeRule.onNodeWithText(string(R.string.cook_mode_ready_at, clockText(23, 0))).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_start_now)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_start_at, clockText(22, 28), "in 28 min")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_later)).assertIsDisplayed()
    }

    @Test
    fun `when a dish's start comes it's now and no longer Later`() {
        showStrip(withStartTimes())

        composeRule.mainClock.advanceTimeBy(27 * 60_000L)
        composeRule.onNodeWithText(string(R.string.cook_mode_start_at, clockText(22, 28), "in 1 min")).assertIsDisplayed()

        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.onNodeWithText(string(R.string.cook_mode_later)).assertDoesNotExist()
        composeRule.onAllNodesWithText(string(R.string.cook_mode_start_now)).assertCountEquals(2)
    }

    @Test
    fun `an eat time that couldn't be met reads Ready about`() {
        showStrip(withStartTimes(shifted = true))

        composeRule.onNodeWithText(string(R.string.cook_mode_ready_about, clockText(23, 0))).assertIsDisplayed()
    }

    @Test
    fun `a dish with no times asks how long it takes, and the answer is its minutes`() {
        showStrip(withStartTimes(riceUnknown = true))
        val ask = string(R.string.cook_mode_start_how_long, "Rice")

        composeRule.onNodeWithText(ask).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNode(hasSetTextAction()).performTextInput("30")
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText(string(R.string.cook_mode_minutes_save)).performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("minutes 5 30"), stripCalls)
    }

    @Test
    fun `tapping a dish edits its minutes, prefilled`() {
        showStrip(withStartTimes())

        // The strip's row, above the dish tabs.
        composeRule.onAllNodesWithText("Rice")[0].performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNode(hasSetTextAction()).assertTextContains("25")
        composeRule.onNodeWithText(string(R.string.cook_mode_minutes_use_recipe)).assertDoesNotExist()
    }

    @Test
    fun `Change opens a time picker for the eat time`() {
        showStrip(withStartTimes())

        composeRule.onNodeWithText(string(R.string.cook_mode_ready_change)).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText(string(R.string.cook_mode_eat_at_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_ok)).performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("eat at 23:00"), stripCalls)
    }

    @Test
    fun `Stop cooking is in the overflow`() {
        showStrip(withStartTimes())

        composeRule.onNodeWithContentDescription(string(R.string.cook_mode_more)).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText(string(R.string.cook_mode_stop_cooking)).performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("stop"), stripCalls)
    }

    // ---- Plan it with AI (#396) ----

    /** The oven on at 22:10 (no dish), the rice started at 22:28, ready at 23:00. */
    private fun withAiPlan() = withStartTimes().let { loaded ->
        loaded.copy(
            startTimes = loaded.startTimes!!.copy(
                ai = AiPlanView(
                    readyAt = t0.plusSeconds(3600),
                    shifted = false,
                    lines = listOf(
                        AiPlanLineView(t0.plusSeconds(10 * 60), "Preheat the oven."),
                        AiPlanLineView(t0.plusSeconds(28 * 60), "Start the rice.", tab = 1, dishName = "Rice"),
                    ),
                ),
            ),
        )
    }

    @Test
    fun `Plan it with AI shows only when AI is set up, and asks`() {
        showStrip(withStartTimes(), PlanWithAiView(shown = true))

        composeRule.onNodeWithText(string(R.string.cook_mode_ai_plan)).performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("plan with AI"), stripCalls)
        composeRule.onNodeWithText(string(R.string.cook_mode_ai_failed)).assertDoesNotExist()
    }

    @Test
    fun `without AI there's no Plan it with AI`() {
        showStrip(withStartTimes())

        composeRule.onNodeWithText(string(R.string.cook_mode_ai_plan)).assertDoesNotExist()
    }

    @Test
    fun `while it asks it says so`() {
        showStrip(withStartTimes(), PlanWithAiView(shown = true, asking = true))
        composeRule.onNodeWithText(string(R.string.cook_mode_ai_asking)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_ai_plan)).assertDoesNotExist()
    }

    @Test
    fun `a failure keeps the start times and says it couldn't make a plan`() {
        showStrip(withStartTimes(), PlanWithAiView(shown = true, failed = true))

        composeRule.onNodeWithText(string(R.string.cook_mode_ai_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_ai_plan)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_start_now)).assertIsDisplayed()
    }

    @Test
    fun `a failure stays said when AI can't run any more`() {
        showStrip(withStartTimes(), PlanWithAiView(shown = false, failed = true))

        composeRule.onNodeWithText(string(R.string.cook_mode_ai_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_ai_plan)).assertDoesNotExist()
    }

    @Test
    fun `an AI plan lists its lines with clock times, and a dish's line opens its tab`() {
        showStrip(withAiPlan(), PlanWithAiView(shown = true))

        composeRule.onNodeWithText(string(R.string.cook_mode_ready_at, clockText(23, 0))).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_start_at, clockText(22, 10), "in 10 min")).assertIsDisplayed()
        val riceTime = string(R.string.cook_mode_start_at, clockText(22, 28), "in 28 min")
        composeRule.onNodeWithText(string(R.string.cook_mode_ai_line_dish, riceTime, "Rice")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.cook_mode_ai_plan)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.cook_mode_start_now)).assertDoesNotExist()
        // The rice's first line is later; the chicken has none.
        composeRule.onAllNodesWithText(string(R.string.cook_mode_later)).assertCountEquals(1)

        composeRule.onNodeWithText("Start the rice.").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("Preheat the oven.").performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("tab 1"), stripCalls)
    }

    @Test
    fun `Back to simple start times leaves the AI plan`() {
        showStrip(withAiPlan())

        composeRule.onNodeWithText(string(R.string.cook_mode_ai_back)).performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("back to simple"), stripCalls)
    }

    @Test
    fun `Gemini's notice shows when asked for, and Turn on accepts it`() {
        showStrip(withStartTimes(), PlanWithAiView(shown = true, notice = true))

        composeRule.onNodeWithText(string(R.string.gemini_notice_turn_on)).performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("notice accepted"), stripCalls)
    }

    @Test
    fun `without start times there's no strip and no overflow`() {
        show(meal())

        composeRule.onNodeWithText(string(R.string.cook_mode_ready_change)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(string(R.string.cook_mode_more)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.cook_mode_later)).assertDoesNotExist()
    }
}
