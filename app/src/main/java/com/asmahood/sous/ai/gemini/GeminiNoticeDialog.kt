package com.asmahood.sous.ai.gemini

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.asmahood.sous.R

/**
 * Gemini's one-time data notice: what Sous sends, and that the free tier may use it to improve
 * Google's products and people may review it. Shown before Gemini is first turned on (Settings >
 * AI), and by any feature that finds it [com.asmahood.sous.ai.AiAvailability.NeedsConsent].
 * [onTurnOn] accepts it (remembered); [onNotNow] sends nothing and keeps Gemini off.
 */
@Composable
fun GeminiNoticeDialog(onTurnOn: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text(stringResource(R.string.gemini_notice_title)) },
        text = { Text(stringResource(R.string.gemini_notice_body)) },
        confirmButton = { TextButton(onClick = onTurnOn) { Text(stringResource(R.string.gemini_notice_turn_on)) } },
        dismissButton = { TextButton(onClick = onNotNow) { Text(stringResource(R.string.gemini_notice_not_now)) } },
    )
}
