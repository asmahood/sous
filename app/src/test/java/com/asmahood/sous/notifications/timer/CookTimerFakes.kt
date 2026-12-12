package com.asmahood.sous.notifications.timer

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope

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
