package com.asmahood.sous

import android.app.Application
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.asmahood.sous.data.backup.Importer
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.plan.DayRolloverRunner
import com.asmahood.sous.data.recipe.TrialCleanup
import com.asmahood.sous.data.seed.SeedMerger
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.di.IoDispatcher
import com.asmahood.sous.notifications.digest.DigestScheduler
import com.asmahood.sous.notifications.nudge.NudgeDismisser
import com.asmahood.sous.notifications.nudge.NudgeScheduler
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@HiltAndroidApp
class SousApplication : Application() {

    @Inject
    lateinit var seedMerger: SeedMerger

    @Inject
    lateinit var kitchenState: Lazy<KitchenStateRepository>

    @Inject
    lateinit var dayRollover: DayRolloverRunner

    @Inject
    lateinit var digestScheduler: DigestScheduler

    @Inject
    lateinit var nudgeScheduler: NudgeScheduler

    @Inject
    lateinit var nudgeDismisser: NudgeDismisser

    @Inject
    lateinit var importer: Importer

    @Inject
    @field:ApplicationScope
    lateinit var appScope: CoroutineScope

    /** The start-up work reads the seed file and the database, so it runs on IO rather than the scope's default. */
    @Inject
    @field:IoDispatcher
    lateinit var ioDispatcher: CoroutineDispatcher

    @Inject
    lateinit var trialCleanup: Lazy<TrialCleanup>

    override fun onCreate() {
        super.onCreate()
        warmUpKitchenState()
        // Finishes a photo swap an import didn't get to finish, and clears its leftover staging.
        appScope.launch(ioDispatcher) {
            try {
                importer.recover()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Import recovery failed", e)
            }
        }
        // Eats the planned leftovers of days that ended while the app wasn't running, then at each midnight.
        dayRollover.start()
        // Schedules the daily digest, and again whenever its settings change.
        digestScheduler.start()
        // Schedules the weekly plan-your-week nudge, and again whenever its settings change.
        nudgeScheduler.start()
        // Takes a posted nudge away once the week gets fully planned.
        nudgeDismisser.start()
        // Deletes AI trial seasonings unused for 30 days (#390).
        appScope.launch(ioDispatcher) {
            try {
                trialCleanup.get().run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Tried again on the next start.
                Log.e(TAG, "Trial clean-up failed", e)
            }
        }
        // The catalog fills in as soon as the merge commits; screens observe it through Flows.
        appScope.launch(ioDispatcher) {
            try {
                seedMerger.mergeIfNeeded()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Retried on the next start: the applied version only advances after a merge.
                Log.e(TAG, "Seed merge failed", e)
            }
        }
    }

    /**
     * Computes the first kitchen state while the activity starts, rather than once Today
     * subscribes (#161). The state stays shared for the repository's stop timeout after this
     * collector leaves, and keeps its value after that, so Today usually finds it ready.
     */
    private fun warmUpKitchenState() {
        appScope.launch(ioDispatcher) {
            kitchenState.get().state.filterNotNull().first()
            if (BuildConfig.DEBUG) {
                val elapsed = SystemClock.uptimeMillis() - Process.getStartUptimeMillis()
                Log.d(TAG, "First kitchen state in $elapsed ms since process start")
            }
        }
    }

    private companion object {
        const val TAG = "SousApplication"
    }
}
