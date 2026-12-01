package com.asmahood.sous.engine.model

/** The three kinds of [InventoryItem]. */
enum class InventoryKind {
    /** A batch of a catalog ingredient. */
    INGREDIENT,

    /** Portions left over from a cooked meal. */
    LEFTOVER,

    /** Something made from a recipe and kept, such as a jar of rub (1.1). */
    PREPARED,
}
