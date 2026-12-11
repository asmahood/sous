package com.asmahood.sous.ui.ingredient

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.data.catalog.DuplicateIngredient
import com.asmahood.sous.data.seed.CnfFood
import com.asmahood.sous.engine.catalog.newIngredient
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors
import kotlinx.coroutines.launch

/**
 * New ingredient (full-screen route). [onDone] gets the ingredient the caller should select:
 * the one just saved, or the existing one the user chose instead of a duplicate. [onClose]
 * leaves without one, after confirming if anything was entered.
 */
@Composable
fun NewIngredientScreen(
    onClose: () -> Unit,
    onDone: (NewIngredientResult) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: NewIngredientViewModel = hiltViewModel(),
) {
    val state = viewModel.uiState
    val currentOnDone by rememberUpdatedState(onDone)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.result) {
        val result = state.result ?: return@LaunchedEffect
        // Delivered once per result, and not dropped if it arrives while the screen is still
        // animating in: it waits until the screen is resumed.
        lifecycle.withResumed {}
        currentOnDone(result)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.saveFailures.collect {
            launch { snackbarHostState.showSnackbar(resources.getString(R.string.ingredient_msg_save_failed)) }
        }
    }
    NewIngredientScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        onClose = onClose,
        onNameChange = viewModel::onNameChange,
        onCategorySelected = viewModel::onCategorySelected,
        onTrackingModeChange = viewModel::onTrackingModeChange,
        onBaseUnitChange = viewModel::onBaseUnitChange,
        onEachUnitNameChange = viewModel::onEachUnitNameChange,
        onShelfLifeChange = viewModel::onShelfLifeChange,
        onUseExisting = viewModel::useExisting,
        onSave = viewModel::save,
        onNutritionClick = viewModel::onNutritionClick,
        onCnfQueryChange = viewModel::onCnfQueryChange,
        onCnfPicked = viewModel::onCnfPicked,
        onPickerDismissed = viewModel::onPickerDismissed,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewIngredientScreen(
    state: NewIngredientUiState,
    onClose: () -> Unit,
    onNameChange: (String) -> Unit,
    onCategorySelected: (Long) -> Unit,
    onTrackingModeChange: (TrackingMode) -> Unit,
    onBaseUnitChange: (BaseUnit) -> Unit,
    onEachUnitNameChange: (String) -> Unit,
    onShelfLifeChange: (Location, Int?) -> Unit,
    onUseExisting: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onNutritionClick: () -> Unit = {},
    onCnfQueryChange: (String) -> Unit = {},
    onCnfPicked: (CnfFood?) -> Unit = {},
    onPickerDismissed: () -> Unit = {},
) {
    var confirmingDiscard by rememberSaveable { mutableStateOf(false) }
    val askBeforeClosing = state.isDirty && state.result == null
    val close = { if (askBeforeClosing) confirmingDiscard = true else onClose() }
    // System back and the back swipe; the close button goes through `close` too.
    BackHandler(enabled = askBeforeClosing) { confirmingDiscard = true }

    if (confirmingDiscard) {
        DiscardDialog(
            onDiscard = {
                confirmingDiscard = false
                onClose()
            },
            onKeepEditing = { confirmingDiscard = false },
        )
    }

    state.picker?.let { picker ->
        CnfFoodPicker(
            picker = picker,
            currentCode = state.form.cnfFood?.foodCode,
            onQueryChange = onCnfQueryChange,
            onPick = onCnfPicked,
            onDismiss = onPickerDismissed,
        )
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.title_new_ingredient), modifier = Modifier.semantics { heading() })
                },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.action_close),
                        )
                    }
                },
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Button(
                    onClick = onSave,
                    enabled = state.canSave,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(16.dp),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.form.name,
                    onValueChange = onNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.new_ingredient_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                )
                state.duplicate?.let { DuplicateWarning(it, onUseExisting) }
            }
            CategoryField(
                categories = state.categories,
                selected = state.category,
                onSelect = onCategorySelected,
            )
            if (state.category != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel(stringResource(R.string.ingredient_tracking))
                    TrackingModeChoice(selected = state.form.trackingMode, onSelect = onTrackingModeChange)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel(stringResource(R.string.ingredient_unit))
                    BaseUnitChoice(selected = state.form.baseUnit, onSelect = onBaseUnitChange)
                    if (state.form.baseUnit == BaseUnit.EACH) {
                        EachUnitNameField(value = state.form.eachUnitName, onValueChange = onEachUnitNameChange)
                    }
                }
                ShelfLifeField(form = state.form, onShelfLifeChange = onShelfLifeChange)
                NutritionField(food = state.form.cnfFood, onClick = onNutritionClick)
            }
        }
    }
}

/** The shelf-life cells; tapping one opens the same days dialog as the Ingredient detail screen. */
@Composable
private fun ShelfLifeField(form: NewIngredientForm, onShelfLifeChange: (Location, Int?) -> Unit) {
    var editing by rememberSaveable { mutableStateOf<Location?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.ingredient_shelf_life))
        ShelfLifeCells(days = form::shelfLifeDays, onEdit = { editing = it })
        Text(
            text = stringResource(R.string.ingredient_shelf_life_help),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    editing?.let { location ->
        ShelfLifeDialog(
            location = location,
            days = form.shelfLifeDays(location),
            onDone = { onShelfLifeChange(location, it) },
            onDismiss = { editing = null },
        )
    }
}

/** The optional CNF food to link (#67 AC3); tapping it opens the CNF food picker. */
@Composable
private fun NutritionField(food: CnfFood?, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ValueRow(
            label = stringResource(R.string.ingredient_nutrition),
            value = food?.name ?: stringResource(R.string.new_ingredient_nutrition_unlinked),
            onClick = onClick,
        )
        Text(
            text = stringResource(R.string.new_ingredient_nutrition_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DuplicateWarning(duplicate: DuplicateIngredient, onUseExisting: () -> Unit) {
    val warning = MaterialTheme.extendedColors.warning
    val name = duplicate.ingredient.name
    Surface(
        color = warning.colorContainer,
        contentColor = warning.onColorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 4.dp)) {
            Text(
                text = if (duplicate.matchedAlias == null) {
                    stringResource(R.string.new_ingredient_duplicate, name)
                } else {
                    stringResource(R.string.new_ingredient_duplicate_alias, name, duplicate.matchedAlias)
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            TextButton(onClick = onUseExisting, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.new_ingredient_use_existing, name))
            }
        }
    }
}

@Composable
private fun CategoryField(categories: List<Category>, selected: Category?, onSelect: (Long) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ValueRow(
            label = stringResource(R.string.ingredient_category),
            value = selected?.name ?: stringResource(R.string.new_ingredient_category_hint),
            onClick = { choosing = true },
        )
        if (selected == null) {
            Text(
                text = stringResource(R.string.new_ingredient_category_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (choosing) {
        ChoiceDialog(
            title = stringResource(R.string.ingredient_category),
            options = categories.map { it.id as Long? to it.name },
            selected = selected?.id,
            onSelect = { id -> id?.let(onSelect) },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun DiscardDialog(onDiscard: () -> Unit, onKeepEditing: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(stringResource(R.string.ingredient_discard_title)) },
        text = { Text(stringResource(R.string.new_ingredient_discard_text)) },
        confirmButton = {
            TextButton(onClick = onDiscard) { Text(stringResource(R.string.ingredient_discard)) }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) { Text(stringResource(R.string.ingredient_keep_editing)) }
        },
    )
}

// ---- Previews ----------------------------------------------------------------------------

private val previewProduce = Category(
    id = 1,
    name = "Produce",
    sortOrder = 0,
    defaultTrackingMode = TrackingMode.EXACT,
    defaultBaseUnit = BaseUnit.EACH,
    defaultLocation = Location.FRIDGE,
    defaultFridgeDays = 5,
    defaultFreezerDays = 240,
)

private val previewCategories = listOf(
    previewProduce,
    previewProduce.copy(id = 2, name = "Meat & Poultry", sortOrder = 1, defaultBaseUnit = BaseUnit.GRAM),
)

@Composable
private fun Preview(state: NewIngredientUiState) {
    SousTheme {
        NewIngredientScreen(state, {}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {})
    }
}

@PreviewLightDark
@Composable
private fun NewIngredientEmptyPreview() {
    Preview(NewIngredientUiState(form = NewIngredientForm(name = "Dragon fruit"), categories = previewCategories))
}

@PreviewLightDark
@Composable
private fun NewIngredientFilledPreview() {
    Preview(
        NewIngredientUiState(
            form = NewIngredientForm(
                name = "Dragon fruit",
                categoryId = 1,
                baseUnit = BaseUnit.EACH,
                eachUnitName = "fruit",
                fridgeDays = 5,
                freezerDays = 240,
                cnfFood = CnfFood(
                    foodCode = 1, name = "Pitaya (dragon fruit), raw", caloriesKcal = null, fatG = null,
                    satTransFatG = null, cholesterolMg = null, sodiumMg = null, carbohydrateG = null, fibreG = null,
                    sugarsG = null, proteinG = null, potassiumMg = null, calciumMg = null, ironMg = null,
                    servingGrams = null, servingLabel = null,
                ),
            ),
            categories = previewCategories,
            isDirty = true,
        ),
    )
}

@PreviewLightDark
@Composable
private fun NewIngredientDuplicatePreview() {
    Preview(
        NewIngredientUiState(
            form = NewIngredientForm(name = "Scallions"),
            categories = previewCategories,
            duplicate = DuplicateIngredient(
                ingredient = previewProduce.newIngredient("Green onion").copy(id = 11),
                entered = "Scallions",
                matchedAlias = "scallion",
            ),
        ),
    )
}
