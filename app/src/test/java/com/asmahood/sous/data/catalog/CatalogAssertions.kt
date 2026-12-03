package com.asmahood.sous.data.catalog

import org.junit.Assert.fail

/** Fails unless [block] throws an [IllegalArgumentException]. */
suspend fun assertThrowsIllegalArgument(block: suspend () -> Unit) {
    try {
        block()
    } catch (expected: IllegalArgumentException) {
        return
    }
    fail("expected IllegalArgumentException")
}
