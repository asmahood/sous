package com.asmahood.sous.engine.model

/**
 * The protein an ingredient provides or a recipe is built around. The seed
 * leaves an ingredient's protein empty rather than using [NONE]; [NONE] marks a
 * recipe deliberately without a main protein.
 */
enum class Protein {
    CHICKEN,
    TURKEY,
    BEEF,
    PORK,
    LAMB,
    FISH,
    SEAFOOD,
    TOFU,
    LEGUMES,
    EGGS,
    VEGETABLES,
    NONE,
}
