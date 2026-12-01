package com.asmahood.sous.engine.model

/** Where an ingredient's shelf-life values come from. */
enum class ShelfLifeSource {
    HEALTH_CANADA,
    FOODKEEPER,

    /** Estimated by the seed where neither source gives a number (see seed/shelf-life-estimates.csv). */
    SOUS_ESTIMATE,

    /** Entered or edited by the user. */
    CUSTOM,
}
