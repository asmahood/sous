package com.asmahood.sous.data.kitchen

import kotlin.time.Duration
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Like [debounce], except the first value of each collection passes at once:
 * later values are held for [timeout] and a newer one replaces a held one.
 */
@OptIn(FlowPreview::class)
internal fun <T> Flow<T>.debounceAfterFirst(timeout: Duration): Flow<T> = flow {
    var first = true
    emitAll(
        debounce {
            if (first) {
                first = false
                Duration.ZERO
            } else {
                timeout
            }
        },
    )
}
