package com.asmahood.sous.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiWaitHint

/**
 * The line under "Asking …" in an AI sheet (#349): how long to expect from the model answering,
 * then that it's taking longer than usual or trying again. A polite live region, so TalkBack reads
 * the change.
 */
@Composable
fun AiWaitHintText(hint: AiWaitHint, modifier: Modifier = Modifier) {
    Text(
        stringResource(
            when (hint) {
                AiWaitHint.ON_DEVICE -> R.string.ai_wait_on_device
                AiWaitHint.CLOUD -> R.string.ai_wait_cloud
                AiWaitHint.SLOW -> R.string.ai_wait_slow
                AiWaitHint.RETRYING -> R.string.ai_wait_retrying
            },
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
