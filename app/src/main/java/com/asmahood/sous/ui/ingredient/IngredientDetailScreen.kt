package com.asmahood.sous.ui.ingredient

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.data.catalog.IngredientUsage
import com.asmahood.sous.data.catalog.RecipeRef
import com.asmahood.sous.data.catalog.StockCount
import com.asmahood.sous.data.seed.CnfFood
import com.asmahood.sous.data.substitution.NamedAmount
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.catalog.SourceBadge
import com.asmahood.sous.ui.components.Badge
import com.asmahood.sous.ui.components.SourceBadgeLabel
import com.asmahood.sous.ui.components.UndoSnackbarEffect
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.cook.sentenceName
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.ui.nutrition.NutrientRow
import com.asmahood.sous.ui.nutrition.NutritionPanel
import com.asmahood.sous.ui.nutrition.NutritionView
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.launch

/** Ingredient detail (full-screen route): view and edit one catalog ingredient. */
@Composable
fun IngredientDetailScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Opens the form for a new substitution of this ingredient; null hides "Add substitution". */
    onAddSubstitution: (() -> Unit)? = null,
    /** Opens the form for the substitution with this id; null hides "Edit". */
    onEditSubstitution: ((Long) -> Unit)? = null,
    viewModel: IngredientDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                DetailEvent.Saved, DetailEvent.Deleted -> onBack()
                is DetailEvent.Message -> launch {
                    snackbarHostState.showSnackbar(event.message.text(resources))
                }
            }
        }
    }
    IngredientDetailScreen(
        state = state,
        actions = DetailActions(
            onCategoryChange = viewModel::onCategoryChange,
            onProteinChange = viewModel::onProteinChange,
            onUsualLocationChange = viewModel::onUsualLocationChange,
            onTrackingModeChange = viewModel::onTrackingModeChange,
            onAlwaysOnHandChange = viewModel::onAlwaysOnHandChange,
            onBaseUnitChange = viewModel::onBaseUnitChange,
            onEachUnitNameChange = viewModel::onEachUnitNameChange,
            onShelfLifeChange = viewModel::onShelfLifeChange,
            onKeepStockedChange = viewModel::onKeepStockedChange,
            onKeepStockedMinChange = viewModel::onKeepStockedMinChange,
            onAddUnit = viewModel::onAddUnit,
            onRemoveUnit = viewModel::onRemoveUnit,
            onAddAliasClick = viewModel::onAddAliasClick,
            onAddAlias = viewModel::onAddAlias,
            onRemoveAlias = viewModel::onRemoveAlias,
            onStockConfirmed = viewModel::onStockConfirmed,
            onDialogDismissed = viewModel::onDialogDismissed,
            onResetClick = viewModel::onResetClick,
            onResetConfirmed = viewModel::onResetConfirmed,
            onDeleteClick = viewModel::onDeleteClick,
            onDeleteConfirmed = viewModel::onDeleteConfirmed,
            onSave = viewModel::onSave,
            onAddSubstitution = onAddSubstitution,
            onEditSubstitution = onEditSubstitution,
            onDeleteSubstitution = viewModel::onDeleteSubstitution,
            onUndoDeleteSubstitution = viewModel::onUndoDeleteSubstitution,
            onUndoSubstitutionDismissed = viewModel::onUndoSubstitutionDismissed,
            onRestoreHiddenSubstitutions = viewModel::onRestoreHiddenSubstitutions,
            onNutritionBasisChange = viewModel::onNutritionBasisChange,
            onChangeLinkClick = viewModel::onChangeLinkClick,
            onRemoveLink = viewModel::onRemoveLink,
            onCnfQueryChange = viewModel::onCnfQueryChange,
            onCnfPicked = viewModel::onCnfPicked,
            onPickerDismissed = viewModel::onPickerDismissed,
            onSaveGrams = viewModel::onSaveGrams,
        ),
        onBack = onBack,
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

/** Everything the screen can ask the ViewModel to do. */
internal data class DetailActions(
    val onCategoryChange: (Long) -> Unit = {},
    val onProteinChange: (Protein?) -> Unit = {},
    val onUsualLocationChange: (Location) -> Unit = {},
    val onTrackingModeChange: (TrackingMode) -> Unit = {},
    val onAlwaysOnHandChange: (Boolean) -> Unit = {},
    val onBaseUnitChange: (BaseUnit) -> Unit = {},
    val onEachUnitNameChange: (String) -> Unit = {},
    val onShelfLifeChange: (Location, Int?) -> Unit = { _, _ -> },
    val onKeepStockedChange: (Boolean) -> Unit = {},
    val onKeepStockedMinChange: (String) -> Unit = {},
    val onAddUnit: (String, Double) -> Unit = { _, _ -> },
    val onRemoveUnit: (String) -> Unit = {},
    val onAddAliasClick: () -> Unit = {},
    val onAddAlias: (String) -> Unit = {},
    val onRemoveAlias: (String) -> Unit = {},
    val onStockConfirmed: (Map<Long, StockCount>) -> Unit = {},
    val onDialogDismissed: () -> Unit = {},
    val onResetClick: () -> Unit = {},
    val onResetConfirmed: () -> Unit = {},
    val onDeleteClick: () -> Unit = {},
    val onDeleteConfirmed: () -> Unit = {},
    val onSave: () -> Unit = {},
    /** Null when there's nowhere to add one yet: the button is hidden. */
    val onAddSubstitution: (() -> Unit)? = null,
    /** Null when there's nowhere to edit one yet: the menu item is hidden. */
    val onEditSubstitution: ((Long) -> Unit)? = null,
    val onDeleteSubstitution: (Long) -> Unit = {},
    val onUndoDeleteSubstitution: (token: Long) -> Unit = {},
    val onUndoSubstitutionDismissed: (token: Long) -> Unit = {},
    val onRestoreHiddenSubstitutions: () -> Unit = {},
    val onNutritionBasisChange: (perServing: Boolean) -> Unit = {},
    val onChangeLinkClick: () -> Unit = {},
    val onRemoveLink: () -> Unit = {},
    val onCnfQueryChange: (String) -> Unit = {},
    val onCnfPicked: (CnfFood?) -> Unit = {},
    val onPickerDismissed: () -> Unit = {},
    val onSaveGrams: (String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IngredientDetailScreen(
    state: IngredientDetailUiState,
    actions: DetailActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val loaded = state as? IngredientDetailUiState.Loaded
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val leave = { if (loaded?.isDirty == true) confirmDiscard = true else onBack() }
    BackHandler(enabled = loaded?.isDirty == true) { confirmDiscard = true }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = loaded?.name ?: stringResource(R.string.title_ingredient_detail),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = leave) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    if (loaded?.isEdited == true) {
                        Badge(
                            text = stringResource(R.string.ingredient_edited_by_you),
                            container = MaterialTheme.colorScheme.tertiaryContainer,
                            content = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(end = 16.dp),
                        )
                    }
                    if (loaded?.canDelete == true) {
                        IconButton(onClick = actions.onDeleteClick, enabled = !loaded.isBusy) {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete),
                                contentDescription = stringResource(R.string.ingredient_delete),
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = { if (loaded != null) BottomActions(loaded, actions) },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            when (state) {
                IngredientDetailUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                IngredientDetailUiState.NotFound -> Text(
                    text = stringResource(R.string.ingredient_not_found),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.TopCenter).padding(24.dp),
                )
                is IngredientDetailUiState.Loaded -> DetailContent(state, actions)
            }
        }
    }

    if (confirmDiscard && loaded != null) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.ingredient_discard_title)) },
            text = { Text(stringResource(R.string.ingredient_discard_body, loaded.name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    onBack()
                }) { Text(stringResource(R.string.ingredient_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.ingredient_keep_editing)) }
            },
        )
    }
    loaded?.dialog?.let { ViewModelDialog(it, loaded, actions) }
    loaded?.nutrition?.let { nutrition ->
        nutrition.picker?.let { picker ->
            CnfFoodPicker(
                picker = picker,
                currentCode = nutrition.food?.code,
                onQueryChange = actions.onCnfQueryChange,
                onPick = actions.onCnfPicked,
                onDismiss = actions.onPickerDismissed,
            )
        }
    }

    val pendingUndo = loaded?.substitutions?.pendingUndo
    val undoMessage = stringResource(
        if (pendingUndo?.hidden == true) R.string.ingredient_msg_substitution_hidden else R.string.ingredient_msg_substitution_deleted,
    )
    UndoSnackbarEffect(
        action = pendingUndo?.let { UndoableAction(undoMessage, it.token.toString()) },
        snackbarHostState = snackbarHostState,
        onUndo = { actions.onUndoDeleteSubstitution(it.toLong()) },
        onDismissed = { pendingUndo?.let { actions.onUndoSubstitutionDismissed(it.token) } },
    )
}

@Composable
private fun BottomActions(state: IngredientDetailUiState.Loaded, actions: DetailActions) {
    Surface(tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.canReset) {
                OutlinedButton(onClick = actions.onResetClick, enabled = !state.isBusy) {
                    Text(stringResource(R.string.ingredient_reset))
                }
            }
            Button(onClick = actions.onSave, enabled = state.canSave, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

/** What the screen's own pickers and input dialogs are showing. */
private sealed interface LocalDialog {
    data object Category : LocalDialog
    data object Protein : LocalDialog
    data object UsualLocation : LocalDialog
    data class ShelfLife(val location: Location) : LocalDialog
    data object AddUnit : LocalDialog

    companion object {
        /** Saves the open dialog as a short key ("shelf:FRIDGE"), so it stays open across rotation. */
        val Saver: Saver<LocalDialog?, String> = Saver(
            save = { dialog ->
                when (dialog) {
                    null -> ""
                    LocalDialog.Category -> "category"
                    LocalDialog.Protein -> "protein"
                    LocalDialog.UsualLocation -> "location"
                    LocalDialog.AddUnit -> "unit"
                    is LocalDialog.ShelfLife -> "shelf:${dialog.location.name}"
                }
            },
            restore = { key ->
                when {
                    key == "category" -> LocalDialog.Category
                    key == "protein" -> LocalDialog.Protein
                    key == "location" -> LocalDialog.UsualLocation
                    key == "unit" -> LocalDialog.AddUnit
                    key.startsWith("shelf:") -> LocalDialog.ShelfLife(Location.valueOf(key.removePrefix("shelf:")))
                    else -> null
                }
            },
        )
    }
}

@Composable
private fun DetailContent(state: IngredientDetailUiState.Loaded, actions: DetailActions) {
    val form = state.form
    var localDialog by rememberSaveable(stateSaver = LocalDialog.Saver) { mutableStateOf<LocalDialog?>(null) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column {
            ValueRow(
                label = stringResource(R.string.ingredient_category),
                value = state.categories.find { it.id == form.categoryId }?.name.orEmpty(),
                onClick = { localDialog = LocalDialog.Category },
            )
            ValueRow(
                label = stringResource(R.string.ingredient_protein),
                value = proteinLabel(form.protein),
                onClick = { localDialog = LocalDialog.Protein },
            )
            ValueRow(
                label = stringResource(R.string.ingredient_usual_location),
                value = locationLabel(form.usualLocation),
                onClick = { localDialog = LocalDialog.UsualLocation },
            )
        }
        TrackingSection(state, actions)
        BaseUnitSection(state, actions)
        ShelfLifeSection(state, onEdit = { localDialog = LocalDialog.ShelfLife(it) })
        if (form.trackingMode == TrackingMode.EXACT) KeepStockedSection(state, actions)
        UnitsSection(state, actions, onAdd = { localDialog = LocalDialog.AddUnit })
        state.nutrition?.let { NutritionSection(it, actions) }
        AliasesSection(state, actions)
        state.substitutions?.let { SubstitutionsSection(it, actions) }
    }

    when (val dialog = localDialog) {
        null -> Unit
        LocalDialog.Category -> ChoiceDialog(
            title = stringResource(R.string.ingredient_category),
            options = state.categories.map { it.id to it.name },
            selected = form.categoryId,
            onSelect = actions.onCategoryChange,
            onDismiss = { localDialog = null },
        )
        LocalDialog.Protein -> ChoiceDialog(
            title = stringResource(R.string.ingredient_protein),
            options = proteinOptions.map { it to proteinLabel(it) },
            selected = form.protein,
            onSelect = actions.onProteinChange,
            onDismiss = { localDialog = null },
        )
        LocalDialog.UsualLocation -> ChoiceDialog(
            title = stringResource(R.string.ingredient_usual_location),
            options = Location.entries.map { it to locationLabel(it) },
            selected = form.usualLocation,
            onSelect = actions.onUsualLocationChange,
            onDismiss = { localDialog = null },
        )
        is LocalDialog.ShelfLife -> ShelfLifeDialog(
            location = dialog.location,
            days = form.shelfLifeDays(dialog.location),
            onDone = { actions.onShelfLifeChange(dialog.location, it) },
            onDismiss = { localDialog = null },
        )
        LocalDialog.AddUnit -> AddUnitDialog(
            form = form,
            baseUnit = state.baseUnit,
            unitLabel = unitLabel(state.baseUnit, state.eachUnitName),
            onAdd = actions.onAddUnit,
            onDismiss = { localDialog = null },
        )
    }
}

/** Ingredients' proteins; [Protein.NONE] is for recipes, so "None" here is null. */
private val proteinOptions: List<Protein?> = listOf(null) + Protein.entries.filter { it != Protein.NONE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackingSection(state: IngredientDetailUiState.Loaded, actions: DetailActions) {
    val alwaysOnHand = state.form.trackingMode == TrackingMode.ALWAYS_ON_HAND
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.ingredient_tracking))
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ingredient_always_on_hand), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.ingredient_always_on_hand_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = alwaysOnHand,
                onCheckedChange = actions.onAlwaysOnHandChange,
                modifier = Modifier.testTag(ALWAYS_ON_HAND_SWITCH_TAG),
            )
        }
        if (!alwaysOnHand) {
            TrackingModeChoice(selected = state.form.trackingMode, onSelect = actions.onTrackingModeChange)
        }
    }
}

/** Test tag of the Always on hand switch. */
internal const val ALWAYS_ON_HAND_SWITCH_TAG = "ingredient_always_on_hand"


@Composable
private fun BaseUnitSection(state: IngredientDetailUiState.Loaded, actions: DetailActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.ingredient_unit))
        BaseUnitChoice(selected = state.form.baseUnit, onSelect = actions.onBaseUnitChange)
        if (state.form.baseUnit == BaseUnit.EACH) {
            EachUnitNameField(value = state.form.eachUnitName, onValueChange = actions.onEachUnitNameChange)
        }
    }
}

@Composable
private fun ShelfLifeSection(state: IngredientDetailUiState.Loaded, onEdit: (Location) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.ingredient_shelf_life), Modifier.weight(1f))
            SourceBadgeLabel(state.shelfLifeBadge)
        }
        if (state.neverExpires) {
            Text(stringResource(R.string.ingredient_never_expires), style = MaterialTheme.typography.bodyMedium)
        } else {
            ShelfLifeCells(days = state.form::shelfLifeDays, onEdit = onEdit)
        }
        Text(
            text = stringResource(R.string.ingredient_shelf_life_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun KeepStockedSection(state: IngredientDetailUiState.Loaded, actions: DetailActions) {
    val form = state.form
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ingredient_keep_stocked), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.ingredient_keep_stocked_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = form.keepStocked, onCheckedChange = actions.onKeepStockedChange)
        }
        if (form.keepStocked) {
            OutlinedTextField(
                value = form.keepStockedMinText,
                onValueChange = actions.onKeepStockedMinChange,
                label = { Text(stringResource(R.string.ingredient_keep_stocked_min)) },
                suffix = { Text(unitLabel(state.baseUnit, state.eachUnitName)) },
                isError = form.keepStockedMinInvalid,
                supportingText = if (form.keepStockedMinInvalid) {
                    { Text(stringResource(R.string.ingredient_keep_stocked_min_error)) }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                modifier = Modifier.width(200.dp),
            )
        }
    }
}

@Composable
private fun UnitsSection(state: IngredientDetailUiState.Loaded, actions: DetailActions, onAdd: () -> Unit) {
    val baseLabel = unitLabel(state.baseUnit, state.eachUnitName)
    Column {
        SectionLabel(stringResource(R.string.ingredient_units))
        state.unitsClearedFrom?.let { saved ->
            Text(
                unitsClearedNote(saved),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        if (state.form.units.isEmpty() && state.unitsClearedFrom == null) {
            Text(
                stringResource(R.string.ingredient_no_units),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        state.form.units.forEach { unit ->
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // A counted ingredient's weight or volume reads per item: "1 can ≈ 400 g".
                val perEach = unit.isPerEach(state.baseUnit)
                Text(
                    stringResource(R.string.ingredient_unit_one, if (perEach) baseLabel else unit.unit),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    stringResource(
                        R.string.ingredient_unit_worth,
                        formatAmount(unit.shownAmount(state.baseUnit)),
                        if (perEach) unit.unit else baseLabel,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (unit.learned) {
                    Text(
                        " " + stringResource(R.string.ingredient_learned),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { actions.onRemoveUnit(unit.unit) }) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.ingredient_remove, unit.unit),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            HorizontalDivider()
        }
        TextButton(onClick = onAdd) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.ingredient_add_unit))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NutritionSection(section: NutritionSection, actions: DetailActions) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.ingredient_nutrition))
        val food = section.food
        val view = section.view
        if (food == null || view == null) {
            Text(stringResource(R.string.ingredient_nutrition_none), style = MaterialTheme.typography.bodyMedium, color = muted)
            OutlinedButton(onClick = actions.onChangeLinkClick, enabled = !section.isBusy) {
                Text(stringResource(R.string.ingredient_nutrition_link))
            }
            return@Column
        }
        Text(
            when {
                food.name == null -> stringResource(R.string.ingredient_nutrition_own_values)
                food.fromLabel -> stringResource(R.string.ingredient_nutrition_label_values, food.name)
                else -> stringResource(R.string.ingredient_nutrition_linked_to, food.name)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        section.gramPrompt?.let { GramPromptRow(it, enabled = !section.isBusy, onSave = actions.onSaveGrams) }
        if (section.hasServing) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(true, false).forEachIndexed { index, perServing ->
                    SegmentedButton(
                        selected = section.perServing == perServing,
                        onClick = { actions.onNutritionBasisChange(perServing) },
                        shape = SegmentedButtonDefaults.itemShape(index, 2),
                    ) {
                        Text(
                            stringResource(
                                if (perServing) R.string.ingredient_nutrition_toggle_serving else R.string.ingredient_nutrition_toggle_100g,
                            ),
                        )
                    }
                }
            }
        }
        NutritionPanel(view, heading = nutritionHeading(section))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = actions.onChangeLinkClick, enabled = !section.isBusy) {
                Text(stringResource(R.string.ingredient_nutrition_change))
            }
            TextButton(onClick = actions.onRemoveLink, enabled = !section.isBusy) {
                Text(stringResource(R.string.ingredient_nutrition_remove))
            }
        }
    }
}

/** "Per serving (125 ml, 129 g)", "Per serving (78 g)", or "Per 100 g". */
@Composable
private fun nutritionHeading(section: NutritionSection): String {
    val grams = section.servingGrams
    return when {
        !section.perServing || grams == null -> stringResource(R.string.ingredient_nutrition_per_100g)
        section.servingMeasure != null ->
            stringResource(R.string.ingredient_nutrition_per_serving_measure, section.servingMeasure, formatAmount(grams))
        else -> stringResource(R.string.ingredient_nutrition_per_serving_grams, formatAmount(grams))
    }
}

/** "Recipes can't count this yet" with "1 egg = ___ g" and Save. */
@Composable
private fun GramPromptRow(prompt: GramPrompt, enabled: Boolean, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val valid = parseAmount(text)?.let { it > 0 } == true
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.ingredient_gram_prompt_why), style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.ingredient_gram_prompt_one, unitLabel(prompt.baseUnit, prompt.eachUnitName)),
                    style = MaterialTheme.typography.bodyLarge,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    suffix = { Text(stringResource(R.string.catalog_unit_gram)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        onSave(text)
                        text = ""
                    },
                    enabled = enabled && valid,
                ) { Text(stringResource(R.string.action_save)) }
            }
        }
    }
}

@Composable
private fun AliasesSection(state: IngredientDetailUiState.Loaded, actions: DetailActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.ingredient_also_known_as))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.form.aliases.forEach { chip ->
                val text = if (chip.learned) "${chip.alias} ${stringResource(R.string.ingredient_learned)}" else chip.alias
                InputChip(
                    selected = false,
                    onClick = { actions.onRemoveAlias(chip.alias) },
                    label = { Text(text) },
                    trailingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.ingredient_remove, chip.alias),
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
            }
            InputChip(
                selected = false,
                onClick = actions.onAddAliasClick,
                label = { Text(stringResource(R.string.action_add)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
        }
    }
}

@Composable
private fun SubstitutionsSection(section: SubstitutionsSection, actions: DetailActions) {
    Column {
        SectionLabel(stringResource(R.string.ingredient_substitutions))
        if (section.rows.isEmpty()) {
            Text(
                stringResource(R.string.ingredient_no_substitutions),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        section.rows.forEach { row ->
            SubstitutionRowItem(row, enabled = !section.isBusy, actions)
            HorizontalDivider()
        }
        if (section.hiddenSeeded > 0) {
            TextButton(onClick = actions.onRestoreHiddenSubstitutions, enabled = !section.isBusy) {
                Icon(painterResource(R.drawable.ic_history), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    pluralStringResource(
                        R.plurals.ingredient_restore_hidden_substitutions,
                        section.hiddenSeeded,
                        section.hiddenSeeded,
                    ),
                )
            }
        }
        actions.onAddSubstitution?.let { onAdd ->
            TextButton(onClick = onAdd) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.ingredient_add_substitution))
            }
        }
    }
}

@Composable
private fun SubstitutionRowItem(row: SubstitutionRow, enabled: Boolean, actions: DetailActions) {
    val line = substitutionLine(row.original, row.parts)
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(line, style = MaterialTheme.typography.bodyLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                SubstitutionBadgeLabel(row.badge)
                if (row.twoWay) {
                    Icon(
                        painterResource(R.drawable.ic_swap_horiz),
                        contentDescription = stringResource(R.string.ingredient_substitution_two_way),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                row.note?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        var menuOpen by remember { mutableStateOf(false) }
        Box {
            IconButton(onClick = { menuOpen = true }, enabled = enabled) {
                Icon(
                    painterResource(R.drawable.ic_more_vert),
                    contentDescription = stringResource(R.string.ingredient_substitution_more, line),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                actions.onEditSubstitution?.let { onEdit ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ingredient_substitution_edit)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onEdit(row.id)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ingredient_substitution_delete)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        actions.onDeleteSubstitution(row.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun SubstitutionBadgeLabel(badge: SubstitutionBadge) {
    val colors = MaterialTheme.colorScheme
    when (badge) {
        SubstitutionBadge.BUILT_IN -> Badge(
            stringResource(R.string.ingredient_substitution_built_in),
            colors.secondaryContainer,
            colors.onSecondaryContainer,
        )
        SubstitutionBadge.EDITED -> Badge(
            stringResource(R.string.ingredient_edited_by_you),
            colors.tertiaryContainer,
            colors.onTertiaryContainer,
        )
        SubstitutionBadge.MINE -> Badge(
            stringResource(R.string.ingredient_substitution_mine),
            colors.primaryContainer,
            colors.onPrimaryContainer,
        )
    }
}

/** A substitution as one line: "1 cup buttermilk = 1 cup milk + 1 tbsp lemon juice". */
internal fun substitutionLine(original: NamedAmount, parts: List<NamedAmount>): String =
    original.shown() + " = " + parts.joinToString(" + ") { it.shown() }

private fun NamedAmount.shown() = "${formatAmount(amount)} $unit ${sentenceName(name)}"

// ---- Dialogs -----------------------------------------------------------------------------

@Composable
private fun AddUnitDialog(
    form: IngredientForm,
    baseUnit: BaseUnit,
    unitLabel: String,
    onAdd: (String, Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    // A weight or volume of a counted ingredient is asked per item: "Amount in one can (g)".
    val perEach = isPerEachUnit(name, baseUnit)
    val factor = parseAmount(amount)?.takeIf { it > 0 }?.let { unitFactorFor(name, baseUnit, it) }
    val duplicate = name.isNotBlank() && !form.canAddUnit(name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ingredient_add_unit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.ingredient_unit_name)) },
                    isError = duplicate,
                    supportingText = if (duplicate) {
                        { Text(stringResource(R.string.ingredient_unit_exists)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = {
                        Text(
                            if (perEach) {
                                stringResource(R.string.ingredient_unit_amount_per_each, unitLabel, name.trim())
                            } else {
                                stringResource(R.string.ingredient_unit_amount, unitLabel)
                            },
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onAdd(name, factor ?: return@TextButton)
                    onDismiss()
                },
                enabled = name.isNotBlank() && !duplicate && factor != null,
            ) { Text(stringResource(R.string.action_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ViewModelDialog(dialog: DetailDialog, state: IngredientDetailUiState.Loaded, actions: DetailActions) {
    when (dialog) {
        is DetailDialog.StockPrompt -> StockPromptDialog(dialog, state.name, actions)
        is DetailDialog.AddAlias -> AddAliasDialog(dialog, actions)
        is DetailDialog.ConfirmReset -> AlertDialog(
            onDismissRequest = actions.onDialogDismissed,
            title = { Text(stringResource(R.string.ingredient_reset_title, state.name)) },
            text = {
                val body = stringResource(R.string.ingredient_reset_body)
                Text(if (dialog.discardsEdits) "$body ${stringResource(R.string.ingredient_reset_discards)}" else body)
            },
            confirmButton = {
                TextButton(onClick = actions.onResetConfirmed) { Text(stringResource(R.string.ingredient_reset_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = actions.onDialogDismissed) { Text(stringResource(R.string.action_cancel)) }
            },
        )
        is DetailDialog.ConfirmDelete -> AlertDialog(
            onDismissRequest = actions.onDialogDismissed,
            title = { Text(stringResource(R.string.ingredient_delete_title, state.name)) },
            text = {
                val body = stringResource(R.string.ingredient_delete_body)
                Text(if (dialog.discardsEdits) "$body ${stringResource(R.string.ingredient_reset_discards)}" else body)
            },
            confirmButton = {
                TextButton(
                    onClick = actions.onDeleteConfirmed,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.ingredient_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = actions.onDialogDismissed) { Text(stringResource(R.string.action_cancel)) }
            },
        )
        is DetailDialog.DeleteBlocked -> AlertDialog(
            onDismissRequest = actions.onDialogDismissed,
            title = { Text(stringResource(R.string.ingredient_delete_blocked_title, state.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.ingredient_delete_blocked_body))
                    usageLines(dialog.usage).forEach { Text("• $it") }
                }
            },
            confirmButton = {
                TextButton(onClick = actions.onDialogDismissed) { Text(stringResource(R.string.action_ok)) }
            },
        )
    }
}

/** One line per kind of use: recipes by name, stock per location, grocery rows, substitutions. */
@Composable
private fun usageLines(usage: IngredientUsage): List<String> = buildList {
    if (usage.recipes.isNotEmpty()) {
        add(stringResource(R.string.ingredient_delete_blocked_recipes, usage.recipes.joinToString(", ") { it.name }))
    }
    if (usage.inventoryItems.isNotEmpty()) {
        val perLocation = Location.entries.mapNotNull { location ->
            usage.inventoryItems[location]?.let {
                stringResource(R.string.ingredient_delete_blocked_stock_at, it, locationLabel(location))
            }
        }
        add(stringResource(R.string.ingredient_delete_blocked_stock, perLocation.joinToString(", ")))
    }
    if (usage.groceryItems > 0) {
        add(pluralStringResource(R.plurals.ingredient_delete_blocked_grocery, usage.groceryItems, usage.groceryItems))
    }
    if (usage.substitutions > 0) {
        add(pluralStringResource(R.plurals.ingredient_delete_blocked_substitutions, usage.substitutions, usage.substitutions))
    }
}

@Composable
private fun AddAliasDialog(dialog: DetailDialog.AddAlias, actions: DetailActions) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = actions.onDialogDismissed,
        title = { Text(stringResource(R.string.ingredient_add_alias)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.ingredient_alias)) },
                isError = dialog.takenBy != null,
                supportingText = dialog.takenBy?.let { { Text(stringResource(R.string.ingredient_alias_taken, it)) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
        },
        confirmButton = {
            TextButton(onClick = { actions.onAddAlias(text) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.action_add))
            }
        },
        dismissButton = { TextButton(onClick = actions.onDialogDismissed) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StockPromptDialog(dialog: DetailDialog.StockPrompt, name: String, actions: DetailActions) {
    // Saveable so typed answers survive rotation (the dialog itself lives in the ViewModel).
    var amounts by rememberSaveable(dialog) { mutableStateOf(mapOf<Long, String>()) }
    var levels by rememberSaveable(dialog) { mutableStateOf(mapOf<Long, Level>()) }
    val toExact = dialog.target == TrackingMode.EXACT
    val newUnit = unitLabel(dialog.baseUnit, dialog.eachUnitName)
    val currentUnit = unitLabel(dialog.currentBaseUnit, dialog.currentEachUnitName)
    // Null until every batch has a valid answer.
    val counts: Map<Long, StockCount>? = dialog.batches
        .map { batch ->
            batch.id to if (toExact) {
                parseAmount(amounts[batch.id].orEmpty())?.let { StockCount.Amount(it) }
            } else {
                levels[batch.id]?.let { StockCount.AtLevel(it) }
            }
        }
        .takeIf { pairs -> pairs.all { it.second != null } }
        ?.associate { (id, count) -> id to count!! }

    AlertDialog(
        onDismissRequest = actions.onDialogDismissed,
        title = {
            Text(stringResource(if (toExact) R.string.ingredient_stock_title_exact else R.string.ingredient_stock_title_level))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (toExact) {
                        stringResource(R.string.ingredient_stock_body_exact, name, newUnit)
                    } else {
                        stringResource(R.string.ingredient_stock_body_level, name)
                    },
                )
                dialog.batches.forEach { batch ->
                    val now = batch.amount?.let { "${formatAmount(it)} $currentUnit" } ?: batch.level?.let { levelLabel(it) }.orEmpty()
                    Text(
                        stringResource(R.string.ingredient_stock_batch, locationLabel(batch.location), now),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (toExact) {
                        OutlinedTextField(
                            value = amounts[batch.id].orEmpty(),
                            onValueChange = { amounts = amounts + (batch.id to it) },
                            suffix = { Text(newUnit) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                        )
                    } else {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            Level.entries.forEachIndexed { index, level ->
                                SegmentedButton(
                                    selected = levels[batch.id] == level,
                                    onClick = { levels = levels + (batch.id to level) },
                                    shape = SegmentedButtonDefaults.itemShape(index, Level.entries.size),
                                ) { Text(levelLabel(level)) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { counts?.let(actions.onStockConfirmed) }, enabled = counts != null) {
                Text(stringResource(R.string.ingredient_stock_confirm))
            }
        },
        dismissButton = { TextButton(onClick = actions.onDialogDismissed) { Text(stringResource(R.string.action_cancel)) } },
    )
}

// ---- Labels ------------------------------------------------------------------------------

@Composable
private fun levelLabel(level: Level): String = stringResource(
    when (level) {
        Level.FULL -> R.string.level_full
        Level.LOW -> R.string.level_low
        Level.OUT -> R.string.level_out
    },
)

@Composable
private fun proteinLabel(protein: Protein?): String = stringResource(
    when (protein) {
        // NONE is for recipes; on an ingredient no protein is null.
        null, Protein.NONE -> R.string.protein_not_a_protein
        Protein.CHICKEN -> R.string.protein_chicken
        Protein.TURKEY -> R.string.protein_turkey
        Protein.BEEF -> R.string.protein_beef
        Protein.PORK -> R.string.protein_pork
        Protein.LAMB -> R.string.protein_lamb
        Protein.FISH -> R.string.protein_fish
        Protein.SEAFOOD -> R.string.protein_seafood
        Protein.TOFU -> R.string.protein_tofu
        Protein.LEGUMES -> R.string.protein_legumes
        Protein.EGGS -> R.string.protein_eggs
        Protein.VEGETABLES -> R.string.protein_vegetables
    },
)

/** Why the units went after a base-unit change: they were in grams, millilitres, or per [SavedUnit.eachUnitName] ("per egg"). */
@Composable
private fun unitsClearedNote(saved: SavedUnit): String = when (saved.baseUnit) {
    BaseUnit.GRAM -> stringResource(R.string.ingredient_units_cleared_grams)
    BaseUnit.MILLILITRE -> stringResource(R.string.ingredient_units_cleared_millilitres)
    BaseUnit.EACH -> stringResource(
        R.string.ingredient_units_cleared_each,
        saved.eachUnitName ?: stringResource(R.string.ingredient_units_cleared_item),
    )
}

/** The short label of an amount's unit: g, ml, or the ingredient's own unit ("egg"). */
@Composable
private fun unitLabel(baseUnit: BaseUnit, eachUnitName: String?): String = when (baseUnit) {
    BaseUnit.GRAM -> stringResource(R.string.catalog_unit_gram)
    BaseUnit.MILLILITRE -> stringResource(R.string.catalog_unit_millilitre)
    BaseUnit.EACH -> eachUnitName ?: stringResource(R.string.catalog_unit_each)
}

private fun DetailMessage.text(resources: Resources): String = when (this) {
    is DetailMessage.ResetConflict -> resources.getString(R.string.ingredient_msg_reset_conflict, names.joinToString(", "))
    is DetailMessage.SubstitutionsRestored ->
        resources.getQuantityString(R.plurals.ingredient_msg_substitutions_restored, count, count)
    else -> resources.getString(textRes())
}

private fun DetailMessage.textRes(): Int = when (this) {
    DetailMessage.AliasTaken -> R.string.ingredient_msg_alias_taken
    DetailMessage.SaveFailed -> R.string.ingredient_msg_save_failed
    DetailMessage.ResetDone -> R.string.ingredient_msg_reset_done
    is DetailMessage.ResetConflict -> R.string.ingredient_msg_reset_conflict
    DetailMessage.ResetNotInSeed -> R.string.ingredient_msg_reset_not_in_seed
    DetailMessage.ResetNotPossible -> R.string.ingredient_msg_reset_not_possible
    DetailMessage.DeleteFailed -> R.string.ingredient_msg_delete_failed
    is DetailMessage.SubstitutionsRestored -> R.plurals.ingredient_msg_substitutions_restored
    DetailMessage.SubstitutionUndoFailed -> R.string.ingredient_msg_substitution_undo_failed
    DetailMessage.SubstitutionChangeFailed -> R.string.ingredient_msg_substitution_change_failed
    DetailMessage.NutritionChangeFailed -> R.string.ingredient_msg_nutrition_change_failed
    DetailMessage.GramsSaved -> R.string.ingredient_msg_grams_saved
}

// ---- Previews ----------------------------------------------------------------------------

private val previewForm = IngredientForm(
    categoryId = 2,
    protein = Protein.CHICKEN,
    usualLocation = Location.FRIDGE,
    trackingMode = TrackingMode.EXACT,
    baseUnit = BaseUnit.GRAM,
    eachUnitName = "",
    pantryDays = null,
    fridgeDays = 2,
    freezerDays = 180,
    keepStocked = true,
    keepStockedMinText = "500",
    units = listOf(UnitRow("thigh", 150.0, learned = false), UnitRow("package", 900.0, learned = true)),
    aliases = listOf(
        AliasChip("boneless thigh", learned = false),
        AliasChip("chicken thighs", learned = false),
        AliasChip("thigh fillet", learned = true),
    ),
)

private val previewState = IngredientDetailUiState.Loaded(
    name = "Chicken thigh",
    isEdited = true,
    neverExpires = false,
    categories = listOf(CategoryOption(1, "Produce"), CategoryOption(2, "Meat & Poultry")),
    form = previewForm,
    shelfLifeBadge = SourceBadge.HEALTH_CANADA,
    isDirty = true,
    canSave = true,
    canReset = true,
)

private val previewSubstitutions = SubstitutionsSection(
    rows = listOf(
        SubstitutionRow(
            id = 1,
            original = NamedAmount(1, "Buttermilk", 1.0, "cup"),
            parts = listOf(NamedAmount(2, "Milk", 1.0, "cup"), NamedAmount(3, "Lemon juice", 1.0, "tbsp")),
            note = "baking only",
            twoWay = false,
            badge = SubstitutionBadge.BUILT_IN,
        ),
        SubstitutionRow(
            id = 2,
            original = NamedAmount(1, "Buttermilk", 1.0, "cup"),
            parts = listOf(NamedAmount(4, "Plain yogurt", 0.75, "cup"), NamedAmount(2, "Milk", 0.25, "cup")),
            note = null,
            twoWay = false,
            badge = SubstitutionBadge.EDITED,
        ),
        SubstitutionRow(
            id = 3,
            original = NamedAmount(1, "Buttermilk", 1.0, "cup"),
            parts = listOf(NamedAmount(5, "Kefir", 1.0, "cup")),
            note = null,
            twoWay = true,
            badge = SubstitutionBadge.MINE,
        ),
    ),
    hiddenSeeded = 2,
)

@PreviewLightDark
@Composable
private fun IngredientDetailSubstitutionsPreview() {
    SousTheme {
        IngredientDetailScreen(
            state = previewState.copy(name = "Buttermilk", isDirty = false, canSave = false, substitutions = previewSubstitutions),
            actions = DetailActions(onAddSubstitution = {}, onEditSubstitution = {}),
            onBack = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun IngredientDetailSeededPreview() {
    SousTheme { IngredientDetailScreen(previewState, DetailActions(), onBack = {}) }
}

@PreviewLightDark
@Composable
private fun IngredientDetailCustomLevelPreview() {
    SousTheme {
        IngredientDetailScreen(
            state = previewState.copy(
                name = "Grandma's chili crisp",
                isEdited = false,
                form = previewForm.copy(
                    baseUnit = BaseUnit.MILLILITRE,
                    categoryId = 1,
                    protein = null,
                    usualLocation = Location.PANTRY,
                    trackingMode = TrackingMode.LEVEL,
                    pantryDays = 90,
                    fridgeDays = 180,
                    freezerDays = null,
                    keepStocked = false,
                    units = emptyList(),
                    aliases = listOf(AliasChip("chilli crisp", learned = false)),
                ),
                shelfLifeBadge = SourceBadge.CUSTOM,
                isDirty = false,
                canSave = false,
                canReset = false,
                canDelete = true,
            ),
            actions = DetailActions(),
            onBack = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun IngredientDetailStockPromptPreview() {
    SousTheme {
        IngredientDetailScreen(
            state = previewState.copy(
                dialog = DetailDialog.StockPrompt(
                    target = TrackingMode.LEVEL,
                    baseUnit = BaseUnit.GRAM,
                    eachUnitName = null,
                    currentBaseUnit = BaseUnit.GRAM,
                    currentEachUnitName = null,
                    batches = listOf(
                        StockBatch(1, Location.FRIDGE, amount = 450.0, level = null),
                        StockBatch(2, Location.FREEZER, amount = 900.0, level = null),
                    ),
                ),
            ),
            actions = DetailActions(),
            onBack = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun IngredientDetailDeleteBlockedPreview() {
    SousTheme {
        IngredientDetailScreen(
            state = previewState.copy(
                name = "Grandma's chili crisp",
                isEdited = false,
                canReset = false,
                canDelete = true,
                dialog = DetailDialog.DeleteBlocked(
                    IngredientUsage(
                        recipes = listOf(RecipeRef(1, "Dan dan noodles"), RecipeRef(2, "Fried eggs")),
                        inventoryItems = mapOf(Location.PANTRY to 1, Location.FRIDGE to 2),
                        groceryItems = 1,
                        substitutions = 2,
                    ),
                ),
            ),
            actions = DetailActions(),
            onBack = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun IngredientDetailCountedUnitsPreview() {
    SousTheme {
        IngredientDetailScreen(
            state = previewState.copy(
                name = "Bagels",
                isEdited = false,
                form = previewForm.copy(
                    protein = null,
                    usualLocation = Location.PANTRY,
                    baseUnit = BaseUnit.EACH,
                    eachUnitName = "bagel",
                    keepStocked = false,
                    keepStockedMinText = "",
                    units = listOf(UnitRow("g", 0.01, learned = false), UnitRow("package", 6.0, learned = false)),
                ),
            ),
            actions = DetailActions(),
            onBack = {},
        )
    }
}

private val previewNutrition = NutritionSection(
    food = LinkedFood(129, "Egg, chicken, whole, raw"),
    perServing = true,
    servingGrams = 50.0,
    servingMeasure = null,
    view = NutritionView(
        rows = Nutrient.entries.map { NutrientRow(it, if (it == Nutrient.SUGARS) null else 4.2, 6) },
        badges = listOf(NutritionBadge.HIGH_PROTEIN),
        uncounted = emptyList(),
        optional = emptyList(),
        saltToTaste = false,
    ),
)

@PreviewLightDark
@Composable
private fun IngredientDetailNutritionPreview() {
    SousTheme {
        Surface {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                NutritionSection(previewNutrition.copy(gramPrompt = GramPrompt(BaseUnit.EACH, "egg")), DetailActions())
                NutritionSection(
                    previewNutrition.copy(food = LinkedFood(null, "NOW Whey Protein Isolate, unflavoured", fromLabel = true)),
                    DetailActions(),
                )
                NutritionSection(
                    previewNutrition.copy(food = null, perServing = false, servingGrams = null, view = null),
                    DetailActions(),
                )
            }
        }
    }
}
