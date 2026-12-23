package com.asmahood.sous.ui.cook

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiCookPlanLine
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.CookPlanDish
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.CookPlanSeasoning
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.chatgpt.ChatGptPrompts
import com.asmahood.sous.data.cook.CookAiPlan
import com.asmahood.sous.data.cook.CookAiPlanLine
import com.asmahood.sous.engine.cook.CookStep
import com.asmahood.sous.engine.cook.StartTimes
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Plan it with AI in the Start times strip (#396, design section 4): one call per tap, to the
 * cloud AI (Gemini or ChatGPT; the on-device model has no cooking plan), with each dish's name,
 * role, checklist, steps, its seasonings' steps, its prep and cook minutes and the minutes until
 * the eat time. Dishes go as references (D1, D2, …), never ids.
 *
 * The answer is checked ([validate]): a line about a dish that wasn't sent, or after the eat time
 * (or absurdly long before it), is dropped, as are blank and repeated lines; at most
 * [ChatGptPrompts.MAX_PLAN_LINES] are kept, earliest first. A dish with no line of its own then
 * gets its simple start time ([cover], #405), so the plan never skips a dish's cooking. Nothing
 * usable left, a failure, or no answer within [MAX_WAIT] is [Outcome.Failed]: the strip keeps the
 * simple start times.
 */
class AiCookPlan @Inject constructor(
    private val router: AiRouter,
    private val clock: Clock,
) {

    /** Whether a cloud AI can plan now (or can once its data notice is accepted). */
    fun availability(): Flow<AiAvailability> = router.availability(AiTask.COOK_PLAN)

    /** A plan for cook mode's [tabs], timed by [startTimes]' eat time; dish times come from [snapshot]. */
    suspend fun plan(tabs: List<CookModeTab>, startTimes: StartTimesView, snapshot: KitchenSnapshot): Outcome {
        val now = clock.instant()
        val refs = tabs.mapIndexed { index, tab -> "D${index + 1}" to tab }
        val request = CookPlanRequest(
            dishes = refs.map { (ref, tab) -> dish(ref, tab, startTimes.of(tab.recipeId), snapshot) },
            minutesUntilEat = minutesUntil(now, startTimes.eatAt),
        )
        val result = withTimeoutOrNull(MAX_WAIT) { router.cookPlan(request) } ?: return Outcome.Failed
        return when (result) {
            is AiResult.Success -> {
                val dishes = refs.flatMap { (ref, tab) -> listOf(ref.lowercase() to tab.recipeId, tab.name.trim().lowercase() to tab.recipeId) }.toMap()
                validate(result.value, dishes, now)?.let { Outcome.Planned(cover(it, startTimes)) } ?: Outcome.Failed
            }
            is AiResult.Unavailable -> if (result.availability == AiAvailability.NeedsConsent) Outcome.NeedsConsent else Outcome.Failed
            is AiResult.Failed -> Outcome.Failed
        }
    }

    /** What Plan it with AI came to. */
    sealed interface Outcome {
        data class Planned(val plan: CookAiPlan) : Outcome

        /** Gemini's data notice hasn't been accepted: nothing was sent. */
        data object NeedsConsent : Outcome

        /** No plan: "Couldn't make an AI plan", and the simple start times stay. */
        data object Failed : Outcome
    }

    private fun dish(ref: String, tab: CookModeTab, row: StartTimeRow?, snapshot: KitchenSnapshot): CookPlanDish {
        val recipe = snapshot.recipe(tab.recipeId)
        return CookPlanDish(
            ref = ref,
            name = tab.name,
            role = tab.role,
            ingredients = tab.lines.map { it.text },
            steps = tab.steps.filter { it.recipeId == tab.recipeId }.mapNotNull { (it as? CookStep.Text)?.text },
            prepMinutes = recipe?.prepMinutes,
            cookMinutes = recipe?.cookMinutes,
            enteredMinutes = row?.takeIf { it.edited }?.minutes,
            reheatOnly = row?.madeAhead == true,
            seasonings = tab.seasonings.map { (id, seasoning) ->
                CookPlanSeasoning(
                    kind = SeasoningKind.of(seasoning.kind)?.word ?: "seasoning",
                    name = seasoning.name,
                    steps = tab.steps.filter { it.recipeId == id }.mapNotNull { step ->
                        when (step) {
                            is CookStep.Text -> step.text
                            is CookStep.UseMadeAhead -> MADE_AHEAD_STEP
                            is CookStep.NoSteps -> null
                        }
                    },
                )
            },
        )
    }

    internal companion object {

        /** The longest Plan it with AI waits for an answer. */
        val MAX_WAIT = 2.minutes

        /** A line further ahead of the eat time than this is nonsense, and dropped. */
        const val MAX_MINUTES_BEFORE = 24 * 60

        private const val MADE_AHEAD_STEP = "Use the batch made ahead."

        /** Whole minutes from [now] to [eatAt], rounded up; 0 when it has come. */
        fun minutesUntil(now: Instant, eatAt: Instant): Int {
            val seconds = Duration.between(now, eatAt).seconds
            return if (seconds <= 0) 0 else ((seconds + 59) / 60).toInt()
        }

        /**
         * The usable [lines] as a plan made at [plannedAt], earliest first; null when none is.
         * [dishes] maps each reference sent ("d1"), and each dish's name, lowercase, to its tab's
         * recipe id; a line naming another dish is dropped, a line naming none is kept.
         */
        fun validate(lines: List<AiCookPlanLine>, dishes: Map<String, Long>, plannedAt: Instant): CookAiPlan? {
            val kept = lines.mapNotNull { line ->
                val text = line.text.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                if (line.minutesBefore !in 0..MAX_MINUTES_BEFORE) return@mapNotNull null
                val recipeId = line.dish?.let { dish -> dishes[dish.trim().lowercase()] ?: return@mapNotNull null }
                CookAiPlanLine(line.minutesBefore, text, recipeId)
            }
                .distinctBy { it.minutesBefore to it.text.lowercase() }
                .sortedByDescending { it.minutesBefore }
                .take(ChatGptPrompts.MAX_PLAN_LINES)
            return if (kept.isEmpty()) null else CookAiPlan(plannedAt.toEpochMilli(), kept)
        }

        /**
         * [plan] with a line for every dish in [startTimes] that has none of its own: "Start {dish}."
         * ("Reheat {dish}." when made ahead) at the dish's simple start, as minutes before the simple
         * start times' ready time, tied to the dish. Earliest first; these lines may go past
         * [ChatGptPrompts.MAX_PLAN_LINES], as a whole dish matters more than the cap.
         */
        fun cover(plan: CookAiPlan, startTimes: StartTimesView): CookAiPlan {
            val covered = plan.lines.mapNotNull { it.recipeId }.toSet()
            val added = startTimes.dishes.filter { it.recipeId !in covered }.map { row ->
                val minutes = Duration.between(row.startAt, startTimes.readyAt).toMinutes().toInt().coerceAtLeast(0)
                CookAiPlanLine(minutes, "${if (row.madeAhead) "Reheat" else "Start"} ${row.name}.", row.recipeId)
            }
            if (added.isEmpty()) return plan
            return plan.copy(lines = (plan.lines + added).sortedByDescending { it.minutesBefore })
        }
    }
}

/** A [CookAiPlan] on the clock: each line's time, and when the meal is ready. */
internal data class TimedAiPlan(val readyAt: Instant, val shifted: Boolean, val lines: List<Pair<Instant, CookAiPlanLine>>)

/**
 * This plan's lines timed back from [eatAt]. When the first falls before the plan's
 * [CookAiPlan.plannedAt], every line moves later by the same amount, as the simple start times do
 * ([StartTimes.shiftFor]), and the meal is ready that much later.
 */
internal fun CookAiPlan.timed(eatAt: Instant): TimedAiPlan {
    val times = lines.map { eatAt.minus(Duration.ofMinutes(it.minutesBefore.toLong())) }
    val shift = times.minOrNull()?.let { StartTimes.shiftFor(it, plannedAt) } ?: Duration.ZERO
    return TimedAiPlan(eatAt.plus(shift), !shift.isZero, lines.zip(times) { line, at -> at.plus(shift) to line })
}
