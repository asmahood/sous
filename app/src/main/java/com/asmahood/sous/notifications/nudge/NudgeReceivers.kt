package com.asmahood.sous.notifications.nudge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.notifications.digest.doAsync
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope

/** Runs the weekly nudge when its alarm goes off. */
@AndroidEntryPoint
class NudgeAlarmReceiver : BroadcastReceiver() {

    @Inject
    lateinit var runner: NudgeRunner

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        doAsync(scope, TAG) { Log.i(TAG, "Nudge run: ${runner.run()}") }
    }

    private companion object {
        const val TAG = "NudgeAlarm"
    }
}
