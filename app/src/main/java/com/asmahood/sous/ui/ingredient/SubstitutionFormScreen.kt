package com.asmahood.sous.ui.ingredient

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.ui.components.DiscardChangesDialog
import com.asmahood.sous.ui.kitchen.AmountUnitFields
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.launch

/**
 * Add or Edit substitution (full-screen route). [onDone] leaves once it's saved, or when the
 * substitution turns out to be gone; [onClose] leaves without saving, after confirming if anything
 * changed. [onAddNewIngredient] opens New ingredient with the picker's text; the ingredient it
 * returns goes to [SubstitutionFormViewModel.onNewIngredient].
 */
@Composable
fun SubstitutionFormScreen(
    onClose: () -> Unit,
    onDone: () -> Unit,
    onAddNewIngredient: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SubstitutionFormViewModel = hiltViewModel(),
) {
    val state = viewModel.uiState
    val currentOnDone by rememberUpdatedState(onDone)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val finished = state is SubstitutionFormUiState.Gone || (state as? SubstitutionFormUiState.Loaded)?.saved == true
    LaunchedEffect(finished) {
        if (!finished) return@LaunchedEffect
        // Once, and not dropped if it arrives while the screen is still animating in.
        lifecycle.withResumed {}
        currentOnDone()
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                SubstitutionFormMessage.SaveFailed -> resources.getString(R.string.substitution_form_msg_save_failed)
            }
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    SubstitutionFormScreen(
        state = state,
        actions = SubstitutionFormActions(
            onClose = onClose,
            onSave = viewModel::save,
            onOriginalAmountChange = viewModel::onOriginalAmountChange,
            onOriginalUnitChange = viewModel::onOriginalUnitChange,
            onPartAmountChange = viewModel::onPartAmountChange,
            onPartUnitChange = viewModel::onPartUnitChange,
            onRemovePart = viewModel::onRemovePart,
            onNoteChange = viewModel::onNoteChange,
            onTwoWayChange = viewModel::onTwoWayChange,
            onOpenPicker = viewModel::onOpenPicker,
            onPickerQueryChange = viewModel::onPickerQueryChange,
            onPick = viewModel::onPick,
            onDismissPicker = viewModel::onDismissPicker,
            onAddNewIngredient = { query ->
                viewModel.onAddNewIngredient()
                onAddNewIngredient(query)
            },
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

/** What the form's controls do. */
internal data class SubstitutionFormActions(
    val onClose: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onOriginalAmountChange: (String) -> Unit = {},
    val onOriginalUnitChange: (String?) -> Unit = {},
    val onPartAmountChange: (key: Long, String) -> Unit = { _, _ -> },
    val onPartUnitChange: (key: Long, String?) -> Unit = { _, _ -> },
    val onRemovePart: (key: Long) -> Unit = {},
    val onNoteChange: (String) -> Unit = {},
    val onTwoWayChange: (Boolean) -> Unit = {},
    val onOpenPicker: () -> Unit = {},
    val onPickerQueryChange: (String) -> Unit = {},
    val onPick: (Long) -> Unit = {},
    val onDismissPicker: () -> Unit = {},
    val onAddNewIngredient: (String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubstitutionFormScreen(
    state: SubstitutionFormUiState,
    actions: SubstitutionFormActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val loaded = state as? SubstitutionFormUiState.Loaded
    var confirmingDiscard by rememberSaveable { mutableStateOf(false) }
    val askBeforeClosing = loaded != null && loaded.isDirty && !loaded.saved
    val close = { if (askBeforeClosing) confirmingDiscard = true else actions.onClose() }
    // System back and the back swipe; the close button goes through `close` too.
    BackHandler(enabled = askBeforeClosing) { confirmingDiscard = true }

    if (confirmingDiscard) {
        DiscardChangesDialog(
            text = stringResource(R.string.substitution_form_discard_text),
            onDiscard = {
                confirmingDiscard = false
                actions.onClose()
            },
            onKeepEditing = { confirmingDiscard = false },
        )
    }
    loaded?.picker?.let { PartPickerSheet(it, actions) }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (loaded?.isEdit == true) R.string.title_edit_substitution else R.string.title_add_substitution,
                        ),
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.action_close),
                        )
                    }
                },
                actions = {
                    TextButton(onClick = actions.onSave, enabled = loaded?.canSave == true) {
                        Text(stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { innerPadding ->
        if (loaded == null) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (loaded.showSeedWarning) SeedWarning()
            OriginalSection(loaded, actions)
            PartsSection(loaded, actions)
            OutlinedTextField(
                value = loaded.fields.note,
                onValueChange = actions.onNoteChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.substitution_form_note)) },
                placeholder = { Text(stringResource(R.string.substitution_form_note_hint)) },
                maxLines = 3,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            TwoWaySwitch(loaded.fields, actions.onTwoWayChange)
        }
    }
}

/** Saving a built-in substitution makes it the user's; the seed then leaves it alone. */
@Composable
private fun SeedWarning() {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(R.string.substitution_form_seed_warning),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(12.dp),
        )
    }
}

/** The ingredient replaced (fixed) and how much of it. */
@Composable
private fun OriginalSection(state: SubstitutionFormUiState.Loaded, actions: SubstitutionFormActions) {
    val original = state.fields.original
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.substitution_form_replaces))
        Text(
            text = original.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        AmountUnitFields(
            amount = original.amount,
            unit = original.unit,
            units = original.units,
            baseUnitName = original.units.firstOrNull(),
            onAmountChange = actions.onOriginalAmountChange,
            onUnitChange = actions.onOriginalUnitChange,
            amountError = state.errors.originalAmount,
        )
        if (state.errors.originalAmount) ErrorText(stringResource(R.string.substitution_form_amount_error))
    }
}

/** What replaces it: each part with its amount, and a button to add another. */
@Composable
private fun PartsSection(state: SubstitutionFormUiState.Loaded, actions: SubstitutionFormActions) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(stringResource(R.string.substitution_form_with))
        state.fields.parts.forEach { part ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = part.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { actions.onRemovePart(part.key) }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.substitution_form_remove_part, part.name),
                        )
                    }
                }
                val amountError = part.key in state.errors.partAmounts
                AmountUnitFields(
                    amount = part.amount,
                    unit = part.unit,
                    units = part.units,
                    baseUnitName = part.units.firstOrNull(),
                    onAmountChange = { actions.onPartAmountChange(part.key, it) },
                    onUnitChange = { actions.onPartUnitChange(part.key, it) },
                    amountError = amountError,
                )
                if (amountError) ErrorText(stringResource(R.string.substitution_form_amount_error))
            }
        }
        if (state.errors.noParts) ErrorText(stringResource(R.string.substitution_form_no_parts))
        TextButton(onClick = actions.onOpenPicker) {
            Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null)
            Text(stringResource(R.string.substitution_form_add_part), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** "Works both ways": only with a single part. */
@Composable
private fun TwoWaySwitch(fields: SubstitutionFormFields, onCheckedChange: (Boolean) -> Unit) {
    val enabled = fields.twoWayAvailable
    val checked = fields.twoWay && enabled
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ingredient_substitution_two_way),
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
        Text(
            text = stringResource(
                if (enabled || fields.parts.isEmpty()) {
                    R.string.substitution_form_two_way_help
                } else {
                    R.string.substitution_form_two_way_unavailable
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Catalog search for a part, then add-as-new. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PartPickerSheet(picker: PartPickerState, actions: SubstitutionFormActions) {
    ModalBottomSheet(
        onDismissRequest = actions.onDismissPicker,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Text(
                text = stringResource(R.string.substitution_form_add_part),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .semantics { heading() },
            )
            OutlinedTextField(
                value = picker.query,
                onValueChange = actions.onPickerQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text(stringResource(R.string.catalog_search_hint)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            IngredientPickerResults(
                query = picker.query,
                results = picker.rows,
                onPick = actions.onPick,
                onAddNew = actions.onAddNewIngredient,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

// ---- Previews ----------------------------------------------------------------------------

private val previewOriginal = SubstitutionAmountField(
    key = 0,
    ingredientId = 1,
    name = "Buttermilk",
    amount = "1",
    unit = "cup",
    units = listOf("ml", "l", "cup", "tbsp", "tsp"),
)

private val previewParts = listOf(
    SubstitutionAmountField(1, 2, "Milk", "1", "cup", listOf("ml", "cup")),
    SubstitutionAmountField(2, 3, "Lemon juice", "1", "tbsp", listOf("ml", "tbsp")),
)

@PreviewLightDark
@Composable
private fun SubstitutionFormEditSeededPreview() {
    SousTheme {
        SubstitutionFormScreen(
            state = SubstitutionFormUiState.Loaded(
                fields = SubstitutionFormFields(previewOriginal, previewParts, note = "Let it stand 5 minutes"),
                isEdit = true,
                showSeedWarning = true,
            ),
            actions = SubstitutionFormActions(),
        )
    }
}

@PreviewLightDark
@Composable
private fun SubstitutionFormErrorsPreview() {
    SousTheme {
        SubstitutionFormScreen(
            state = SubstitutionFormUiState.Loaded(
                fields = SubstitutionFormFields(previewOriginal.copy(amount = "0")),
                showErrors = true,
            ),
            actions = SubstitutionFormActions(),
        )
    }
}
