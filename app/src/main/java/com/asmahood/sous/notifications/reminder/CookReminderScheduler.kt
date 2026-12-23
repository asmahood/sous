package com.asmahood.sous.notifications.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.asmahood.sous.data.cook.CookReminder
import com.asmahood.sous.data.cook.CookSessionStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * A reminder to set on a cook session (#395): at [at], "Time to start [dishes]", or [text] when set
 * (an AI plan's line, #396); its tap opens the session's cook mode on [recipeId]'s tab, if any.
 */
data class CookReminderSpec(
    val at: Instant,
    val recipeId: Long? = null,
    val dishes: List<String> = emptyList(),
    val text: String? = null,
)

/**
 * A cook session's reminders (#395): their own kind, not cook timers. Each is a scheduled
 * notification when it's due, with no countdown and no place in the running-timers bar. They are
 * kept in the session ([CookSessionStore]), so they go when it's cleared.
 */
interface CookReminderScheduler {

    /**
     * Sets session [key]'s reminders to [specs], those still ahead only: the old ones' alarms go,
     * the new ones' are set. Does nothing when there is no session [key], or the reminders ahead
     * are the same already.
     */
    suspend fun replace(key: String, specs: List<CookReminderSpec>)

    /**
     * Ends session [key]: its reminders' alarms and any reminder showing go, and the session is
     * removed. Stop cooking, Done and marking the meal cooked call it.
     */
    suspend fun clear(key: String)

    /** Reminder [id] of session [key] is due: it leaves the session and shows, unless the session ended. */
    suspend fun fire(key: String, id: Int)

    /**
     * Sets every live session's alarms again, shows the reminders that came due meanwhile (the
     * phone was off) and clears expired sessions.
     */
    suspend fun reschedule()

    /** True when reminders go off on time: the Alarms & reminders permission is granted. */
    fun canScheduleExact(): Boolean
}

/** [CookReminderScheduler] on [AlarmManager], exact when allowed, as cook timers are. */
@Singleton
class AlarmCookReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: CookSessionStore,
    private val notifications: CookReminderNotifications,
    private val clock: Clock,
) : CookReminderScheduler {

    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    override suspend fun replace(key: String, specs: List<CookReminderSpec>) {
        val now = clock.instant()
        val ahead = specs.filter { it.at.isAfter(now) }.sortedBy { it.at }
        val current = store.session(key).first() ?: return
        if (current.reminders.map { it.spec() } == ahead.map { it.normalised() }) return
        val ids = store.nextReminderIds(ahead.size)
        val reminders = ahead.zip(ids) { spec, id ->
            CookReminder(id, spec.at.toEpochMilli(), spec.recipeId, spec.dishes, spec.text)
        }
        var old: List<CookReminder> = emptyList()
        val updated = store.update(key) { session ->
            old = session?.reminders.orEmpty()
            session?.copy(reminders = reminders)
        } ?: return
        old.forEach { cancelAlarm(it.id) }
        updated.reminders.forEach { setAlarm(key, it) }
    }

    override suspend fun clear(key: String) {
        val removed = store.remove(key) ?: return
        removed.reminders.forEach { cancelAlarm(it.id) }
        removed.shown.forEach { notifications.dismiss(it) }
    }

    override suspend fun fire(key: String, id: Int) {
        var due: CookReminder? = null
        val session = store.update(key) { session ->
            due = session?.reminders?.firstOrNull { it.id == id }
            if (due == null) session else session?.copy(reminders = session.reminders.filter { it.id != id }, shown = session.shown + id)
        }
        val reminder = due ?: return
        // Gone already when its alarm sent it; not when the phone was off, or shown early.
        cancelAlarm(reminder.id)
        if (session != null) notifications.show(session, reminder)
    }

    override suspend fun reschedule() {
        val now = clock.instant()
        // The expired first: any other write prunes them without cancelling their alarms. (A
        // stray alarm finds no session, so it shows nothing.)
        val (expired, live) = store.all().partition { CookSessionStore.isExpired(it, now) }
        expired.forEach { clear(it.key) }
        for (session in live) {
            for (reminder in session.reminders) {
                if (reminder.at.isAfter(now)) setAlarm(session.key, reminder) else fire(session.key, reminder.id)
            }
        }
    }

    override fun canScheduleExact(): Boolean = alarmManager.canScheduleExactAlarms()

    private fun setAlarm(key: String, reminder: CookReminder) {
        val operation = alarmIntent(context, reminder.id, key)
        val at = reminder.atMillis
        if (canScheduleExact()) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                return
            } catch (e: SecurityException) {
                // The permission was revoked between the check and the call: fall back to inexact.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
    }

    private fun cancelAlarm(id: Int) {
        alarmManager.cancel(alarmIntent(context, id, key = null))
    }

    private fun CookReminder.spec() = CookReminderSpec(at, recipeId, dishes, text)

    /** As stored: to the millisecond. */
    private fun CookReminderSpec.normalised() = copy(at = Instant.ofEpochMilli(at.toEpochMilli()))

    companion object {
        /**
         * Reminder [id]'s alarm broadcast to [CookReminderReceiver] for session [key]; one per
         * reminder (the extras don't tell two apart), replaced when set again.
         */
        internal fun alarmIntent(context: Context, id: Int, key: String?): PendingIntent = PendingIntent.getBroadcast(
            context,
            id,
            Intent(context, CookReminderReceiver::class.java)
                .setAction(CookReminderReceiver.ACTION_REMINDER_DUE)
                .putExtra(CookReminderReceiver.EXTRA_REMINDER_ID, id)
                .apply { key?.let { putExtra(CookReminderReceiver.EXTRA_SESSION_KEY, it) } },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CookReminderModule {

    @Binds
    abstract fun bindCookReminderScheduler(impl: AlarmCookReminderScheduler): CookReminderScheduler

    @Binds
    abstract fun bindCookReminderNotifications(impl: SystemCookReminderNotifications): CookReminderNotifications
}
