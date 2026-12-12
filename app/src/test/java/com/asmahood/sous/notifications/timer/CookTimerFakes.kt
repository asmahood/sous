package com.asmahood.sous.notifications.timer

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** A [DataStoreCookTimerStore] on [file], running on [scope] (the test's, so it's on the test clock). */
fun testCookTimerStore(scope: CoroutineScope, file: File): DataStoreCookTimerStore =
    DataStoreCookTimerStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }))

/** Records what would be shown instead of posting. */
class FakeCookTimerNotifications : CookTimerNotifications {
    /** The timers whose countdown is showing, by id. */
    val running = mutableMapOf<Int, CookTimer>()
    val done = mutableListOf<CookTimer>()
    val dismissed = mutableListOf<Int>()

    override fun canPostDone() = true

    override fun canPostRunning() = true

    override fun showRunning(timer: CookTimer) {
        running[timer.id] = timer
    }

    override fun showDone(timer: CookTimer) {
        running.remove(timer.id)
        done += timer
    }

    override fun dismiss(id: Int) {
        running.remove(id)
        dismissed += id
    }
}

/** A clock that reads [now] each time: base it on a test scheduler or the compose clock to move it with virtual time. */
class TickingClock(private val now: () -> Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = this
    override fun instant(): Instant = now()
}

/** [CookTimerStore] in memory. */
class FakeCookTimerStore : CookTimerStore {
    private val stored = MutableStateFlow<List<CookTimer>>(emptyList())
    private val answered = MutableStateFlow(false)
    private var nextId = 1

    override val timers: Flow<List<CookTimer>> = stored.map { all -> all.sortedWith(compareBy({ it.endsAt }, { it.id })) }

    override suspend fun add(label: String, seconds: Long, endsAt: Instant, target: CookTimerTarget?): CookTimer =
        CookTimer(nextId++, label, endsAt, seconds, target).also { timer -> stored.update { it + timer } }

    override suspend fun remove(id: Int): CookTimer? {
        val match = stored.value.firstOrNull { it.id == id } ?: return null
        stored.update { it - match }
        return match
    }

    override val exactPromptAnswered: Flow<Boolean> = answered

    override suspend fun setExactPromptAnswered() {
        answered.value = true
    }
}

/** Starts and cancels timers in [store] on [clock], recording the calls; [exact] is whether exact alarms are allowed. */
class FakeCookTimerScheduler(private val store: CookTimerStore, private val clock: Clock) : CookTimerScheduler {
    var exact = true
    val started = mutableListOf<CookTimer>()
    val cancelled = mutableListOf<Int>()
    var reschedules = 0

    override suspend fun start(label: String, seconds: Long, target: CookTimerTarget?): CookTimer =
        store.add(label, seconds, clock.instant().plusSeconds(seconds), target).also { started += it }

    override suspend fun cancel(id: Int) {
        cancelled += id
        store.remove(id)
    }

    override suspend fun reschedule() {
        reschedules++
    }

    override fun canScheduleExact(): Boolean = exact
}
