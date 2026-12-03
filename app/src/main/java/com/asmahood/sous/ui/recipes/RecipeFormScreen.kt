package com.asmahood.sous.ui.recipes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.components.DiscardChangesDialog
import com.asmahood.sous.ui.ingredient.SectionLabel
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.launch

/**
 * New recipe (full-screen route). [onSaved] gets the new recipe's id; [onClose] leaves without
 * saving, after confirming if anything was entered.
 */
@Composable
fun RecipeFormScreen(
    onClose: () -> Unit,
    onSaved: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RecipeFormViewModel = hiltViewModel(),
) {
    val state = viewModel.uiState
    val currentOnSaved by rememberUpdatedState(onSaved)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.savedId) {
        val id = state.savedId ?: return@LaunchedEffect
        // Delivered once, and not dropped if it arrives while the screen is still animating in.
        lifecycle.withResumed {}
        currentOnSaved(id)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.saveFailures.collect {
            launch { snackbarHostState.showSnackbar(resources.getString(R.string.recipe_msg_save_failed)) }
        }
    }
    RecipeFormScreen(
        state = state,
        actions = RecipeFormActions(
            onClose = onClose,
            onSave = viewModel::save,
            onNameChange = viewModel::onNameChange,
            onTypeChange = viewModel::onTypeChange,
            onServingsChange = viewModel::onServingsChange,
            onPrepMinutesChange = viewModel::onPrepMinutesChange,
            onCookMinutesChange = viewModel::onCookMinutesChange,
            onLeftoversKeepDaysChange = viewModel::onLeftoversKeepDaysChange,
            onFreezesWellChange = viewModel::onFreezesWellChange,
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

/** What the New recipe screen can do; the ingredient, step, photo and tag tasks add theirs here. */
internal data class RecipeFormActions(
    val onClose: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onNameChange: (String) -> Unit = {},
    val onTypeChange: (RecipeType) -> Unit = {},
    val onServingsChange: (String) -> Unit = {},
    val onPrepMinutesChange: (String) -> Unit = {},
    val onCookMinutesChange: (String) -> Unit = {},
    val onLeftoversKeepDaysChange: (String) -> Unit = {},
    val onFreezesWellChange: (Boolean) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecipeFormScreen(
    state: RecipeFormUiState,
    actions: RecipeFormActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmingDiscard by rememberSaveable { mutableStateOf(false) }
    val askBeforeClosing = state.isDirty && state.savedId == null
    val close = { if (askBeforeClosing) confirmingDiscard = true else actions.onClose() }
    // System back and the back swipe; the close button goes through `close` too.
    BackHandler(enabled = askBeforeClosing) { confirmingDiscard = true }

    if (confirmingDiscard) {
        DiscardChangesDialog(
            text = stringResource(R.string.recipe_form_discard_text),
            onDiscard = {
                confirmingDiscard = false
                actions.onClose()
            },
            onKeepEditing = { confirmingDiscard = false },
        )
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.title_new_recipe), modifier = Modifier.semantics { heading() })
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
                    TextButton(onClick = actions.onSave, enabled = !state.isSaving && state.savedId == null) {
                        Text(stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { innerPadding ->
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
            // One section per part of the recipe; later tasks slot theirs in where marked.
            // Photo (#104) goes here or beside the name once its position is designed.
            BasicsSection(state, actions)
            // Cuisine, main protein and tags (#116) go here.
            IngredientsSection(missing = RecipeField.INGREDIENTS in state.missing)
            // Steps (#103) go here.
        }
    }
}

/** Name, type, yield, times and, for mains and sides, leftovers. */
@Composable
private fun BasicsSection(state: RecipeFormUiState, actions: RecipeFormActions) {
    val form = state.form
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        OutlinedTextField(
            value = form.name,
            onValueChange = actions.onNameChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.recipe_form_name)) },
            singleLine = true,
            isError = RecipeField.NAME in state.missing,
            supportingText = requiredText(RecipeField.NAME in state.missing),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Next,
            ),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(stringResource(R.string.recipe_form_type))
            TypeChoice(selected = form.type, onSelect = actions.onTypeChange)
            if (RecipeField.TYPE in state.missing) ErrorText(stringResource(R.string.recipe_form_required))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField(
                value = form.servings,
                onValueChange = actions.onServingsChange,
                label = stringResource(R.string.recipe_form_servings),
                missing = RecipeField.SERVINGS in state.missing,
                modifier = Modifier.weight(1f),
            )
            NumberField(
                value = form.prepMinutes,
                onValueChange = actions.onPrepMinutesChange,
                label = stringResource(R.string.recipe_form_prep),
                modifier = Modifier.weight(1f),
            )
            NumberField(
                value = form.cookMinutes,
                onValueChange = actions.onCookMinutesChange,
                label = stringResource(R.string.recipe_form_cook),
                modifier = Modifier.weight(1f),
            )
        }
        if (form.hasLeftovers) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NumberField(
                    value = form.leftoversKeepDays,
                    onValueChange = actions.onLeftoversKeepDaysChange,
                    label = stringResource(R.string.recipe_form_leftovers_keep),
                    modifier = Modifier.weight(1f),
                )
                FreezesWellSwitch(
                    checked = form.freezesWell,
                    onCheckedChange = actions.onFreezesWellChange,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Main / Side / Rub / Marinade, in the order of [RecipeType]. */
@Composable
private fun TypeChoice(selected: RecipeType, onSelect: (RecipeType) -> Unit) {
    val types = RecipeType.entries
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        types.forEachIndexed { index, type ->
            // "Spice rub" doesn't fit a quarter of the row; it shows as "Rub" but reads in full.
            val fullLabel = stringResource(type.label)
            val shortLabel = if (type == RecipeType.SPICE_RUB) stringResource(R.string.recipe_type_spice_rub_short) else fullLabel
            SegmentedButton(
                selected = type == selected,
                onClick = { onSelect(type) },
                shape = SegmentedButtonDefaults.itemShape(index, types.size),
                modifier = Modifier.semantics { contentDescription = fullLabel },
                icon = {},
            ) { Text(shortLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    missing: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        isError = missing,
        supportingText = requiredText(missing),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
    )
}

@Composable
private fun FreezesWellSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.recipe_form_freezes_well),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** The ingredient lines (#102 fills this in); for now it only says there are none. */
@Composable
private fun IngredientsSection(missing: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.recipe_form_ingredients))
        if (missing) {
            ErrorText(stringResource(R.string.recipe_form_ingredients_missing))
        } else {
            Text(
                text = stringResource(R.string.recipe_form_no_ingredients),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "Required" under a field the last Save found empty; null when it isn't. */
private fun requiredText(missing: Boolean): (@Composable () -> Unit)? =
    if (missing) {
        { ErrorText(stringResource(R.string.recipe_form_required)) }
    } else {
        null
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

@Composable
private fun Preview(state: RecipeFormUiState) {
    SousTheme {
        RecipeFormScreen(state, RecipeFormActions())
    }
}

@PreviewLightDark
@Composable
private fun RecipeFormEmptyPreview() {
    Preview(RecipeFormUiState())
}

@PreviewLightDark
@Composable
private fun RecipeFormFilledPreview() {
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(
                name = "Miso salmon",
                servings = "4",
                prepMinutes = "10",
                cookMinutes = "12",
                leftoversKeepDays = "2",
                freezesWell = true,
            ),
            isDirty = true,
        ),
    )
}

@PreviewLightDark
@Composable
private fun RecipeFormRubPreview() {
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(name = "Smoky paprika rub", type = RecipeType.SPICE_RUB, servings = "8"),
            isDirty = true,
        ),
    )
}

@PreviewLightDark
@Composable
private fun RecipeFormMissingPreview() {
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(prepMinutes = "10"),
            isDirty = true,
            missing = setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS),
        ),
    )
}
