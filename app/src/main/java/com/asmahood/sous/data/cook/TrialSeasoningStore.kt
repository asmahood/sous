package com.asmahood.sous.data.cook

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A trial seasoning ([id], [name]) just cooked with [dish] (#389), to keep or discard. */
data class TrialSeasoning(val id: Long, val name: String, val dish: String)

/**
 * The trial seasonings just cooked, waiting for "Keep it in your library?" (#389, design section 6).
 * The review screen closes as it saves, so the app shell asks from here, over whichever screen
 * opened it, one at a time. Held in memory only: a trial not answered stays a trial, and its recipe
 * page can still save it.
 */
@Singleton
class TrialSeasoningStore @Inject constructor() {

    private val _pending = MutableStateFlow<List<TrialSeasoning>>(emptyList())

    /** The trials to ask about, the next first. */
    val pending: StateFlow<List<TrialSeasoning>> = _pending.asStateFlow()

    /** Asks about [trials] after any already waiting; one already waiting isn't asked twice. */
    fun offer(trials: List<TrialSeasoning>) {
        if (trials.isEmpty()) return
        _pending.update { current -> (current + trials).distinctBy { it.id } }
    }

    /** Trial [id] was answered (or put off): it isn't asked about again. */
    fun answered(id: Long) {
        _pending.update { current -> current.filter { it.id != id } }
    }
}
