package com.asmahood.sous.ai

/** Something AI can draft. Each provider supports some of these; the [AiRouter] picks one per task. */
enum class AiTask {
    /** Substitutes for a missing ingredient from what's in stock (#50). */
    SUBSTITUTES,

    /** Rub or marinade ideas for a base recipe (#51). */
    RUBS,

    /** New recipe ideas from what's in the kitchen (#49). */
    RECIPES,

    /** A recipe read from photos of a page or card (#17). */
    PHOTO_EXTRACT,

    /** A cooking chat about the kitchen (#353); cloud providers only. */
    CHAT,
}
