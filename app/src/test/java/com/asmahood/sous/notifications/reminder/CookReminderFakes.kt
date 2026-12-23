package com.asmahood.sous.notifications.reminder

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.asmahood.sous.data.cook.CookReminder
import com.asmahood.sous.data.cook.CookSessionRecord
import com.asmahood.sous.data.cook.CookSessionStore
import com.asmahood.sous.data.cook.DataStoreCookSessionStore
import java.io.File
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** A [DataStoreCookSessionStore] on [file], running on [scope] (the test's, so it's on the test clock). */
fun testCookSessionStore(scope: CoroutineScope, file: File, clock: Clock): DataStoreCookSessionStore =
    DataStoreCookSessionStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }), clock)

/** [CookSessionStore] in memory, expiring sessions on [clock] as the real one does. */
class FakeCookSessionStore(private val clock: Clock) : CookSessionStore {
    val stored = MutableStateFlow<Map<String, CookSessionRecord>>(emptyMap())
    private var nextId = 1

    override fun session(key: String): Flow<CookSessionRecord?> =
        stored.map { it[key]?.takeUnless { s -> CookSessionStore.isExpired(s, clock.instant()) } }.distinctUntilChanged()

    override suspend fun update(key: String, transform: (CookSessionRecord?) -> CookSessionRecord?): CookSessionRecord? {
        val live = stored.value.filterValues { !CookSessionStore.isExpired(it, clock.instant()) }
        val result = transform(live[key])?.copy(key = key)
        stored.value = (live - key) + listOfNotNull(result).associateBy { it.key }
        return result
    }

    override suspend fun remove(key: String): CookSessionRecord? {
        val removed = stored.value[key] ?: return null
        stored.value = stored.value - key
        return removed
    }

    override suspend fun all(): List<CookSessionRecord> = stored.value.values.toList()

    override suspend fun nextReminderIds(count: Int): List<Int> = List(count) { nextId++ }
}

/** Sets reminders in [store] as the real scheduler does, recording the calls; no alarms. */
class FakeCookReminderScheduler(private val store: CookSessionStore, private val clock: Clock) : CookReminderScheduler {
    var exact = true
    val replaced = mutableListOf<Pair<String, List<CookReminderSpec>>>()
    val cleared = mutableListOf<String>()
    val fired = mutableListOf<CookReminder>()

    override suspend fun replace(key: String, specs: List<CookReminderSpec>) {
        replaced += key to specs
        val ahead = specs.filter { it.at.isAfter(clock.instant()) }
        val ids = store.nextReminderIds(ahead.size)
        store.update(key) { session ->
            val reminders = ahead.zip(ids) { spec, id -> CookReminder(id, spec.at.toEpochMilli(), spec.recipeId, spec.dishes, spec.text) }
            val same = session?.reminders?.map { it.copy(id = 0) } == reminders.map { it.copy(id = 0) }
            if (same) session else session?.copy(reminders = reminders)
        }
    }

    override suspend fun clear(key: String) {
        cleared += key
        store.remove(key)
    }

    override suspend fun fire(key: String, id: Int) {
        store.update(key) { session ->
            session?.reminders?.firstOrNull { it.id == id }?.let { fired += it }
            session?.copy(reminders = session.reminders.filter { it.id != id })
        }
    }

    override suspend fun reschedule() = Unit

    override fun canScheduleExact(): Boolean = exact
}

/** Records the reminders shown instead of posting. */
class FakeCookReminderNotifications : CookReminderNotifications {
    val shown = mutableListOf<Pair<CookSessionRecord, CookReminder>>()
    val dismissed = mutableListOf<Int>()
    var allowed = true

    override fun canPost() = allowed

    override fun show(session: CookSessionRecord, reminder: CookReminder) {
        if (allowed) shown += session to reminder
    }

    override fun dismiss(id: Int) {
        dismissed += id
    }
}
