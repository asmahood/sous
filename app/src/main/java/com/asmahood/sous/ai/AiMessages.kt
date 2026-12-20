package com.asmahood.sous.ai

import androidx.annotation.StringRes
import com.asmahood.sous.R

/**
 * The short reason an AI action is disabled ("AI is off in Settings"), or null when it can run
 * or needs only the one-time data notice, which the action itself shows.
 */
@StringRes
fun AiAvailability.unavailableMessage(): Int? = when (this) {
    AiAvailability.Available, AiAvailability.NeedsConsent -> null
    AiAvailability.NeedsDownload -> R.string.ai_unavailable_needs_download
    is AiAvailability.Downloading -> R.string.ai_unavailable_downloading
    is AiAvailability.Unavailable -> when (reason) {
        AiAvailability.Reason.Off -> R.string.ai_unavailable_off
        AiAvailability.Reason.Offline -> R.string.ai_unavailable_offline
        AiAvailability.Reason.NotSupported -> R.string.ai_unavailable_not_supported
        AiAvailability.Reason.Quota -> R.string.ai_unavailable_quota
        AiAvailability.Reason.NotSignedIn -> R.string.ai_unavailable_not_signed_in
    }
}
