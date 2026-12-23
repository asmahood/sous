package com.asmahood.sous.ui.cook

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiCookPlanLine
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.data.cook.CookAiPlan
import com.asmahood.sous.data.cook.CookAiPlanLine
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.cook.CookStep
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Plan it with AI (#396): the request, checking the answer, covering every dish (#405), timing it, and every way it fails. */
@RunWith(SousJUnitRunner::class)
class AiCookPlanTest {

    private val now: Instant = Instant.parse("2026-12-08T17:00:00Z")
    private val eatAt: Instant = now.plus(Duration.ofMinutes(90))
    private fun minutes(n: Long): Instant = now.plus(Duration.ofMinutes(n))

    private val dishes = mapOf("d1" to 1L, "stew" to 1L, "d2" to 5L, "rice" to 5L)

    private fun line(minutesBefore: Int, dish: String?, text: String) = AiCookPlanLine(minutesBefore, dish, text)

    // ---- validate ----

    @Test
    fun `lines about another dish or after the eat time are dropped, lines about none are kept`() {
        val plan = AiCookPlan.validate(
            listOf(
                line(60, "D1", "Brown the stew."),
                line(30, "D9", "Start the soup."),
                line(-5, "D2", "Rest the rice."),
                line(40, null, "Preheat the oven."),
                line(20, "Rice", "Start the rice."),
            ),
            dishes,
            now,
        )!!

        assertEquals(now.toEpochMilli(), plan.plannedAtMillis)
        assertEquals(
            listOf(
                CookAiPlanLine(60, "Brown the stew.", 1),
                CookAiPlanLine(40, "Preheat the oven.", null),
                CookAiPlanLine(20, "Start the rice.", 5),
            ),
            plan.lines,
        )
    }

    @Test
    fun `blank and repeated lines go, a day ahead is the limit, and at most 12 are kept, earliest first`() {
        val many = (1..15).map { line(it, null, "Step $it.") }
        val plan = AiCookPlan.validate(
            many + listOf(line(5, null, "  "), line(3, null, "step 3."), line(AiCookPlan.MAX_MINUTES_BEFORE + 1, null, "Far off."), line(AiCookPlan.MAX_MINUTES_BEFORE, null, "A day ahead.")),
            dishes,
            now,
        )!!

        assertEquals(12, plan.lines.size)
        assertEquals("A day ahead.", plan.lines.first().text)
        assertEquals(listOf(15, 14, 13), plan.lines.drop(1).take(3).map { it.minutesBefore })
        assertEquals(plan.lines.sortedByDescending { it.minutesBefore }, plan.lines)
    }

    @Test
    fun `nothing usable is no plan`() {
        assertNull(AiCookPlan.validate(emptyList(), dishes, now))
        assertNull(AiCookPlan.validate(listOf(line(10, "D7", "Who?"), line(-1, null, "Late.")), dishes, now))
    }

    // ---- cover (#405) ----

    private val plannedAt = now.toEpochMilli()

    @Test
    fun `a dish the AI left out gets its simple start time, tied to it, earliest first`() {
        val plan = AiCookPlan.cover(CookAiPlan(plannedAt, listOf(CookAiPlanLine(25, "Rice on.", 5), CookAiPlanLine(0, "Serve.", null))), startTimes)

        assertEquals(
            listOf(CookAiPlanLine(60, "Start Stew.", CookFixtures.STEW), CookAiPlanLine(25, "Rice on.", 5), CookAiPlanLine(0, "Serve.", null)),
            plan.lines,
        )
        assertEquals(plannedAt, plan.plannedAtMillis)
    }

    @Test
    fun `a made-ahead dish left out is reheated`() {
        val reheated = startTimes.copy(dishes = startTimes.dishes.map { if (it.recipeId == 5L) it.copy(madeAhead = true, startAt = minutes(80)) else it })

        val plan = AiCookPlan.cover(CookAiPlan(plannedAt, listOf(CookAiPlanLine(60, "Brown the stew.", CookFixtures.STEW))), reheated)

        assertEquals(listOf(CookAiPlanLine(60, "Brown the stew.", CookFixtures.STEW), CookAiPlanLine(10, "Reheat Rice.", 5)), plan.lines)
    }

    @Test
    fun `a plan covering every dish is unchanged, and added starts may go past 12 lines`() {
        val covered = CookAiPlan(plannedAt, listOf(CookAiPlanLine(60, "Brown the stew.", CookFixtures.STEW), CookAiPlanLine(20, "Start the rice.", 5)))
        assertEquals(covered, AiCookPlan.cover(covered, startTimes))

        val full = CookAiPlan(plannedAt, (1..12).map { CookAiPlanLine(it, "Step $it.", CookFixtures.STEW) }.reversed())
        val plan = AiCookPlan.cover(full, startTimes)
        assertEquals(13, plan.lines.size)
        assertEquals(CookAiPlanLine(25, "Start Rice.", 5), plan.lines.first())
    }

    // ---- timed ----

    @Test
    fun `a plan is timed back from the eat time`() {
        val timed = CookAiPlan(now.toEpochMilli(), listOf(CookAiPlanLine(60, "A."), CookAiPlanLine(0, "B."))).timed(eatAt)

        assertEquals(eatAt, timed.readyAt)
        assertFalse(timed.shifted)
        assertEquals(listOf(minutes(30), minutes(90)), timed.lines.map { it.first })
    }

    @Test
    fun `a plan whose first line is before it was made moves later, and is ready about that much later`() {
        val timed = CookAiPlan(now.toEpochMilli(), listOf(CookAiPlanLine(120, "A."), CookAiPlanLine(10, "B."))).timed(eatAt)

        assertTrue(timed.shifted)
        assertEquals(minutes(120), timed.readyAt)
        assertEquals(listOf(now, minutes(110)), timed.lines.map { it.first })
    }

    @Test
    fun `minutes until eating round up and stop at 0`() {
        assertEquals(90, AiCookPlan.minutesUntil(now, eatAt))
        assertEquals(1, AiCookPlan.minutesUntil(now, now.plusSeconds(1)))
        assertEquals(0, AiCookPlan.minutesUntil(now, now.minusSeconds(600)))
    }

    // ---- plan ----

    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val snapshot = CookFixtures.state().snapshot

    private val tabs = listOf(
        CookModeTab(
            recipeId = CookFixtures.STEW,
            name = "Stew",
            role = DishRole.MAIN,
            lines = emptyList(),
            steps = listOf(
                CookStep.Text(CookFixtures.RUB, "Mix the spices.", emptyList()),
                CookStep.UseMadeAhead(CookFixtures.MARINADE),
                CookStep.Text(CookFixtures.STEW, "Brown the chicken.", emptyList()),
            ),
            seasonings = mapOf(
                CookFixtures.RUB to CookSeasoning("Smoky rub", Seasoning.RUBBED),
                CookFixtures.MARINADE to CookSeasoning("Lemon marinade", Seasoning.MARINATED),
            ),
            latestNote = null,
            page = 0,
        ),
        CookModeTab(5, "Rice", DishRole.SIDE, emptyList(), listOf(CookStep.NoSteps(5)), emptyMap(), null, 0),
    )

    private val startTimes = StartTimesView(
        eatAt = eatAt,
        readyAt = eatAt,
        shifted = false,
        dishes = listOf(
            StartTimeRow(CookFixtures.STEW, 0, "Stew", minutes(30), 60, 60),
            StartTimeRow(5, 1, "Rice", minutes(65), 25, null, edited = true),
        ),
    )

    private fun cloud(initial: AiAvailability = AiAvailability.Available, tasks: Set<AiTask> = AiTask.entries.toSet()) =
        FakeAiProvider("Gemini", AiProvider.Kind.CLOUD, tasks, initial, CloudAi.GEMINI)

    private fun subject(vararg providers: AiProvider) = AiCookPlan(AiRouter(FakeSettingsRepository(Settings()), providers.toSet()), clock)

    @Test
    fun `the request sends each dish by reference, with its seasonings' steps and the minutes until eating`() = runTest {
        val provider = cloud().apply { cookPlanLines = AiResult.Success(listOf(line(60, "D1", "Brown the stew."), line(25, "d2", "Rice on."))) }

        val outcome = subject(provider).plan(tabs, startTimes, snapshot)

        val request = provider.requests.single() as CookPlanRequest
        assertEquals(90, request.minutesUntilEat)
        val (stew, rice) = request.dishes
        assertEquals("D1", stew.ref)
        assertEquals(listOf("Brown the chicken."), stew.steps)
        assertEquals(
            listOf("rub" to listOf("Mix the spices."), "marinade" to listOf("Use the batch made ahead.")),
            stew.seasonings.map { it.kind to it.steps },
        )
        assertNull(stew.enteredMinutes)
        assertEquals("D2", rice.ref)
        assertEquals(25, rice.enteredMinutes)
        assertTrue(rice.steps.isEmpty())
        val plan = (outcome as AiCookPlan.Outcome.Planned).plan
        assertEquals(listOf(CookFixtures.STEW, 5L), plan.lines.map { it.recipeId })
    }

    @Test
    fun `an answer that leaves out the main still cooks it (#405)`() = runTest {
        val provider = cloud().apply { cookPlanLines = AiResult.Success(listOf(line(25, "D2", "Rice on."), line(10, "Rice", "Make the dressing."))) }

        val plan = (subject(provider).plan(tabs, startTimes, snapshot) as AiCookPlan.Outcome.Planned).plan

        assertEquals(
            listOf(CookAiPlanLine(60, "Start Stew.", CookFixtures.STEW), CookAiPlanLine(25, "Rice on.", 5), CookAiPlanLine(10, "Make the dressing.", 5)),
            plan.lines,
        )
    }

    @Test
    fun `a failed or unreadable answer, or none usable, is Failed`() = runTest {
        val provider = cloud()
        val subject = subject(provider)

        provider.cookPlanLines = AiResult.Failed(AiFailure.BadOutput)
        assertEquals(AiCookPlan.Outcome.Failed, subject.plan(tabs, startTimes, snapshot))
        provider.cookPlanLines = AiResult.Success(listOf(line(10, "D5", "Nope.")))
        assertEquals(AiCookPlan.Outcome.Failed, subject.plan(tabs, startTimes, snapshot))
        provider.availability.value = AiAvailability.Unavailable(AiAvailability.Reason.Quota)
        assertEquals(AiCookPlan.Outcome.Failed, subject.plan(tabs, startTimes, snapshot))
    }

    @Test
    fun `no answer in time is Failed`() = runTest {
        val provider = cloud().apply { gate = CompletableDeferred() }

        val outcome = subject(provider).plan(tabs, startTimes, snapshot)

        assertEquals(AiCookPlan.Outcome.Failed, outcome)
        assertEquals(1, provider.cancelled)
    }

    @Test
    fun `Gemini's notice not accepted sends nothing`() = runTest {
        val provider = cloud(AiAvailability.NeedsConsent)

        assertEquals(AiCookPlan.Outcome.NeedsConsent, subject(provider).plan(tabs, startTimes, snapshot))
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `only a provider with the cooking plan is asked`() = runTest {
        val onDevice = FakeAiProvider("Nano", AiProvider.Kind.ON_DEVICE, setOf(AiTask.SUBSTITUTES, AiTask.RUBS))
        val provider = cloud().apply { cookPlanLines = AiResult.Success(listOf(line(0, null, "Serve."))) }

        val outcome = subject(onDevice, provider).plan(tabs, startTimes, snapshot)

        assertTrue(outcome is AiCookPlan.Outcome.Planned)
        assertTrue(onDevice.requests.isEmpty())
        assertEquals(1, provider.requests.size)
    }
}
