package com.asmahood.sous.engine.model

/** How an ingredient's stock is tracked. */
enum class TrackingMode {
    /** A measured amount in the ingredient's [BaseUnit]. */
    EXACT,

    /** A rough [Level] only (spices, oils, baking staples). */
    LEVEL,
}
