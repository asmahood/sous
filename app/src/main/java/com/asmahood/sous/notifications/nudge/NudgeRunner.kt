package com.asmahood.sous.notifications.nudge

import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.MealType
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** What one [NudgeRunner.run] did. */
enum class NudgeRunResult {
    /** The weekly nudge is turned off. */
    DISABLED,

    /** Today's nudge already ran. */
    ALREADY_RAN,

    /** The next 7 days are fully planned: no nudge (#53 AC3). */
    PLANNED,

    /** The nudge was posted. */
    POSTED,

    /** Notifications are blocked: nothing shown. */
    BLOCKED,
}

/** How many days ahead, today included, must be planned for the nudge to be skipped. */
internal const val NUDGE_WEEK_DAYS = 7L

/**
 * True when every lunch and dinner from [today] through the next [NUDGE_WEEK_DAYS] days has a plan
 * slot (Cook, Leftovers or Skip) in [entries].
 */
internal fun isWeekFullyPlanned(entries: List<PlanEntry>, today: LocalDate): Boolean {
    val filled = entries.mapTo(HashSet()) { it.slot.date to it.slot.mealType }
    return (0 until NUDGE_WEEK_DAYS).all { offset ->
        val date = today.plusDays(offset)
        MealType.entries.all { (date to it) in filled }
    }
}

/**
 * The weekly nudge run (#53 AC1, AC3): posts the "plan your week" reminder unless the next 7 days
 * are already fully planned. Each day runs once; then the next run is scheduled.
 */
@Singleton
class NudgeRunner @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val planRepository: PlanRepository,
    private val store: NudgeStateStore,
    private val notifications: NudgeNotifications,
    private val scheduler: NudgeScheduler,
    private val clock: Clock,
) {

    /**
     * Runs the nudge; with [force] (the debug trigger), it posts even if it is off, already ran
     * today or the week is planned, and doesn't count as today's run.
     */
    suspend fun run(force: Boolean = false): NudgeRunResult {
        try {
            if (!settingsRepository.settings.first().weeklyNudgeEnabled && !force) return NudgeRunResult.DISABLED
            val today = LocalDate.ofInstant(clock.instant(), clock.zone)
            if (store.lastRunDate.first() == today && !force) return NudgeRunResult.ALREADY_RAN
            val entries = planRepository.observeSlots(today, today.plusDays(NUDGE_WEEK_DAYS - 1)).first()
            // Only once the plan was read, so a failed run can be retried the same day; the debug
            // trigger doesn't count, so the real run still happens.
            if (!force) store.setLastRunDate(today)
            if (isWeekFullyPlanned(entries, today) && !force) return NudgeRunResult.PLANNED
            if (!notifications.canPost()) return NudgeRunResult.BLOCKED
            notifications.post()
            return NudgeRunResult.POSTED
        } finally {
            // Even when the run timed out: a one-shot alarm not set again means no nudge next week.
            withContext(NonCancellable) { scheduler.reschedule() }
        }
    }
}
