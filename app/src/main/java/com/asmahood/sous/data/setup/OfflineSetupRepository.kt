package com.asmahood.sous.data.setup

import com.asmahood.sous.data.settings.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/** [SetupRepository] backed by the settings store and the database. */
@Singleton
class OfflineSetupRepository @Inject constructor(
    private val settings: SettingsRepository,
    private val userData: UserDataDao,
) : SetupRepository {

    override suspend fun needsSetup(): Boolean {
        if (settings.settings.first().setupCompleted) return false
        if (userData.hasUserData()) {
            // An install from before first-launch setup existed: it's already set up.
            completeSetup()
            return false
        }
        return true
    }

    override suspend fun completeSetup() = settings.setSetupCompleted(true)
}
