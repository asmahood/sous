package com.asmahood.sous.notifications.digest

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.asmahood.sous.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope

/**
 * Debug builds only: runs the daily digest now, even if it already ran today or is turned off, for
 * device checks. `adb shell am broadcast -n <package>/com.asmahood.sous.notifications.digest.DigestDebugReceiver`
 */
@AndroidEntryPoint
class DigestDebugReceiver : BroadcastReceiver() {

    @Inject
    lateinit var runner: DigestRunner

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        doAsync(scope, TAG) { Log.i(TAG, "Digest run (forced): ${runner.run(force = true)}") }
    }

    private companion object {
        const val TAG = "DigestDebug"
    }
}
