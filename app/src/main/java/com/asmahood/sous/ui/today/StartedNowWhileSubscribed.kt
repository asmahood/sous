package com.asmahood.sous.ui.today

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

/**
 * Starts sharing at once, before anything subscribes, then behaves like
 * [SharingStarted.WhileSubscribed]: stops [stopTimeoutMillis] after the last subscriber leaves
 * (or after creation if none comes) and starts again when one returns.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun startedNowWhileSubscribed(stopTimeoutMillis: Long) = SharingStarted { subscriptionCount ->
    subscriptionCount
        .transformLatest { count ->
            if (count > 0) {
                emit(SharingCommand.START)
            } else {
                delay(stopTimeoutMillis)
                emit(SharingCommand.STOP)
            }
        }
        .onStart { emit(SharingCommand.START) }
        .distinctUntilChanged()
}
