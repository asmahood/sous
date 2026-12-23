package com.asmahood.sous.ui.recipes

/**
 * Seasonings chosen for dishes off the plan (#389), as kept in a SavedStateHandle: base recipe id
 * to seasoning recipe id, or to null for None this time. Encoded as pairs of longs, 0 standing for
 * none (Room ids start at 1).
 */
internal object SeasoningOverrides {
    fun encode(chosen: Map<Long, Long?>): LongArray = chosen.flatMap { (base, seasoning) -> listOf(base, seasoning ?: 0L) }.toLongArray()

    fun decode(encoded: LongArray?): Map<Long, Long?> {
        if (encoded == null || encoded.size % 2 != 0) return emptyMap()
        return encoded.toList().chunked(2).associate { (base, seasoning) -> base to seasoning.takeIf { it != 0L } }
    }
}
