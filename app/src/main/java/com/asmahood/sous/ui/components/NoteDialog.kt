package com.asmahood.sous.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme

/** The note field's test tag. */
const val NOTE_FIELD_TAG = "noteField"

/**
 * Adding or editing a cook note (#45 AC1, AC4), shared by the recipe view and the rating card.
 * [title] heads it and [subtitle] says where the note goes ("From the Tue 8 Dec cook"). Editing
 * starts from [initial]; with [onDelete] it offers Delete, which asks once, in the dialog itself,
 * before deleting (notes have no undo). Save is off while the text is blank, and gets the text
 * trimmed. The text survives rotation.
 */
@Composable
fun NoteDialog(
    title: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    initial: String = "",
    onDelete: (() -> Unit)? = null,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    if (confirmingDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(stringResource(R.string.note_delete_title)) },
            text = { Text(stringResource(R.string.note_delete_text)) },
            confirmButton = {
                TextButton(onClick = onDelete) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
        return
    }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text(stringResource(R.string.note_hint)) },
                    minLines = 3,
                    maxLines = 8,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp).focusRequester(focus).testTag(NOTE_FIELD_TAG),
                )
                // Here, once the field is in the dialog's window: a new note starts typing at once.
                LaunchedEffect(Unit) { if (initial.isEmpty()) focus.requestFocus() }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim()) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            if (onDelete != null) {
                TextButton(onClick = { confirmingDelete = true }) { Text(stringResource(R.string.action_delete)) }
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Light", uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun NoteDialogPreview() {
    SousTheme {
        NoteDialog(
            title = "Edit note",
            subtitle = "From the Tue 8 Dec 2026 cook",
            initial = "Less chili next time; double the garlic.",
            onSave = {},
            onDismiss = {},
            onDelete = {},
        )
    }
}
