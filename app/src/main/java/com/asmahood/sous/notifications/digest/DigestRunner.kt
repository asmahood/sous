package com.asmahood.sous.notifications.digest

import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.digest.DigestBuilder
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** What one [DigestRunner.run] did. */
enum class DigestRunResult {
    /** The digest is turned off. */
    DISABLED,

    /** Today's digest already ran. */
    ALREADY_RAN,

    /** Nothing to report: no notification (#52 AC1). */
    NOTHING,

    /** The digest notification was posted. */
    POSTED,

    /** There was a digest, but notifications are blocked; Today shows it as a card instead. */
    BLOCKED,
}

/**
 * The daily digest run (#52 AC1): builds the digest from the kitchen as it is now and posts it as
 * one notification, or nothing when there's nothing to report. Each day runs once; then the next
 * run is scheduled.
 */
@Singleton
class DigestRunner @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val kitchenState: KitchenStateRepository,
    private val store: DigestStateStore,
    private val notifications: DigestNotifications,
    private val scheduler: DigestScheduler,
    private val clock: Clock,
) {

    /** Runs today's digest; with [force] (the debug trigger), even if it already ran or is off. */
    suspend fun run(force: Boolean = false): DigestRunResult {
        try {
            val settings = settingsRepository.settings.first()
            if (!settings.digestEnabled && !force) return DigestRunResult.DISABLED
            val today = LocalDate.ofInstant(clock.instant(), clock.zone)
            if (store.state.first().lastRunDate == today && !force) return DigestRunResult.ALREADY_RAN
            val kitchen = kitchenState.computeNow()
            store.setLastRunDate(today)
            val digest = DigestBuilder.build(kitchen.snapshot, kitchen.simulation) ?: return DigestRunResult.NOTHING
            // A digest whose items have nothing to say (a meal of seasonings only) posts nothing.
            val lines = digest.lines().ifEmpty { return DigestRunResult.NOTHING }
            if (!notifications.canPost()) return DigestRunResult.BLOCKED
            notifications.post(lines)
            return DigestRunResult.POSTED
        } finally {
            // Even when the run timed out: a one-shot alarm not set again means no digest tomorrow.
            withContext(NonCancellable) { scheduler.reschedule() }
        }
    }
}
