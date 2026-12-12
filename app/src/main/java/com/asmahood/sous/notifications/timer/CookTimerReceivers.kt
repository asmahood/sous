package com.asmahood.sous.notifications.timer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.notifications.digest.doAsync
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope

/**
 * A cook timer's alarm ([ACTION_TIMER_DONE]): clears the timer and alerts "Timer done", unless it
 * was cancelled first. Also the running notification's Cancel action ([ACTION_CANCEL_TIMER]).
 * Only the app's own PendingIntents send it.
 */
@AndroidEntryPoint
class CookTimerAlarmReceiver : BroadcastReceiver() {

    @Inject
    lateinit var store: CookTimerStore

    @Inject
    lateinit var scheduler: CookTimerScheduler

    @Inject
    lateinit var notifications: CookTimerNotifications

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EXTRA_TIMER_ID, NO_ID)
        if (id == NO_ID) return
        when (intent.action) {
            ACTION_TIMER_DONE -> doAsync(scope, TAG) {
                store.remove(id)?.let { notifications.showDone(it) }
            }
            ACTION_CANCEL_TIMER -> {
                // Gone from the shade at once; the store catches up asynchronously.
                notifications.dismiss(id)
                doAsync(scope, TAG) { scheduler.cancel(id) }
            }
        }
    }

    companion object {
        const val ACTION_TIMER_DONE = "com.asmahood.sous.action.COOK_TIMER_DONE"
        const val ACTION_CANCEL_TIMER = "com.asmahood.sous.action.CANCEL_COOK_TIMER"
        const val EXTRA_TIMER_ID = "timer_id"

        private const val NO_ID = -1
        private const val TAG = "CookTimer"
    }
}
