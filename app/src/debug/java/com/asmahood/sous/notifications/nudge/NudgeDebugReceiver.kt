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

/**
 * Debug builds only: posts the weekly nudge now, even if it is off, already ran today or the week
 * is planned, for device checks.
 * `adb shell am broadcast -n <package>/com.asmahood.sous.notifications.nudge.NudgeDebugReceiver`
 */
@AndroidEntryPoint
class NudgeDebugReceiver : BroadcastReceiver() {

    @Inject
    lateinit var runner: NudgeRunner

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        doAsync(scope, TAG) { Log.i(TAG, "Nudge run (forced): ${runner.run(force = true)}") }
    }

    private companion object {
        const val TAG = "NudgeDebug"
    }
}
