package com.asmahood.sous.engine.model

/** Where an ingredient's nutrition values come from. */
enum class NutritionSource {
    /** Bundled seed, from the Canadian Nutrient File. */
    SEED,

    /** Entered by the user. */
    USER,
}
