package com.asmahood.sous.ui.components

import android.content.res.Configuration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme

/**
 * "Discard changes?" asked when leaving a form with unsaved edits. [text] says what will be lost.
 * Dismissing the dialog keeps editing.
 */
@Composable
fun DiscardChangesDialog(text: String, onDiscard: () -> Unit, onKeepEditing: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(stringResource(R.string.discard_changes_title)) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onDiscard) { Text(stringResource(R.string.action_discard)) }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) { Text(stringResource(R.string.action_keep_editing)) }
        },
    )
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Light", uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun DiscardChangesDialogPreview() {
    SousTheme {
        DiscardChangesDialog(text = "What you’ve entered will be lost.", onDiscard = {}, onKeepEditing = {})
    }
}
