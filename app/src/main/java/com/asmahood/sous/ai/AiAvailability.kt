package com.asmahood.sous.ai

/** Whether AI can run a task now, and if not, why. */
sealed interface AiAvailability {

    /** Ready to run. */
    data object Available : AiAvailability

    /** The on-device model can be downloaded; until it is, the provider can't run. */
    data object NeedsDownload : AiAvailability

    /** The on-device model is downloading; [progress] is 0..1, or null when unknown. */
    data class Downloading(val progress: Float?) : AiAvailability

    /**
     * The provider sends data off the phone and the user hasn't accepted its one-time notice yet.
     * The router skips it without calling it; the feature asks for consent, then tries again.
     */
    data object NeedsConsent : AiAvailability

    /** Can't run, for [reason]. */
    data class Unavailable(val reason: Reason) : AiAvailability

    enum class Reason {
        /** AI is turned off in Settings. */
        Off,

        /** A cloud provider has no network. */
        Offline,

        /** This phone (or no provider) can do the task. */
        NotSupported,

        /** A usage limit was reached; try later. */
        Quota,

        /** The provider needs an account the user hasn't signed in to. */
        NotSignedIn,
    }
}

/**
 * How close [this] is to running, highest first: what's ready, then what the user can act on
 * (wait for a download, start one, accept a notice, go online, wait for quota, sign in), and
 * finally what can't be fixed. The router reports the highest of its providers.
 */
internal val AiAvailability.rank: Int
    get() = when (this) {
        AiAvailability.Available -> 8
        is AiAvailability.Downloading -> 7
        AiAvailability.NeedsDownload -> 6
        AiAvailability.NeedsConsent -> 5
        is AiAvailability.Unavailable -> when (reason) {
            AiAvailability.Reason.Offline -> 4
            AiAvailability.Reason.Quota -> 3
            AiAvailability.Reason.NotSignedIn -> 2
            AiAvailability.Reason.NotSupported -> 1
            AiAvailability.Reason.Off -> 0
        }
    }
