package com.asmahood.sous

import android.app.Application
import android.util.Log
import com.asmahood.sous.data.seed.SeedMerger
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class SousApplication : Application() {

    @Inject
    lateinit var seedMerger: SeedMerger

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // The catalog fills in as soon as the merge commits; screens observe it through Flows.
        appScope.launch {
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

    private companion object {
        const val TAG = "SousApplication"
    }
}
