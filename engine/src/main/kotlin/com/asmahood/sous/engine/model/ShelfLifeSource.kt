package com.asmahood.sous.engine.model

/** Where an ingredient's shelf-life values come from. */
enum class ShelfLifeSource {
    HEALTH_CANADA,
    FOODKEEPER,

    /** Entered or edited by the user. */
    CUSTOM,
}
