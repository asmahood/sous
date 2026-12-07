package com.asmahood.sous.ui.tags

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.launch

/** Renames and deletes custom cuisines and free-form tags. */
@Composable
fun CuisinesAndTagsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CuisinesAndTagsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                is TagMessage.RenameFailed -> resources.getString(R.string.tags_msg_rename_failed, message.name)
                is TagMessage.DeleteFailed -> resources.getString(R.string.tags_msg_delete_failed, message.name)
            }
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    CuisinesAndTagsScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onRename = viewModel::startRename,
        onDelete = viewModel::startDelete,
        onRenameTextChange = viewModel::onRenameTextChange,
        onSaveRename = viewModel::saveRename,
        onConfirmMerge = viewModel::confirmMerge,
        onCancelMerge = viewModel::cancelMerge,
        onConfirmDelete = viewModel::confirmDelete,
        onDismissDialog = viewModel::dismissDialog,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CuisinesAndTagsScreen(
    state: CuisinesAndTagsUiState,
    onBack: () -> Unit,
    onRename: (TagKind, NameRow) -> Unit,
    onDelete: (TagKind, NameRow) -> Unit,
    onRenameTextChange: (String) -> Unit,
    onSaveRename: () -> Unit,
    onConfirmMerge: () -> Unit,
    onCancelMerge: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDialog: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    when (val dialog = state.dialog) {
        is TagDialog.Rename -> RenameDialog(dialog, onRenameTextChange, onSaveRename, onDismissDialog)
        is TagDialog.ConfirmMerge -> MergeDialog(dialog, onConfirmMerge, onCancelMerge)
        is TagDialog.Delete -> DeleteDialog(dialog, onConfirmDelete, onDismissDialog)
        null -> Unit
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.title_cuisines_and_tags), modifier = Modifier.semantics { heading() })
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        if (!state.isLoaded) {
            Box(contentModifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(modifier = contentModifier, contentPadding = PaddingValues(bottom = 16.dp)) {
                section(
                    kind = TagKind.CUISINE,
                    title = R.string.tags_section_cuisines,
                    note = R.string.tags_cuisines_seeded_note,
                    empty = R.string.tags_cuisines_empty,
                    rows = state.cuisines,
                    onRename = onRename,
                    onDelete = onDelete,
                    showDivider = false,
                )
                section(
                    kind = TagKind.TAG,
                    title = R.string.tags_section_tags,
                    note = null,
                    empty = R.string.tags_tags_empty,
                    rows = state.tags,
                    onRename = onRename,
                    onDelete = onDelete,
                    showDivider = true,
                )
            }
        }
    }
}

private fun LazyListScope.section(
    kind: TagKind,
    title: Int,
    note: Int?,
    empty: Int,
    rows: List<NameRow>,
    onRename: (TagKind, NameRow) -> Unit,
    onDelete: (TagKind, NameRow) -> Unit,
    showDivider: Boolean,
) {
    item(key = "header-$kind", contentType = "header") {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (showDivider) HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
            Text(
                text = stringResource(title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                    .semantics { heading() },
            )
            val supporting = if (rows.isEmpty()) empty else note
            if (supporting != null) {
                Text(
                    text = stringResource(supporting),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
    items(rows, key = { "$kind-${it.id}" }, contentType = { "row" }) { row ->
        NameRowItem(
            row = row,
            onRename = { onRename(kind, row) },
            onDelete = { onDelete(kind, row) },
        )
    }
}

@Composable
private fun NameRowItem(row: NameRow, onRename: () -> Unit, onDelete: () -> Unit) {
    ListItem(
        headlineContent = { Text(row.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        trailingContent = {
            Row {
                IconButton(onClick = onRename) {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit),
                        contentDescription = stringResource(R.string.tags_action_rename, row.name),
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete),
                        contentDescription = stringResource(R.string.tags_action_delete, row.name),
                    )
                }
            }
        },
    )
}

@Composable
private fun RenameDialog(
    dialog: TagDialog.Rename,
    onTextChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    // The field owns the text while the dialog is open; the ViewModel only hears about changes.
    // Copying its (slightly later) text back would drop keystrokes typed in between. Starts with the
    // whole name selected so typing replaces it; reopening (e.g. after cancelling a merge) starts
    // again from the ViewModel's text.
    var field by remember(dialog.kind, dialog.row.id) {
        mutableStateOf(TextFieldValue(dialog.text, TextRange(0, dialog.text.length)))
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    when (dialog.kind) {
                        TagKind.CUISINE -> R.string.tags_rename_cuisine_title
                        TagKind.TAG -> R.string.tags_rename_tag_title
                    },
                ),
            )
        },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = {
                    field = it
                    onTextChange(it.text)
                },
                label = { Text(stringResource(R.string.tags_rename_field)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { if (dialog.canSave) onSave() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        },
        confirmButton = {
            TextButton(onClick = onSave, enabled = dialog.canSave) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun MergeDialog(dialog: TagDialog.ConfirmMerge, onMerge: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.tags_merge_title, dialog.row.name, dialog.into.name)) },
        text = { Text(stringResource(R.string.tags_merge_body, dialog.row.name, dialog.into.name)) },
        confirmButton = {
            TextButton(onClick = onMerge) { Text(stringResource(R.string.action_merge)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun DeleteDialog(dialog: TagDialog.Delete, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val count = dialog.recipeCount
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tags_delete_title, dialog.row.name)) },
        text = {
            when {
                count == null -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                count == 0 -> Text(stringResource(R.string.tags_delete_body_none))
                else -> Text(
                    pluralStringResource(
                        when (dialog.kind) {
                            TagKind.CUISINE -> R.plurals.tags_delete_cuisine_body
                            TagKind.TAG -> R.plurals.tags_delete_tag_body
                        },
                        count,
                        count,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDelete, enabled = count != null) {
                Text(
                    stringResource(R.string.action_delete),
                    color = if (count != null) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private val previewState = CuisinesAndTagsUiState(
    isLoaded = true,
    cuisines = listOf(NameRow(20, "Filipino"), NameRow(21, "Tex-Mex")),
    tags = listOf(NameRow(1, "batch cook"), NameRow(2, "weeknight")),
)

@PreviewLightDark
@Composable
private fun CuisinesAndTagsScreenPreview() {
    SousTheme {
        CuisinesAndTagsScreen(
            state = previewState,
            onBack = {},
            onRename = { _, _ -> },
            onDelete = { _, _ -> },
            onRenameTextChange = {},
            onSaveRename = {},
            onConfirmMerge = {},
            onCancelMerge = {},
            onConfirmDelete = {},
            onDismissDialog = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun CuisinesAndTagsEmptyPreview() {
    SousTheme {
        CuisinesAndTagsScreen(
            state = CuisinesAndTagsUiState(isLoaded = true),
            onBack = {},
            onRename = { _, _ -> },
            onDelete = { _, _ -> },
            onRenameTextChange = {},
            onSaveRename = {},
            onConfirmMerge = {},
            onCancelMerge = {},
            onConfirmDelete = {},
            onDismissDialog = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun DeleteDialogPreview() {
    SousTheme {
        DeleteDialog(TagDialog.Delete(TagKind.TAG, NameRow(1, "weeknight"), recipeCount = 3), onDelete = {}, onDismiss = {})
    }
}

@PreviewLightDark
@Composable
private fun MergeDialogPreview() {
    SousTheme {
        MergeDialog(
            TagDialog.ConfirmMerge(TagKind.TAG, NameRow(1, "week night"), NameRow(2, "weeknight"), "Weeknight"),
            onMerge = {},
            onCancel = {},
        )
    }
}
