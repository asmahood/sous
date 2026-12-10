package com.asmahood.sous.ui.kitchen

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.asmahood.sous.R
import com.asmahood.sous.data.inventory.Refreeze

/** A short note for an item that came out of the freezer (#216); null when it never did. */
@Composable
internal fun thawedNote(refreeze: Refreeze): String? = when (refreeze) {
    Refreeze.OK -> null
    Refreeze.THAWED_EARLIER -> stringResource(R.string.thawed_earlier)
    Refreeze.NOT_ADVISED -> stringResource(R.string.thawed_dont_refreeze)
}
