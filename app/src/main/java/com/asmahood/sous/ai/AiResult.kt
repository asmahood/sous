package com.asmahood.sous.ai

/** The outcome of an AI request. */
sealed interface AiResult<out T> {

    /** A usable draft. It is still only a draft: the app checks it and the user saves it. */
    data class Success<T>(val value: T) : AiResult<T>

    /** The request couldn't run; [availability] says why (never [AiAvailability.Available]). */
    data class Unavailable(val availability: AiAvailability) : AiResult<Nothing>

    /** The request ran but gave nothing usable. */
    data class Failed(val failure: AiFailure) : AiResult<Nothing>
}

/** Why a request that ran gave nothing usable. */
enum class AiFailure {
    /** The answer couldn't be read as a draft. The feature offers Try again; the router doesn't fall back. */
    BadOutput,

    /** The request is too long for this provider's window. */
    TooLong,

    /** The provider was busy, even after retrying. */
    Busy,

    /** Anything else went wrong. */
    Error,
}

/** Whether the router should try the next provider after this outcome. */
internal val AiResult<*>.fallsBack: Boolean
    get() = when (this) {
        is AiResult.Success -> false
        is AiResult.Unavailable -> true
        is AiResult.Failed -> failure != AiFailure.BadOutput
    }
