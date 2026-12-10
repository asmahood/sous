package com.asmahood.sous

import com.asmahood.sous.ui.navigation.TodayGraph

/**
 * When the launch splash may go: once the first screen has something to show, so a cold start
 * never flashes the welcome-vs-Today decision or Today's loading spinner.
 */
internal object SplashGate {

    /** Longest the splash waits for Today's content, so a stuck or failing load can't hold the app. */
    const val MAX_WAIT_FOR_TODAY_MS = 2_000L

    /**
     * True while the splash should stay. [start] is the decided start destination (null while
     * deciding); [todayReady] whether Today's load gate has opened; [waitForToday] false when
     * Today won't be the first screen shown even if it's the start (a restored back stack, or
     * the digest notification opening its screen over it); [elapsedMs] since the activity started.
     */
    fun keepOnScreen(start: Any?, todayReady: Boolean, waitForToday: Boolean, elapsedMs: Long): Boolean = when {
        start == null -> true
        start != TodayGraph || !waitForToday -> false
        else -> !todayReady && elapsedMs < MAX_WAIT_FOR_TODAY_MS
    }
}
