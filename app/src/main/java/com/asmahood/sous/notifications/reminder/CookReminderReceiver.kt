package com.asmahood.sous.notifications.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.notifications.digest.doAsync
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope

/**
 * A cook reminder's alarm ([ACTION_REMINDER_DUE], #395): shows "Time to start …", unless its
 * session ended first. Only the app's own PendingIntents send it.
 */
@AndroidEntryPoint
class CookReminderReceiver : BroadcastReceiver() {

    @Inject
    lateinit var scheduler: CookReminderScheduler

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REMINDER_DUE) return
        val id = intent.getIntExtra(EXTRA_REMINDER_ID, NO_ID)
        val key = intent.getStringExtra(EXTRA_SESSION_KEY)
        if (id == NO_ID || key == null) return
        doAsync(scope, TAG) { scheduler.fire(key, id) }
    }

    companion object {
        const val ACTION_REMINDER_DUE = "com.asmahood.sous.action.COOK_REMINDER_DUE"
        const val EXTRA_REMINDER_ID = "reminder_id"
        const val EXTRA_SESSION_KEY = "session_key"

        private const val NO_ID = -1
        private const val TAG = "CookReminder"
    }
}
