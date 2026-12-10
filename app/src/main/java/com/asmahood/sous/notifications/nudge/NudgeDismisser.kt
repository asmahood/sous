package com.asmahood.sous.notifications.nudge

import android.util.Log
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Takes the weekly nudge away once it no longer applies: when the next 7 days become fully planned
 * (#53 AC3), however they were planned. Runs while the app does, which is when plans change.
 */
@Singleton
class NudgeDismisser @Inject constructor(
    private val planRepository: PlanRepository,
    private val notifications: NudgeNotifications,
    private val dayTicker: DayTicker,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private var job: Job? = null

    /** Starts watching the plan; calling it again does nothing. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Synchronized
    fun start() {
        if (job != null) return
        job = scope.launch {
            dayTicker.days()
                .flatMapLatest { today ->
                    planRepository.observeSlots(today, today.plusDays(NUDGE_WEEK_DAYS - 1))
                        .map { isWeekFullyPlanned(it, today) }
                }
                .distinctUntilChanged()
                .filter { it }
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.e(TAG, "Couldn't watch the plan for the weekly nudge", e)
                }
                .collect { notifications.cancel() }
        }
    }

    private companion object {
        const val TAG = "NudgeDismisser"
    }
}
