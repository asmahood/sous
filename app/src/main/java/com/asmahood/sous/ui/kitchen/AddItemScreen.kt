package com.asmahood.sous.ui.kitchen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.components.DiscardChangesDialog
import com.asmahood.sous.ui.ingredient.IngredientPickerResults
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.ingredient.SectionLabel
import com.asmahood.sous.ui.ingredient.locationLabel
import com.asmahood.sous.ui.theme.SousTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

/**
 * Add item (full-screen route). [onSaved] runs once the item is added; [onClose] leaves without
 * saving, after confirming if an ingredient was picked. [onAddNewIngredient] opens New ingredient
 * with the search text; the ingredient it returns goes to [AddItemViewModel.onNewIngredient].
 */
@Composable
fun AddItemScreen(
    onClose: () -> Unit,
    onSaved: () -> Unit,
    onAddNewIngredient: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AddItemViewModel = hiltViewModel(),
) {
    val state = viewModel.uiState
    val currentOnSaved by rememberUpdatedState(onSaved)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.saved) {
        if (!state.saved) return@LaunchedEffect
        // Delivered once, and not dropped if it arrives while the screen is still animating in.
        lifecycle.withResumed {}
        currentOnSaved()
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                AddItemMessage.SAVE_FAILED -> R.string.add_item_msg_save_failed
                AddItemMessage.INGREDIENT_GONE -> R.string.add_item_msg_ingredient_gone
            }
            launch { snackbarHostState.showSnackbar(resources.getString(text)) }
        }
    }
    AddItemScreen(
        state = state,
        actions = AddItemActions(
            onClose = onClose,
            onSave = viewModel::save,
            onQueryChange = viewModel::onQueryChange,
            onPick = viewModel::onPick,
            onAddNewIngredient = onAddNewIngredient,
            onChangeIngredient = viewModel::onChangeIngredient,
            onCancelSearch = viewModel::onCancelSearch,
            onAmountChange = viewModel::onAmountChange,
            onUnitChange = viewModel::onUnitChange,
            onLevelChange = viewModel::onLevelChange,
            onAlreadyOpenedChange = viewModel::onAlreadyOpenedChange,
            onLocationChange = viewModel::onLocationChange,
            onUseByChange = viewModel::onUseByChange,
        ),
        today = viewModel.today(),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

/** What the Add item screen can do. */
internal data class AddItemActions(
    val onClose: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onQueryChange: (String) -> Unit = {},
    val onPick: (Long) -> Unit = {},
    val onAddNewIngredient: (String) -> Unit = {},
    val onChangeIngredient: () -> Unit = {},
    val onCancelSearch: () -> Unit = {},
    val onAmountChange: (String) -> Unit = {},
    val onUnitChange: (String?) -> Unit = {},
    val onLevelChange: (Level) -> Unit = {},
    val onAlreadyOpenedChange: (Boolean) -> Unit = {},
    val onLocationChange: (Location) -> Unit = {},
    val onUseByChange: (LocalDate) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddItemScreen(
    state: AddItemUiState,
    actions: AddItemActions,
    today: LocalDate,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmingDiscard by rememberSaveable { mutableStateOf(false) }
    val backToForm = state.searching && state.picked != null
    val close = {
        when {
            backToForm -> actions.onCancelSearch()
            state.isDirty -> confirmingDiscard = true
            else -> actions.onClose()
        }
    }
    // System back and the back swipe; the close button goes through `close` too.
    BackHandler(enabled = backToForm || state.isDirty) { close() }

    if (confirmingDiscard) {
        DiscardChangesDialog(
            text = stringResource(R.string.add_item_discard_text),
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
                title = { Text(stringResource(R.string.title_add_item), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(
                            painter = painterResource(if (backToForm) R.drawable.ic_arrow_back else R.drawable.ic_close),
                            contentDescription = stringResource(if (backToForm) R.string.action_back else R.string.action_close),
                        )
                    }
                },
                actions = {
                    if (!state.searching) {
                        TextButton(onClick = actions.onSave, enabled = state.canSave) {
                            Text(stringResource(R.string.action_save))
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding).imePadding()
        val picked = state.picked
        if (state.searching || picked == null) {
            IngredientSearch(state, actions, contentModifier)
        } else {
            AddItemForm(state, picked, actions, today, contentModifier)
        }
    }
}

@Composable
private fun IngredientSearch(state: AddItemUiState, actions: AddItemActions, modifier: Modifier) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Column(modifier) {
        OutlinedTextField(
            value = state.query,
            onValueChange = actions.onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .focusRequester(focusRequester),
            placeholder = { Text(stringResource(R.string.catalog_search_hint)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
        if (state.query.isBlank()) {
            Text(
                text = stringResource(R.string.add_item_search_prompt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        IngredientPickerResults(
            query = state.query,
            results = state.results,
            onPick = actions.onPick,
            onAddNew = actions.onAddNewIngredient,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
        )
    }
}

@Composable
private fun AddItemForm(
    state: AddItemUiState,
    picked: AddItemIngredient,
    actions: AddItemActions,
    today: LocalDate,
    modifier: Modifier,
) {
    val ingredient = picked.ingredient
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(ingredient.name, style = MaterialTheme.typography.titleMedium) },
            supportingContent = { Text(picked.categoryName) },
            trailingContent = {
                TextButton(onClick = actions.onChangeIngredient) {
                    Text(stringResource(R.string.add_item_change))
                }
            },
        )
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (picked.isExact) {
                AmountFields(state, picked, actions)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel(stringResource(R.string.add_item_level))
                    LevelChoice(selected = state.level, onSelect = actions.onLevelChange)
                }
            }
            if (picked.canOpen) {
                OpenedSwitch(
                    checked = state.alreadyOpened,
                    openedDays = checkNotNull(ingredient.openedDays),
                    onCheckedChange = actions.onAlreadyOpenedChange,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.add_item_location))
                LocationChoice(selected = state.location, onSelect = actions.onLocationChange)
                if (state.needsUseBy) {
                    Text(
                        text = stringResource(
                            R.string.add_item_needs_use_by,
                            ingredient.name,
                            locationLabel(state.location).lowercase(),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (state.needsUseBy) {
                UseByField(useBy = state.useBy, today = today, onPick = actions.onUseByChange)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AmountFields(state: AddItemUiState, picked: AddItemIngredient, actions: AddItemActions) {
    val baseLabel = unitLabel(baseUnitName(picked.ingredient))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        OutlinedTextField(
            value = state.amount,
            onValueChange = actions.onAmountChange,
            modifier = Modifier.weight(1f),
            label = { Text(stringResource(R.string.add_item_amount)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        )
        var expanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            modifier = Modifier.weight(1f),
        ) {
            OutlinedTextField(
                value = unitLabel(state.unit),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                label = { Text(stringResource(R.string.add_item_unit)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                isError = state.conversionFailed,
                modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                picked.units.forEach { unit ->
                    DropdownMenuItem(
                        text = { Text(unitLabel(unit)) },
                        onClick = {
                            actions.onUnitChange(unit)
                            expanded = false
                        },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                    )
                }
            }
        }
    }
    if (state.conversionFailed) {
        Text(
            text = stringResource(R.string.add_item_unit_unconvertible, unitLabel(state.unconvertibleUnit), baseLabel),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/** A unit as the form shows it; null is a plain count ("each"). */
@Composable
private fun unitLabel(unit: String?): String = unit ?: stringResource(R.string.catalog_unit_each)

@Composable
private fun LevelChoice(selected: Level, onSelect: (Level) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Level.entries.forEachIndexed { index, level ->
            SegmentedButton(
                selected = level == selected,
                onClick = { onSelect(level) },
                shape = SegmentedButtonDefaults.itemShape(index, Level.entries.size),
            ) { Text(stringResource(level.label)) }
        }
    }
}

@Composable
private fun LocationChoice(selected: Location, onSelect: (Location) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Location.entries.forEachIndexed { index, location ->
            SegmentedButton(
                selected = location == selected,
                onClick = { onSelect(location) },
                shape = SegmentedButtonDefaults.itemShape(index, Location.entries.size),
            ) { Text(locationLabel(location)) }
        }
    }
}

@Composable
private fun OpenedSwitch(checked: Boolean, openedDays: Int, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.add_item_opened), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = pluralStringResource(R.plurals.add_item_opened_hint, openedDays, openedDays),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UseByField(useBy: LocalDate?, today: LocalDate, onPick: (LocalDate) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.add_item_use_by))
        OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.ic_calendar_month), contentDescription = null)
            Text(
                text = useBy?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
                    ?: stringResource(R.string.add_item_use_by_pick),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
    if (picking) {
        val todayMillis = today.toUtcMillis()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = (useBy ?: today).toUtcMillis(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= todayMillis
                override fun isSelectableYear(year: Int) = year >= today.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let {
                            onPick(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate())
                        }
                        picking = false
                    },
                    enabled = pickerState.selectedDateMillis != null,
                ) { Text(stringResource(R.string.action_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { picking = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private val previewChicken = Ingredient(
    id = 1,
    name = "Chicken thighs",
    categoryId = 1,
    trackingMode = TrackingMode.EXACT,
    baseUnit = BaseUnit.GRAM,
    usualLocation = Location.FRIDGE,
    fridgeDays = 2,
    freezerDays = 90,
    shelfLifeSource = ShelfLifeSource.HEALTH_CANADA,
)

private val previewSalsa = Ingredient(
    id = 2,
    name = "Salsa",
    categoryId = 2,
    trackingMode = TrackingMode.LEVEL,
    baseUnit = BaseUnit.MILLILITRE,
    usualLocation = Location.PANTRY,
    pantryDays = 365,
    openedDays = 14,
    openedLocation = Location.FRIDGE,
    shelfLifeSource = ShelfLifeSource.HEALTH_CANADA,
)

@PreviewLightDark
@Composable
private fun AddItemSearchPreview() {
    SousTheme {
        AddItemScreen(
            state = AddItemUiState(
                query = "chick",
                results = listOf(
                    IngredientPickerRow(1, "Chicken thighs", detail = "Meat"),
                    IngredientPickerRow(3, "Chickpeas", detail = "Canned goods"),
                ),
            ),
            actions = AddItemActions(),
            today = LocalDate.of(2026, 12, 7),
        )
    }
}

@PreviewLightDark
@Composable
private fun AddItemExactPreview() {
    SousTheme {
        AddItemScreen(
            state = AddItemUiState(
                searching = false,
                picked = AddItemIngredient(previewChicken, "Meat", listOf("g", "kg", "oz", "lb")),
                amount = "1",
                unit = "kg",
                location = Location.PANTRY,
                needsUseBy = true,
            ),
            actions = AddItemActions(),
            today = LocalDate.of(2026, 12, 7),
        )
    }
}

@PreviewLightDark
@Composable
private fun AddItemLevelPreview() {
    SousTheme {
        AddItemScreen(
            state = AddItemUiState(
                searching = false,
                picked = AddItemIngredient(previewSalsa, "Condiments", listOf("ml")),
                alreadyOpened = true,
                location = Location.FRIDGE,
            ),
            actions = AddItemActions(),
            today = LocalDate.of(2026, 12, 7),
        )
    }
}
