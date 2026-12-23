package com.asmahood.sous.ui.recipes

import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.data.importer.UnsureField
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.engine.importer.ImportedComponent
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.recipes.ParsedIngredientLine
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.ui.components.DiscardChangesDialog
import com.asmahood.sous.ui.ingredient.IngredientPickerResults
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.ingredient.SectionLabel
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.launch

/**
 * New recipe or Edit recipe (full-screen route). [onSaved] gets the saved recipe's id; [onClose]
 * leaves without saving, after confirming if anything changed. [onAddNewIngredient] opens New
 * ingredient with the picker's text; the ingredient it returns goes to
 * [RecipeFormViewModel.onNewIngredient]. When editing, [onGone] leaves once the recipe is found
 * missing (deleted elsewhere).
 */
@Composable
fun RecipeFormScreen(
    onClose: () -> Unit,
    onSaved: (Long) -> Unit,
    onAddNewIngredient: (String) -> Unit,
    modifier: Modifier = Modifier,
    onGone: () -> Unit = onClose,
    /** Comes with › New (#388): opens a new recipe of this type suiting this protein, which returns its id when saved. */
    onNewSeasoning: (RecipeType, Protein?) -> Unit = { _, _ -> },
    /** An import's own seasoning (#391): opens it in a new recipe form, which returns its id like [onNewSeasoning]. */
    onOwnSeasoning: (OwnSeasoningForm) -> Unit = {},
    viewModel: RecipeFormViewModel = hiltViewModel(),
) {
    val state = viewModel.uiState
    val currentOnSaved by rememberUpdatedState(onSaved)
    val currentOnGone by rememberUpdatedState(onGone)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Each delivered once, and not dropped if it arrives while the screen is still animating in.
    LaunchedEffect(state.savedId) {
        val id = state.savedId ?: return@LaunchedEffect
        lifecycle.withResumed {}
        currentOnSaved(id)
    }
    LaunchedEffect(state.recipeGone) {
        if (!state.recipeGone) return@LaunchedEffect
        lifecycle.withResumed {}
        currentOnGone()
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val currentOnOwnSeasoning by rememberUpdatedState(onOwnSeasoning)
    LaunchedEffect(viewModel) {
        viewModel.ownSeasoningForms.collect {
            lifecycle.withResumed {}
            currentOnOwnSeasoning(it)
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.saveFailures.collect {
            launch { snackbarHostState.showSnackbar(resources.getString(R.string.recipe_msg_save_failed)) }
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.photoFailures.collect {
            launch { snackbarHostState.showSnackbar(resources.getString(R.string.recipe_msg_photo_failed)) }
        }
    }
    // The photo picker needs no storage permission; the camera app needs no CAMERA permission
    // from us, as the manifest doesn't declare it.
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        viewModel.onPhotoPicked(it)
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) {
        viewModel.onPhotoTaken(it)
    }
    val packageManager = LocalContext.current.packageManager
    val canTakePhoto = remember(packageManager) { packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.tagSaveFailures.collect {
            launch { snackbarHostState.showSnackbar(resources.getString(R.string.recipe_msg_tags_save_failed)) }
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
            onAddLine = viewModel::onAddLine,
            onLineChange = viewModel::onLineChange,
            onLineOptionalChange = viewModel::onLineOptionalChange,
            onRemoveLine = viewModel::onRemoveLine,
            onLineNext = viewModel::onLineNext,
            onLineFocused = viewModel::onLineFocused,
            onOpenPicker = viewModel::onOpenPicker,
            onPickerQueryChange = viewModel::onPickerQueryChange,
            onPick = viewModel::onPick,
            onDismissPicker = viewModel::onDismissPicker,
            onUnitAnswerChange = viewModel::onUnitAnswerChange,
            onAddStep = viewModel::onAddStep,
            onStepChange = viewModel::onStepChange,
            onRemoveStep = viewModel::onRemoveStep,
            onStepNext = viewModel::onStepNext,
            onStepFocused = viewModel::onStepFocused,
            onMoveStep = viewModel::onMoveStep,
            onOpenCuisineSheet = viewModel::onOpenCuisineSheet,
            onDismissCuisineSheet = viewModel::onDismissCuisineSheet,
            onToggleCuisine = viewModel::onToggleCuisine,
            onAddCuisine = viewModel::onAddCuisine,
            onRemoveCuisine = viewModel::onRemoveCuisine,
            onMainProteinChange = viewModel::onMainProteinChange,
            onSeasoningChange = viewModel::onSeasoningChange,
            onOpenComesWith = viewModel::onOpenComesWith,
            onDismissComesWith = viewModel::onDismissComesWith,
            onComesWithChange = viewModel::onComesWithChange,
            onNewComesWith = { type, protein ->
                viewModel.onNewComesWith()
                onNewSeasoning(type, protein)
            },
            onMarinateMinHoursChange = viewModel::onMarinateMinHoursChange,
            onMarinateMaxHoursChange = viewModel::onMarinateMaxHoursChange,
            onToggleSuits = viewModel::onToggleSuits,
            onTagQueryChange = viewModel::onTagQueryChange,
            onAddTag = viewModel::onAddTag,
            onRemoveTag = viewModel::onRemoveTag,
            onChooseFromGallery = {
                pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onTakePhoto = {
                try {
                    takePhoto.launch(viewModel.photoCaptureUri())
                } catch (e: ActivityNotFoundException) {
                    scope.launch {
                        snackbarHostState.showSnackbar(resources.getString(R.string.recipe_msg_camera_unavailable))
                    }
                }
            },
            onRemovePhoto = viewModel::onRemovePhoto,
            onUsePageAsPhoto = viewModel::onUsePageAsPhoto,
            onConfirmLine = viewModel::onConfirmLine,
            onLineScrolled = viewModel::onLineScrolled,
            onSaveAnyway = viewModel::onSaveAnyway,
            onDismissDuplicate = viewModel::onDismissDuplicate,
            onComesWithOwn = viewModel::onComesWithOwn,
            onSaveOwnSeasoning = viewModel::onSaveOwnSeasoning,
            onKeepOwnSeasoning = viewModel::onKeepOwnSeasoning,
            onDismissOwnSeasoning = viewModel::onDismissOwnSeasoning,
            onAddNewIngredient = { name ->
                viewModel.onAddNewIngredient()
                onAddNewIngredient(name)
            },
        ),
        snackbarHostState = snackbarHostState,
        canTakePhoto = canTakePhoto,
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
    val onSeasoningChange: (Seasoning) -> Unit = {},
    val onOpenComesWith: () -> Unit = {},
    val onDismissComesWith: () -> Unit = {},
    /** Picks what the dish comes with: a recipe's id, or null for None. */
    val onComesWithChange: (Long?) -> Unit = {},
    /** Comes with › New: a new recipe of this type, suiting this protein. */
    val onNewComesWith: (RecipeType, Protein?) -> Unit = { _, _ -> },
    /** Comes with › the import's own seasoning (#391). */
    val onComesWithOwn: () -> Unit = {},
    /** Save's offer (#391): save the import's own seasoning as its own recipe first. */
    val onSaveOwnSeasoning: () -> Unit = {},
    /** Save's offer (#391): put its lines back in this recipe instead. */
    val onKeepOwnSeasoning: () -> Unit = {},
    val onDismissOwnSeasoning: () -> Unit = {},
    val onMarinateMinHoursChange: (String) -> Unit = {},
    val onMarinateMaxHoursChange: (String) -> Unit = {},
    val onAddLine: () -> Unit = {},
    val onLineChange: (id: Long, text: String) -> Unit = { _, _ -> },
    val onLineOptionalChange: (id: Long, optional: Boolean) -> Unit = { _, _ -> },
    val onRemoveLine: (id: Long) -> Unit = {},
    val onLineNext: (id: Long) -> Unit = {},
    val onLineFocused: () -> Unit = {},
    /** Opens the ingredient picker for a row. */
    val onOpenPicker: (lineId: Long) -> Unit = {},
    val onPickerQueryChange: (String) -> Unit = {},
    /** Links the picker's row to the ingredient with this id. */
    val onPick: (ingredientId: Long) -> Unit = {},
    val onDismissPicker: () -> Unit = {},
    /** The answer typed into a row's "1 cup ≈ ___ g" prompt. */
    val onUnitAnswerChange: (UnitKey, String) -> Unit = { _, _ -> },
    /** The picker's "Add as a new ingredient", with the text to add. */
    val onAddNewIngredient: (String) -> Unit = {},
    val onAddStep: () -> Unit = {},
    val onStepChange: (id: Long, text: String) -> Unit = { _, _ -> },
    val onRemoveStep: (id: Long) -> Unit = {},
    val onStepNext: (id: Long) -> Unit = {},
    val onStepFocused: () -> Unit = {},
    /** Moves a step to this index among the steps (drag, Move up, Move down). */
    val onMoveStep: (id: Long, toIndex: Int) -> Unit = { _, _ -> },
    val onOpenCuisineSheet: () -> Unit = {},
    val onDismissCuisineSheet: () -> Unit = {},
    /** Picks or un-picks a cuisine in the sheet. */
    val onToggleCuisine: (name: String) -> Unit = {},
    /** Picks a cuisine by name, the user's own if it isn't listed. */
    val onAddCuisine: (name: String) -> Unit = {},
    val onRemoveCuisine: (name: String) -> Unit = {},
    /** Picks the main protein; null goes back to the suggestion. */
    val onMainProteinChange: (Protein?) -> Unit = {},
    val onToggleSuits: (Protein) -> Unit = {},
    val onTagQueryChange: (String) -> Unit = {},
    val onAddTag: (name: String) -> Unit = {},
    val onRemoveTag: (name: String) -> Unit = {},
    /** Opens the photo picker. */
    val onChooseFromGallery: () -> Unit = {},
    /** Opens the camera app. */
    val onTakePhoto: () -> Unit = {},
    val onRemovePhoto: () -> Unit = {},
    /** Use as recipe photo on one of an import's photos (#17 AC4), by index. */
    val onUsePageAsPhoto: (Int) -> Unit = {},
    /** "Looks right" on an imported row flagged for a check. */
    val onConfirmLine: (id: Long) -> Unit = {},
    val onLineScrolled: () -> Unit = {},
    /** Saves an import whose page another recipe already has. */
    val onSaveAnyway: () -> Unit = {},
    val onDismissDuplicate: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecipeFormScreen(
    state: RecipeFormUiState,
    actions: RecipeFormActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /** Whether the device has a camera, so the photo menu offers Take photo. */
    canTakePhoto: Boolean = true,
) {
    var confirmingDiscard by rememberSaveable { mutableStateOf(false) }
    val askBeforeClosing = state.isDirty && state.savedId == null && !state.recipeGone
    val close = { if (askBeforeClosing) confirmingDiscard = true else actions.onClose() }
    // System back and the back swipe; the close button goes through `close` too.
    BackHandler(enabled = askBeforeClosing) { confirmingDiscard = true }

    if (confirmingDiscard) {
        DiscardChangesDialog(
            text = stringResource(if (state.isEdit) R.string.recipe_form_discard_edit_text else R.string.recipe_form_discard_text),
            onDiscard = {
                confirmingDiscard = false
                actions.onClose()
            },
            onKeepEditing = { confirmingDiscard = false },
        )
    }

    state.duplicateOf?.let { existing ->
        AlertDialog(
            onDismissRequest = actions.onDismissDuplicate,
            title = { Text(stringResource(R.string.recipe_form_duplicate_title)) },
            text = { Text(stringResource(R.string.recipe_form_duplicate_text, existing.name)) },
            confirmButton = {
                TextButton(onClick = actions.onSaveAnyway) { Text(stringResource(R.string.recipe_form_duplicate_save)) }
            },
            dismissButton = {
                TextButton(onClick = actions.onDismissDuplicate) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    if (state.ownSeasoningOffer) {
        state.pendingOwnSeasoning?.let { own -> OwnSeasoningDialog(own, actions) }
    }

    state.picker?.let { picker ->
        val row = state.form.lines.firstOrNull { it.id == picker.lineId }
        LinePickerSheet(picker = picker, lineText = row?.ingredientText.orEmpty(), actions = actions)
    }

    if (state.comesWithSheetOpen) {
        state.comesWithType?.let { type -> ComesWithSheet(state, type, actions) }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(if (state.isEdit) R.string.title_edit_recipe else R.string.title_new_recipe),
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
                    TextButton(onClick = actions.onSave, enabled = state.canAct) {
                        Text(stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { innerPadding ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        if (state.importExpired) {
            Box(Modifier.fillMaxSize().padding(innerPadding).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.recipe_form_import_expired),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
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
            state.importedFrom?.let { host ->
                Text(
                    text = stringResource(R.string.recipe_form_imported_from, host),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.pages.isNotEmpty()) ImportPhotosSection(state.pages, actions.onUsePageAsPhoto)
            // One section per part of the recipe.
            PhotoSection(state, actions, canTakePhoto)
            BasicsSection(state, actions)
            TaggingSection(state, actions)
            IngredientsSection(state, actions)
            StepsSection(state, actions)
        }
    }
}

/**
 * Name, type, yield, times and, for mains and sides, leftovers, seasoning and what it comes with;
 * for a marinated main, its marinating time (#387).
 */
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
            supportingText = requiredText(RecipeField.NAME in state.missing)
                ?: unsureText(UnsureField.NAME in state.unsureFields),
            colors = unsureColors(UnsureField.NAME in state.unsureFields),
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
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NumberField(
                    value = form.servings,
                    onValueChange = actions.onServingsChange,
                    label = stringResource(R.string.recipe_form_servings),
                    missing = RecipeField.SERVINGS in state.missing,
                    unsure = UnsureField.SERVINGS in state.unsureFields,
                    modifier = Modifier.weight(1f),
                )
                NumberField(
                    value = form.prepMinutes,
                    onValueChange = actions.onPrepMinutesChange,
                    label = stringResource(R.string.recipe_form_prep),
                    unsure = UnsureField.TIMES in state.unsureFields,
                    modifier = Modifier.weight(1f),
                )
                NumberField(
                    value = form.cookMinutes,
                    onValueChange = actions.onCookMinutesChange,
                    label = stringResource(R.string.recipe_form_cook),
                    unsure = UnsureField.TIMES in state.unsureFields,
                    modifier = Modifier.weight(1f),
                )
            }
            if (UnsureField.SERVINGS in state.unsureFields || UnsureField.TIMES in state.unsureFields) {
                UnsureNote(stringResource(R.string.recipe_form_unsure_numbers), Modifier.padding(start = 16.dp))
            }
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
        if (form.hasSeasoning) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.recipe_form_seasoning))
                SeasoningChoice(choices = form.seasoningChoices, selected = form.effectiveSeasoning, onSelect = actions.onSeasoningChange)
            }
        }
        if (state.comesWithType != null) {
            ComesWithField(state, actions.onOpenComesWith)
        }
        if (form.hasMarinateHours) {
            MarinateHoursRow(state, actions)
        }
    }
}

/**
 * The type's seasoning [choices], one chip each, wrapping like the Type row (#388): None / Rubbed /
 * Marinated / Sauced for a main, None / Seasoned / Glazed / Dressed / Sauced for a side.
 */
@Composable
private fun SeasoningChoice(choices: List<Seasoning>, selected: Seasoning, onSelect: (Seasoning) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().selectableGroup(),
    ) {
        choices.forEach { seasoning ->
            FilterChip(
                selected = seasoning == selected,
                onClick = { onSelect(seasoning) },
                label = { Text(stringResource(seasoningLabel(seasoning)), maxLines = 1) },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
        }
    }
}

/**
 * What a seasoned dish comes with (#388), like the cookbook's own marinade: its name or None.
 * Tapping it opens [ComesWithSheet].
 */
@Composable
private fun ComesWithField(state: RecipeFormUiState, onOpen: () -> Unit) {
    val own = state.pendingOwnSeasoning
    val value = state.comesWith?.name
        ?: own?.let { stringResource(R.string.recipe_form_comes_with_own_value, it.name) }
        ?: stringResource(R.string.recipe_form_comes_with_none)
    val label = stringResource(R.string.recipe_form_comes_with)
    val description = stringResource(R.string.recipe_form_comes_with_value, value)
    Box {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },
            supportingText = {
                Text(stringResource(if (own != null) R.string.recipe_form_comes_with_own_hint else R.string.recipe_form_comes_with_hint))
            },
            trailingIcon = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
            singleLine = true,
        )
        // Over the field, so a tap anywhere on it opens the sheet; the supporting text stays below.
        Box(
            Modifier
                .matchParentSize()
                .padding(bottom = 24.dp)
                .clickable(onClick = onOpen)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                },
        )
    }
}

/**
 * Comes with's choices (#388): None, New (a new recipe of [type]) and the library's recipes of
 * [type], those that suit the dish first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComesWithSheet(state: RecipeFormUiState, type: RecipeType, actions: RecipeFormActions) {
    val selected = state.comesWith?.id
    val own = state.ownSeasoning?.takeIf { it.type == type }
    val ownSelected = state.pendingOwnSeasoning != null
    ModalBottomSheet(
        onDismissRequest = actions.onDismissComesWith,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp)
                .selectableGroup()
                .testTag(COMES_WITH_SHEET_TAG),
        ) {
            Text(
                text = stringResource(R.string.recipe_form_comes_with),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { heading() },
            )
            if (own != null) {
                ComesWithRow(
                    text = stringResource(R.string.recipe_form_comes_with_own_value, own.name),
                    selected = ownSelected,
                    onClick = actions.onComesWithOwn,
                )
            }
            ComesWithRow(
                text = stringResource(R.string.recipe_form_comes_with_none),
                selected = selected == null && !ownSelected,
                onClick = { actions.onComesWithChange(null) },
            )
            ListItem(
                headlineContent = { Text(stringResource(newSeasoningLabel(type))) },
                leadingContent = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                modifier = Modifier.clickable { actions.onNewComesWith(type, state.suitsProtein) },
            )
            state.comesWithOptions.forEach { option ->
                ComesWithRow(text = option.name, selected = option.id == selected, onClick = { actions.onComesWithChange(option.id) })
            }
        }
    }
}

/**
 * Save's offer for an import's own seasoning (#391): save it as its own recipe and link it, or keep
 * its lines in this recipe.
 */
@Composable
private fun OwnSeasoningDialog(own: ImportedComponent, actions: RecipeFormActions) {
    val kind = stringResource(seasoningKindWord(own.type))
    val count = own.ingredientLines.size
    AlertDialog(
        onDismissRequest = actions.onDismissOwnSeasoning,
        title = { Text(stringResource(R.string.recipe_form_own_title, kind)) },
        text = { Text(pluralStringResource(R.plurals.recipe_form_own_text, count, kind, count, own.name)) },
        confirmButton = {
            TextButton(onClick = actions.onSaveOwnSeasoning) { Text(stringResource(R.string.recipe_form_own_save, kind)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onKeepOwnSeasoning) { Text(stringResource(R.string.recipe_form_own_keep)) }
        },
    )
}

/** "marinade" and so on: the kind of seasoning a recipe of [type] is, in a sentence. */
internal fun seasoningKindWord(type: RecipeType): Int = when (type) {
    RecipeType.MARINADE -> R.string.recipe_form_own_kind_marinade
    RecipeType.GLAZE -> R.string.recipe_form_own_kind_glaze
    RecipeType.DRESSING -> R.string.recipe_form_own_kind_dressing
    RecipeType.SAUCE -> R.string.recipe_form_own_kind_sauce
    RecipeType.SPICE_RUB, RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT ->
        R.string.recipe_form_own_kind_rub
}

/** The Comes with sheet's list, for tests. */
internal const val COMES_WITH_SHEET_TAG = "comesWithSheet"

/** One choice in [ComesWithSheet], ticked when [selected]. */
@Composable
private fun ComesWithRow(text: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text) },
        trailingContent = if (selected) {
            { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
        } else {
            null
        },
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    )
}

/** "New marinade" and so on, for Comes with › New of [type]. */
internal fun newSeasoningLabel(type: RecipeType): Int = when (type) {
    RecipeType.MARINADE -> R.string.recipe_form_comes_with_new_marinade
    RecipeType.GLAZE -> R.string.recipe_form_comes_with_new_glaze
    RecipeType.DRESSING -> R.string.recipe_form_comes_with_new_dressing
    RecipeType.SAUCE -> R.string.recipe_form_comes_with_new_sauce
    RecipeType.SPICE_RUB, RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT ->
        R.string.recipe_form_comes_with_new_rub
}

internal fun seasoningLabel(seasoning: Seasoning): Int = when (seasoning) {
    Seasoning.NONE -> R.string.recipe_seasoning_none
    Seasoning.RUBBED -> R.string.recipe_seasoning_rubbed
    Seasoning.MARINATED -> R.string.recipe_seasoning_marinated
    Seasoning.SEASONED -> R.string.recipe_seasoning_seasoned
    Seasoning.GLAZED -> R.string.recipe_seasoning_glazed
    Seasoning.DRESSED -> R.string.recipe_seasoning_dressed
    Seasoning.SAUCED -> R.string.recipe_seasoning_sauced
}

/** A marinated main's "at least N h" and optional "no more than N h" (#387). */
@Composable
private fun MarinateHoursRow(state: RecipeFormUiState, actions: RecipeFormActions) {
    val form = state.form
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HoursField(
            value = form.marinateMinHours,
            onValueChange = actions.onMarinateMinHoursChange,
            label = stringResource(R.string.recipe_form_marinate_min),
            error = when {
                RecipeField.MARINATE_MIN_HOURS in state.missing -> stringResource(R.string.recipe_form_required)
                RecipeField.MARINATE_MIN_HOURS in state.outOfRange -> stringResource(R.string.recipe_form_marinate_positive)
                else -> null
            },
            modifier = Modifier.weight(1f),
        )
        HoursField(
            value = form.marinateMaxHours,
            onValueChange = actions.onMarinateMaxHoursChange,
            label = stringResource(R.string.recipe_form_marinate_max),
            error = when {
                RecipeField.MARINATE_MAX_HOURS !in state.outOfRange -> null
                (RecipeFormFields.parseHours(form.marinateMaxHours) ?: 0.0) <= 0 ->
                    stringResource(R.string.recipe_form_marinate_positive)
                else -> stringResource(R.string.recipe_form_marinate_max_below_min)
            },
            hint = stringResource(R.string.recipe_form_optional),
            modifier = Modifier.weight(1f),
        )
    }
}

/** A number of hours, decimals allowed, with an "h" suffix; [error] shows under it, else [hint]. */
@Composable
private fun HoursField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
    modifier: Modifier = Modifier,
    hint: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        suffix = { Text(stringResource(R.string.recipe_form_hours_suffix)) },
        singleLine = true,
        isError = error != null,
        supportingText = when {
            error != null -> {
                { ErrorText(error) }
            }
            hint != null -> {
                { Text(hint) }
            }
            else -> null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
    )
}

/**
 * Main / Side / Spice rub / Marinade / Glaze / Dressing, in the order of [RecipeType]: one chip
 * each, wrapping onto a second line on a phone, exactly one selected.
 */
@Composable
private fun TypeChoice(selected: RecipeType, onSelect: (RecipeType) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().selectableGroup(),
    ) {
        RecipeType.entries.forEach { type ->
            FilterChip(
                selected = type == selected,
                onClick = { onSelect(type) },
                label = { Text(stringResource(type.label), maxLines = 1) },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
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
    /** AI wasn't sure of it (#17 AC3): outlined in the tertiary colour, with a note under the row. */
    unsure: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        isError = missing,
        colors = unsureColors(unsure),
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

/**
 * The ingredient lines: one text field per line, with its parsed parts and catalog link
 * underneath.
 */
@Composable
private fun IngredientsSection(state: RecipeFormUiState, actions: RecipeFormActions) {
    val lines = state.form.lines
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.recipe_form_ingredients))
        if (RecipeField.INGREDIENTS in state.missing) {
            ErrorText(stringResource(R.string.recipe_form_ingredients_missing))
        }
        lines.forEachIndexed { index, row ->
            key(row.id) {
                IngredientLine(
                    row = row,
                    isLast = index == lines.lastIndex,
                    unlinked = index in state.unlinkedLines,
                    unconfirmed = index in state.unconfirmedLines,
                    scrollTo = row.id == state.scrollToLineId,
                    requestFocus = row.id == state.focusLineId,
                    unitAnswer = row.unitPrompt?.let { state.unitAnswers[it.key] }.orEmpty(),
                    actions = actions,
                )
            }
        }
        TextButton(onClick = actions.onAddLine) {
            Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.recipe_form_add_ingredient))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun IngredientLine(
    row: IngredientLineRow,
    isLast: Boolean,
    unlinked: Boolean,
    unconfirmed: Boolean,
    scrollTo: Boolean,
    requestFocus: Boolean,
    unitAnswer: String,
    actions: RecipeFormActions,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(requestFocus) {
        if (!requestFocus) return@LaunchedEffect
        // The row may only just have been added; wait a frame for its field to be placed.
        withFrameNanos {}
        focusRequester.requestFocus()
        actions.onLineFocused()
    }
    val focusManager = LocalFocusManager.current
    // The field only scrolls itself into view; while it's focused, keep its parsed parts and
    // error in view too, as they appear and as the keyboard opens.
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(focused, row.parsed != null, unlinked, row.unitPrompt != null, imeVisible) {
        if (focused) bringIntoViewRequester.bringIntoView()
    }
    // Save found this row needing attention.
    LaunchedEffect(scrollTo) {
        if (!scrollTo) return@LaunchedEffect
        withFrameNanos {}
        bringIntoViewRequester.bringIntoView()
        actions.onLineScrolled()
    }
    // The field's options and decoration stay the same whatever the text: changing them while
    // typing restarts the keyboard's connection, which drops the keys typed meanwhile.
    Column(Modifier.bringIntoViewRequester(bringIntoViewRequester)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = row.text,
                onValueChange = { actions.onLineChange(row.id, it) },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focused = it.isFocused },
                placeholder = { Text(stringResource(R.string.recipe_line_placeholder)) },
                singleLine = true,
                isError = unlinked || unconfirmed,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(
                    onNext = {
                        // A blank last row has nothing to follow, so Next just closes the keyboard.
                        if (isLast && row.text.isBlank()) focusManager.clearFocus() else actions.onLineNext(row.id)
                    },
                ),
            )
            val removeLabel = if (row.text.isBlank()) {
                stringResource(R.string.recipe_line_remove_blank)
            } else {
                stringResource(R.string.recipe_line_remove, row.text.trim())
            }
            IconButton(onClick = { actions.onRemoveLine(row.id) }) {
                Icon(painter = painterResource(R.drawable.ic_close), contentDescription = removeLabel)
            }
        }
        // Under the field rather than its supportingText, for the reason above. Inset like
        // supportingText, and short of the remove button.
        if (row.parsed != null || unlinked || unconfirmed) {
            Column(Modifier.padding(start = 16.dp, top = 4.dp, end = 64.dp)) {
                row.parsed?.let { ParsedParts(it) }
                row.parsed?.let { parsed ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinkChip(
                            row = row,
                            unlinked = unlinked || unconfirmed,
                            onClick = { actions.onOpenPicker(row.id) },
                        )
                        OptionalChip(
                            optional = parsed.optional,
                            lineText = row.text.trim(),
                            onOptionalChange = { actions.onLineOptionalChange(row.id, it) },
                        )
                    }
                }
                if (row.needsConfirm && (row.link != null || row.unsureText)) {
                    CheckMatchRow(unsureText = row.unsureText, onConfirm = { actions.onConfirmLine(row.id) })
                }
                if (unconfirmed) {
                    ErrorText(stringResource(R.string.recipe_line_unconfirmed))
                } else if (unlinked) {
                    ErrorText(stringResource(R.string.recipe_line_unlinked))
                }
                row.unitPrompt?.let { prompt ->
                    UnitPromptRow(
                        prompt = prompt,
                        answer = unitAnswer,
                        onAnswerChange = { actions.onUnitAnswerChange(prompt.key, it) },
                    )
                }
            }
        }
    }
}

/**
 * The method: one field per step, in order. A step moves by dragging its handle, or with the
 * Move up / Move down accessibility actions on its handle and field.
 */
@Composable
private fun StepsSection(state: RecipeFormUiState, actions: RecipeFormActions) {
    val steps = state.form.steps
    val currentSteps by rememberUpdatedState(steps)
    val currentOnMoveStep by rememberUpdatedState(actions.onMoveStep)
    val gap = 8.dp
    val gapPx = with(LocalDensity.current) { gap.toPx() }
    // The step being dragged and how far it is from its place in the list. As it passes halfway
    // over a neighbour the two swap, and the offset is reduced by the distance its place moved,
    // so the row stays under the finger.
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Long, Int>() }
    val scope = rememberCoroutineScope()
    var settleJob by remember { mutableStateOf<Job?>(null) }

    fun onDrag(id: Long, delta: Float) {
        dragOffset += delta
        val list = currentSteps
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return
        val next = list.getOrNull(index + 1)
        val previous = list.getOrNull(index - 1)
        if (dragOffset > 0 && next != null) {
            val distance = (heights[next.id] ?: return) + gapPx
            if (dragOffset > distance / 2) {
                dragOffset -= distance
                currentOnMoveStep(id, index + 1)
            }
        } else if (dragOffset < 0 && previous != null) {
            val distance = (heights[previous.id] ?: return) + gapPx
            if (-dragOffset > distance / 2) {
                dragOffset += distance
                currentOnMoveStep(id, index - 1)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        SectionLabel(stringResource(R.string.recipe_form_steps))
        if (UnsureField.STEPS in state.unsureFields) UnsureBanner(stringResource(R.string.recipe_form_unsure_steps))
        steps.forEachIndexed { index, step ->
            key(step.id) {
                val dragging = step.id == draggingId
                StepField(
                    step = step,
                    index = index,
                    count = steps.size,
                    dragging = dragging,
                    requestFocus = step.id == state.focusStepId,
                    actions = actions,
                    modifier = Modifier
                        .onSizeChanged { heights[step.id] = it.height }
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging) dragOffset else 0f },
                    handleModifier = Modifier.pointerInput(step.id) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                settleJob?.cancel()
                                draggingId = step.id
                                dragOffset = 0f
                            },
                            onDragEnd = {
                                settleJob = scope.launch {
                                    animate(dragOffset, 0f) { value, _ -> dragOffset = value }
                                    draggingId = null
                                }
                            },
                            onDragCancel = {
                                settleJob = scope.launch {
                                    animate(dragOffset, 0f) { value, _ -> dragOffset = value }
                                    draggingId = null
                                }
                            },
                            onVerticalDrag = { change, delta ->
                                change.consume()
                                onDrag(step.id, delta)
                            },
                        )
                    },
                )
            }
        }
        TextButton(onClick = actions.onAddStep) {
            Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.recipe_form_add_step))
        }
    }
}

/** One step: drag handle, the step's text, and remove. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun StepField(
    step: StepRow,
    index: Int,
    count: Int,
    dragging: Boolean,
    requestFocus: Boolean,
    actions: RecipeFormActions,
    modifier: Modifier = Modifier,
    handleModifier: Modifier = Modifier,
) {
    val number = index + 1
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(requestFocus) {
        if (!requestFocus) return@LaunchedEffect
        // The step may only just have been added; wait a frame for its field to be placed.
        withFrameNanos {}
        focusRequester.requestFocus()
        actions.onStepFocused()
    }
    val focusManager = LocalFocusManager.current
    // Keep the whole field in view as it grows a line and as the keyboard opens.
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(focused, imeVisible) {
        if (focused) bringIntoViewRequester.bringIntoView()
    }
    val moveUp = stringResource(R.string.recipe_step_move_up)
    val moveDown = stringResource(R.string.recipe_step_move_down)
    val moveActions = buildList {
        if (index > 0) add(CustomAccessibilityAction(moveUp) { actions.onMoveStep(step.id, index - 1); true })
        if (index < count - 1) add(CustomAccessibilityAction(moveDown) { actions.onMoveStep(step.id, index + 1); true })
    }
    val shape = MaterialTheme.shapes.medium
    val lifted = if (dragging) {
        Modifier
            .shadow(6.dp, shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .then(lifted)
            .bringIntoViewRequester(bringIntoViewRequester),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val reorderLabel = stringResource(R.string.recipe_step_reorder, number)
        Box(
            modifier = handleModifier
                .size(48.dp)
                .semantics {
                    contentDescription = reorderLabel
                    customActions = moveActions
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_drag_handle),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = step.text,
            onValueChange = { actions.onStepChange(step.id, it) },
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused }
                .semantics { customActions = moveActions },
            label = { Text(stringResource(R.string.recipe_step_label, number)) },
            placeholder = { Text(stringResource(R.string.recipe_step_placeholder)) },
            // Wraps onto as many lines as it needs, but the keyboard's action key is Next and
            // line breaks become spaces: a step is one paragraph.
            singleLine = false,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Next,
            ),
            keyboardActions = KeyboardActions(
                onNext = {
                    // A blank last step has nothing to follow, so Next just closes the keyboard.
                    if (index == count - 1 && step.text.isBlank()) focusManager.clearFocus() else actions.onStepNext(step.id)
                },
            ),
        )
        IconButton(onClick = { actions.onRemoveStep(step.id) }) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.recipe_step_remove, number),
            )
        }
    }
}

/**
 * "1 cup ≈ [   ] g": asks once for the equivalent of a unit the row's ingredient can't convert,
 * which is saved to the ingredient with the recipe. Answering is optional. A weight or volume of a
 * counted ingredient is asked per item instead: "1 can ≈ [   ] g" ([UnitPrompt.perEach]), and a
 * row with no unit asks for one whole item: "1 broccoli ≈ [   ] g" ([UnitPrompt.plainCount]).
 */
@Composable
private fun UnitPromptRow(prompt: UnitPrompt, answer: String, onAnswerChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    val baseLabel = when (prompt.baseUnit) {
        BaseUnit.GRAM -> stringResource(R.string.recipe_line_unit_g)
        BaseUnit.MILLILITRE -> stringResource(R.string.recipe_line_unit_ml)
        BaseUnit.EACH -> prompt.eachUnitName ?: stringResource(R.string.recipe_line_unit_each)
    }
    val baseName = when (prompt.baseUnit) {
        BaseUnit.GRAM -> stringResource(R.string.recipe_line_unit_grams)
        BaseUnit.MILLILITRE -> stringResource(R.string.recipe_line_unit_millilitres)
        BaseUnit.EACH -> prompt.eachUnitName ?: stringResource(R.string.recipe_line_unit_items)
    }
    val hint = if (prompt.baseUnit == BaseUnit.EACH) {
        stringResource(R.string.recipe_line_unit_prompt_hint_counted, prompt.ingredientName)
    } else {
        stringResource(R.string.recipe_line_unit_prompt_hint, prompt.ingredientName, baseName)
    }
    // Per item, the sides swap: "1 can ≈ [ ] g" asks how many g one can is.
    val itemLabel = prompt.eachUnitName ?: stringResource(R.string.recipe_line_unit_item)
    // With no unit, the item is the ingredient itself: "1 broccoli ≈ [ ] g".
    val askedUnit = when {
        prompt.perEach -> itemLabel
        prompt.plainCount -> prompt.ingredientName.lowercase()
        else -> prompt.unit
    }
    val answerLabel = if (prompt.perEach) prompt.unit else baseLabel
    val answerName = if (prompt.perEach) prompt.unit else baseName
    val description = if (prompt.plainCount) {
        stringResource(R.string.recipe_line_unit_prompt_description_whole, answerName, askedUnit)
    } else {
        stringResource(R.string.recipe_line_unit_prompt_description, answerName, askedUnit, prompt.ingredientName)
    }
    Column(Modifier.padding(top = 4.dp)) {
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.recipe_line_unit_prompt, askedUnit),
                style = MaterialTheme.typography.bodyLarge,
            )
            OutlinedTextField(
                value = answer,
                onValueChange = onAnswerChange,
                modifier = Modifier
                    .width(104.dp)
                    .semantics { contentDescription = description },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            )
            Text(text = answerLabel, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/**
 * "2 clove · garlic · minced", or "To taste · salt" for a line without an amount; an optional
 * line ends "· (optional)".
 */
@Composable
private fun ParsedParts(line: ParsedIngredientLine) {
    val amount = IngredientLineText.amount(line)
    val shownAmount = amount ?: stringResource(R.string.recipe_line_to_taste)
    val ingredient = line.ingredient.takeIf { it.isNotBlank() }
    val optionalLabel = stringResource(R.string.recipe_line_optional_label).takeIf { line.optional }
    val parts = listOfNotNull(shownAmount, ingredient, line.prepNote, optionalLabel)
    val description = listOfNotNull(
        amount?.let { stringResource(R.string.recipe_line_amount_description, it) } ?: shownAmount,
        ingredient?.let { stringResource(R.string.recipe_line_ingredient_description, it) },
        line.prepNote?.let { stringResource(R.string.recipe_line_note_description, it) },
        if (line.optional) stringResource(R.string.recipe_line_optional_spoken) else null,
    ).joinToString(", ")
    Text(
        text = parts.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { contentDescription = description },
    )
}

/** Marks the line optional or not; on, it shows a check. */
@Composable
private fun OptionalChip(optional: Boolean, lineText: String, onOptionalChange: (Boolean) -> Unit) {
    val description = stringResource(R.string.recipe_line_optional_description, lineText)
    FilterChip(
        selected = optional,
        onClick = { onOptionalChange(!optional) },
        label = { Text(stringResource(R.string.recipe_line_optional)) },
        modifier = Modifier.semantics { contentDescription = description },
        leadingIcon = if (optional) {
            {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            }
        } else {
            null
        },
    )
}

/**
 * Under an imported row whose match Sous isn't sure of, or whose text AI wasn't sure it read
 * ([unsureText]): asks the user to check it, with "Looks right".
 */
@Composable
private fun CheckMatchRow(unsureText: Boolean, onConfirm: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .background(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.shapes.small)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(if (unsureText) R.string.recipe_line_unsure else R.string.recipe_line_check),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onConfirm,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer),
        ) {
            Text(stringResource(R.string.recipe_line_looks_right))
        }
    }
}

/**
 * The row's catalog ingredient, tapped to change it; "Choose ingredient" while it has none, in
 * the error colour once Save has found the row unlinked.
 */
@Composable
private fun LinkChip(row: IngredientLineRow, unlinked: Boolean, onClick: () -> Unit) {
    val link = row.link
    val description = if (link != null) {
        stringResource(R.string.recipe_line_linked_description, link.name)
    } else {
        stringResource(R.string.recipe_line_choose_description, row.text.trim())
    }
    val colors = MaterialTheme.colorScheme
    AssistChip(
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = description },
        label = {
            Text(
                text = link?.name ?: stringResource(R.string.recipe_line_choose),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            Icon(
                painter = painterResource(if (link != null) R.drawable.ic_edit else R.drawable.ic_search),
                contentDescription = null,
                modifier = Modifier.size(AssistChipDefaults.IconSize),
            )
        },
        colors = if (unlinked) {
            AssistChipDefaults.assistChipColors(labelColor = colors.error, leadingIconContentColor = colors.error)
        } else {
            AssistChipDefaults.assistChipColors()
        },
        border = if (unlinked) {
            AssistChipDefaults.assistChipBorder(enabled = true, borderColor = colors.error)
        } else {
            AssistChipDefaults.assistChipBorder(enabled = true)
        },
    )
}

/** Catalog search for one row: its suggestion's shortlist and search matches, then add-as-new. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LinePickerSheet(picker: LinePickerState, lineText: String, actions: RecipeFormActions) {
    ModalBottomSheet(
        onDismissRequest = actions.onDismissPicker,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Text(
                text = if (lineText.isBlank()) {
                    stringResource(R.string.recipe_picker_title_blank)
                } else {
                    stringResource(R.string.recipe_picker_title, lineText)
                },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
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

/** "Check this against the photo" under a field AI wasn't sure of (#17 AC3); null when it was. */
private fun unsureText(unsure: Boolean): (@Composable () -> Unit)? =
    if (unsure) {
        { UnsureNote(stringResource(R.string.recipe_form_unsure)) }
    } else {
        null
    }

/** A field's colours: outlined and labelled in the tertiary colour while AI wasn't sure of it. */
@Composable
private fun unsureColors(unsure: Boolean): TextFieldColors =
    if (unsure) {
        val tertiary = MaterialTheme.colorScheme.tertiary
        OutlinedTextFieldDefaults.colors(
            focusedBorderColor = tertiary,
            unfocusedBorderColor = tertiary,
            focusedLabelColor = tertiary,
            unfocusedLabelColor = tertiary,
        )
    } else {
        OutlinedTextFieldDefaults.colors()
    }

/** A review hint for what AI wasn't sure of, in the tertiary colour: not an error. */
@Composable
private fun UnsureNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.tertiary,
        modifier = modifier,
    )
}

/** A section-wide review hint for what AI wasn't sure of, on the tertiary container. */
@Composable
private fun UnsureBanner(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.shapes.small)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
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
                seasoning = Seasoning.MARINATED,
                cuisines = listOf("Japanese"),
                tags = listOf("weeknight", "quick"),
            ),
            suggestedProtein = Protein.FISH,
            isDirty = true,
        ),
    )
}

private fun lines(vararg texts: String) = texts.mapIndexed { i, text -> IngredientLineRow(i.toLong(), text) }

@PreviewLightDark
@Composable
private fun RecipeFormLinesPreview() {
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(
                name = "Garlic butter shrimp",
                servings = "4",
                lines = lines("2 cloves garlic, minced", "1½ cups rice", "2-3 tbsp butter (room temperature)", "salt", "")
                    .mapIndexed { i, row ->
                        val name = listOf("Garlic", "Rice", "Butter", "Salt").getOrNull(i)
                        name?.let { row.copy(link = LineLink(i.toLong(), it)) } ?: row
                    },
            ),
            isDirty = true,
        ),
    )
}

@PreviewLightDark
@Composable
private fun RecipeFormStepsPreview() {
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(
                name = "Garlic butter shrimp",
                servings = "4",
                lines = lines("500 g shrimp").map { it.copy(link = LineLink(0, "Shrimp")) },
                steps = listOf(
                    StepRow(0, "Pat the shrimp dry and season with salt and pepper."),
                    StepRow(1, "Melt the butter in a large skillet over medium heat, then add the garlic and cook until fragrant, about a minute."),
                    StepRow(2, ""),
                ),
            ),
            isDirty = true,
        ),
    )
}

@PreviewLightDark
@Composable
private fun RecipeFormUnitPromptPreview() {
    val prompt = UnitPrompt(ingredientId = 7, ingredientName = "Broccoli", unit = "cup", baseUnit = BaseUnit.GRAM)
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(
                name = "Broccoli stir-fry",
                servings = "2",
                lines = listOf(
                    IngredientLineRow(0, "1 cup chopped broccoli", link = LineLink(7, "Broccoli"), unitPrompt = prompt),
                    IngredientLineRow(1, "2 cloves garlic", link = LineLink(3, "Garlic")),
                ),
            ),
            isDirty = true,
            unitAnswers = mapOf(prompt.key to "90"),
        ),
    )
}

@PreviewLightDark
@Composable
private fun RecipeFormPerEachUnitPromptPreview() {
    val prompt = UnitPrompt(ingredientId = 8, ingredientName = "Canned kidney beans", unit = "g", baseUnit = BaseUnit.EACH, eachUnitName = "can")
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(
                name = "Chili",
                servings = "4",
                lines = listOf(
                    IngredientLineRow(0, "800 g canned kidney beans", link = LineLink(8, "Canned kidney beans"), unitPrompt = prompt),
                ),
            ),
            isDirty = true,
            unitAnswers = mapOf(prompt.key to "400"),
        ),
    )
}

@PreviewLightDark
@Composable
private fun RecipeFormPlainCountUnitPromptPreview() {
    val prompt = UnitPrompt(ingredientId = 7, ingredientName = "Broccoli", unit = UnitConverter.PLAIN_COUNT_UNIT, baseUnit = BaseUnit.GRAM)
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(
                name = "Roast broccoli",
                servings = "2",
                lines = listOf(IngredientLineRow(0, "1 broccoli", link = LineLink(7, "Broccoli"), unitPrompt = prompt)),
            ),
            isDirty = true,
            unitAnswers = mapOf(prompt.key to "300"),
        ),
    )
}

@PreviewLightDark
@Composable
private fun RecipeFormUnlinkedPreview() {
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(name = "Garlic butter shrimp", servings = "4", lines = lines("500 g shrimp", "salt")),
            isDirty = true,
            unlinkedLines = listOf(0, 1),
        ),
    )
}

@PreviewLightDark
@Composable
private fun RecipeFormRubPreview() {
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(
                name = "Smoky paprika rub",
                type = RecipeType.SPICE_RUB,
                servings = "8",
                suits = setOf(Protein.PORK, Protein.CHICKEN),
            ),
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

@PreviewLightDark
@Composable
private fun RecipeFormPickerPreview() {
    val lines = lines("2 scallions, sliced")
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(name = "Fried rice", servings = "2", lines = lines),
            isDirty = true,
            picker = LinePickerState(
                lineId = 0,
                query = "scallions",
                rows = listOf(
                    IngredientPickerRow(1, "Green onion", aliases = listOf("scallion"), detail = "Produce"),
                    IngredientPickerRow(2, "Onion", detail = "Produce"),
                ),
            ),
        ),
    )
}

@PreviewLightDark
@Composable
private fun RecipeFormMarinadePreview() {
    Preview(
        RecipeFormUiState(
            form = RecipeFormFields(
                name = "Lemon herb marinade",
                type = RecipeType.MARINADE,
                servings = "4",
                marinateMinHours = "4",
                marinateMaxHours = "2",
            ),
            outOfRange = setOf(RecipeField.MARINATE_MAX_HOURS),
            isDirty = true,
        ),
    )
}
