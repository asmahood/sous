package com.asmahood.sous.engine.model

/** What fills a [PlanSlot]. */
enum class SlotKind {
    /** Cook a meal. */
    COOK,

    /** Eat leftovers of an earlier meal. */
    LEFTOVERS,

    /** Deliberately nothing planned. */
    SKIP,
}
