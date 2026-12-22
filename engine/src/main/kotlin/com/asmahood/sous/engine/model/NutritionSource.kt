package com.asmahood.sous.engine.model

/** Where an ingredient's nutrition values come from. */
enum class NutritionSource {
    /** Bundled seed, from the Canadian Nutrient File. */
    SEED,

    /**
     * Bundled seed, from a cited product label where the Canadian Nutrient File has no good
     * match. The CNF food code is null and the food name holds the label's short name.
     */
    SEED_LABEL,

    /** Entered by the user. */
    USER,
}
