package com.asmahood.sous.engine.model

/** How an ingredient's stock is tracked. */
enum class TrackingMode {
    /** A measured amount in the ingredient's [BaseUnit]. */
    EXACT,

    /** A rough [Level] only (spices, oils, baking staples). */
    LEVEL,

    /**
     * Not tracked at all (water): recipes treat it as always available, so it's never missing,
     * reserved, bought or used up. Its kitchen batches, if any, don't count.
     */
    ALWAYS_ON_HAND,
}
