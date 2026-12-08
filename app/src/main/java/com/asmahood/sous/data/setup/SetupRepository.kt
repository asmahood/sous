package com.asmahood.sous.data.setup

/** First-launch setup (#19 AC5): whether to offer it, and marking it done. */
interface SetupRepository {

    /**
     * Whether the app should open on the first-launch welcome: setup was never completed or skipped,
     * and there's no user data. An install that already has data is marked completed here, so it
     * never sees the welcome and later launches don't check again.
     */
    suspend fun needsSetup(): Boolean

    /** Marks setup completed (finished or skipped); later launches open normally. */
    suspend fun completeSetup()
}
