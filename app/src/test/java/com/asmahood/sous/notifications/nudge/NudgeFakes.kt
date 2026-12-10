package com.asmahood.sous.notifications.nudge

import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.yield

/** A [NudgeStateStore] in memory. */
class FakeNudgeStateStore : NudgeStateStore {
    override val lastRunDate = MutableStateFlow<LocalDate?>(null)

    override suspend fun setLastRunDate(date: LocalDate) {
        lastRunDate.value = date
    }
}

/** [NudgeNotifications] that counts what it posts; [allowed] is whether it can. */
class FakeNudgeNotifications(var allowed: Boolean = true) : NudgeNotifications {
    var posted = 0
    var cancelled = 0

    override fun canPost(): Boolean = allowed

    override fun post() {
        if (allowed) posted++
    }

    override fun cancel() {
        cancelled++
    }
}

/** A [NudgeScheduler] that counts reschedules; like the real one, it can't reschedule once cancelled. */
class FakeNudgeScheduler : NudgeScheduler {
    var reschedules = 0

    override fun start() = Unit

    override suspend fun reschedule() {
        yield()
        reschedules++
    }
}
