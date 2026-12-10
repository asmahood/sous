package com.asmahood.sous.ui.grocery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.asmahood.sous.R
import com.asmahood.sous.data.grocery.FreezerSuggestion
import com.asmahood.sous.engine.grocery.GroceryMealSource
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.components.DiscardChangesDialog
import com.asmahood.sous.ui.ingredient.IngredientPickerResults
import com.asmahood.sous.ui.ingredient.SectionLabel
import com.asmahood.sous.ui.ingredient.locationLabel
import com.asmahood.sous.ui.kitchen.AmountUnitFields
import com.asmahood.sous.ui.kitchen.LocationChoice
import com.asmahood.sous.ui.kitchen.UseByDatePickerDialog
import com.asmahood.sous.ui.theme.SousTheme
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** What the Put away screen's controls do. */
data class PutAwayActions(
    val onClose: () -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onAmountChange: (key: Int, text: String) -> Unit = { _, _ -> },
    val onUnitChange: (key: Int, unit: String?) -> Unit = { _, _ -> },
    val onLocationChange: (key: Int, location: Location) -> Unit = { _, _ -> },
    val onFreezeInstead: (key: Int) -> Unit = {},
    val onUseByChange: (key: Int, date: LocalDate) -> Unit = { _, _ -> },
    val onResetUseBy: (key: Int) -> Unit = {},
    val onRemove: (key: Int) -> Unit = {},
    val onStartSearch: () -> Unit = {},
    val onCancelSearch: () -> Unit = {},
    val onQueryChange: (String) -> Unit = {},
    val onPick: (ingredientId: Long) -> Unit = {},
    val onAddNewIngredient: (name: String) -> Unit = {},
)

/**
 * Put away (#28 AC2-AC6): what was bought, where it goes and its use-by, then confirm. [onDone]
 * runs once it's saved (the Grocery tab offers the undo); [onAddNewIngredient] opens New ingredient
 * for the off-list search, which returns to [PutAwayViewModel.onNewIngredient].
 */
@Composable
fun PutAwayScreen(
    onClose: () -> Unit,
    onDone: () -> Unit,
    onAddNewIngredient: (name: String) -> Unit,
    viewModel: PutAwayViewModel = hiltViewModel(),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val state = viewModel.uiState
    val resources = LocalResources.current
    val currentOnDone by rememberUpdatedState(onDone)
    LaunchedEffect(state.done) { if (state.done) currentOnDone() }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(resources.getString(it.text)) }
    }
    PutAwayScreen(
        state = state,
        actions = PutAwayActions(
            onClose = onClose,
            onConfirm = viewModel::confirm,
            onAmountChange = viewModel::onAmountChange,
            onUnitChange = viewModel::onUnitChange,
            onLocationChange = viewModel::onLocationChange,
            onFreezeInstead = viewModel::onFreezeInstead,
            onUseByChange = viewModel::onUseByChange,
            onResetUseBy = viewModel::onResetUseBy,
            onRemove = viewModel::onRemove,
            onStartSearch = viewModel::onStartSearch,
            onCancelSearch = viewModel::onCancelSearch,
            onQueryChange = viewModel::onQueryChange,
            onPick = viewModel::onPick,
            onAddNewIngredient = onAddNewIngredient,
        ),
        snackbarHostState = snackbarHostState,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PutAwayScreen(
    state: PutAwayUiState,
    actions: PutAwayActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmingDiscard by rememberSaveable { mutableStateOf(false) }
    val close = {
        when {
            // The save finishes first, so its undo reaches the Grocery tab.
            state.isSaving -> Unit
            state.searching -> actions.onCancelSearch()
            state.hasChanges -> confirmingDiscard = true
            else -> actions.onClose()
        }
    }
    BackHandler(enabled = state.isSaving || state.searching || state.hasChanges) { close() }
    if (confirmingDiscard) {
        DiscardChangesDialog(
            text = stringResource(R.string.put_away_discard_text),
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
                title = { Text(stringResource(R.string.title_put_away), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(
                            painter = painterResource(if (state.searching) R.drawable.ic_arrow_back else R.drawable.ic_close),
                            contentDescription = stringResource(if (state.searching) R.string.action_back else R.string.action_close),
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (!state.searching && state.isLoaded) ConfirmBar(state, actions.onConfirm)
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding).imePadding()
        when {
            state.searching -> OffListSearch(state, actions, contentModifier)
            state.isLoaded -> PutAwayList(state, actions, contentModifier)
        }
    }
}

@Composable
private fun ConfirmBar(state: PutAwayUiState, onConfirm: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Button(
            onClick = onConfirm,
            enabled = state.canConfirm,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
        ) {
            Text(
                if (state.rows.isEmpty() && state.textRows.isNotEmpty()) {
                    stringResource(R.string.put_away_action_confirm_clear)
                } else {
                    pluralStringResource(R.plurals.put_away_action_confirm, state.rows.size, state.rows.size)
                },
            )
        }
    }
}

@Composable
private fun PutAwayList(state: PutAwayUiState, actions: PutAwayActions, modifier: Modifier) {
    val today = state.today ?: return
    var pickingUseBy by rememberSaveable { mutableStateOf<Int?>(null) }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.isEmpty) {
            item(key = "empty") {
                Text(
                    stringResource(R.string.put_away_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(state.rows, key = { "row-${it.key}" }) { row ->
            PutAwayRowCard(row, today, actions, onPickUseBy = { pickingUseBy = row.key })
        }
        if (state.textRows.isNotEmpty()) {
            item(key = "text-header") {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SectionLabel(stringResource(R.string.put_away_wont_be_stored))
                    Text(
                        stringResource(R.string.put_away_wont_be_stored_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(state.textRows, key = { "text-${it.key}" }) { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(row.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    row.amount?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item(key = "add-off-list") {
            OutlinedButton(onClick = actions.onStartSearch, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                Text(stringResource(R.string.put_away_action_add_off_list), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    val picking = pickingUseBy?.let { key -> state.rows.firstOrNull { it.key == key } }
    if (picking != null) {
        UseByDatePickerDialog(
            initial = picking.useBy ?: today,
            today = today,
            allowPast = false,
            onPick = {
                actions.onUseByChange(picking.key, it)
                pickingUseBy = null
            },
            onDismiss = { pickingUseBy = null },
        )
    }
}

@Composable
private fun PutAwayRowCard(row: PutAwayRowUi, today: LocalDate, actions: PutAwayActions, onPickUseBy: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(row.name, style = MaterialTheme.typography.titleMedium)
                    if (row.offList) {
                        Text(
                            stringResource(R.string.put_away_off_list),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (row.offList) {
                    IconButton(onClick = { actions.onRemove(row.key) }) {
                        Icon(
                            painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.put_away_action_remove, row.name),
                        )
                    }
                }
            }
            row.freezerSuggestion?.let { FreezerBanner(it, today, onFreeze = { actions.onFreezeInstead(row.key) }) }
            when (val amount = row.amount) {
                is PutAwayAmountUi.Amount -> AmountUnitFields(
                    amount = amount.text,
                    unit = amount.unit,
                    units = amount.unitChoices,
                    baseUnitName = amount.baseUnitName,
                    onAmountChange = { actions.onAmountChange(row.key, it) },
                    onUnitChange = { actions.onUnitChange(row.key, it) },
                    amountError = row.problem == PutAwayRowProblem.NEEDS_AMOUNT,
                )
                PutAwayAmountUi.Full -> Text(
                    stringResource(R.string.put_away_full),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            LocationChoice(selected = row.location, onSelect = { actions.onLocationChange(row.key, it) })
            UseByLine(row, today, onPickUseBy = onPickUseBy, onReset = { actions.onResetUseBy(row.key) })
            row.thaw?.let { thaw ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_ac_unit),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        stringResource(R.string.put_away_thaw, dayText(thaw.on, today), thaw.mealName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            row.problem?.let { problem ->
                Text(
                    text = when (problem) {
                        PutAwayRowProblem.NEEDS_AMOUNT -> stringResource(R.string.put_away_needs_amount)
                        PutAwayRowProblem.PICK_UNIT -> stringResource(R.string.put_away_pick_unit, row.name)
                        PutAwayRowProblem.INGREDIENT_GONE -> stringResource(R.string.put_away_ingredient_gone, row.name)
                        PutAwayRowProblem.NEEDS_USE_BY -> stringResource(R.string.put_away_needs_use_by, locationLabel(row.location))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun FreezerBanner(suggestion: FreezerSuggestion, today: LocalDate, onFreeze: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_ac_unit), contentDescription = null)
                Text(
                    stringResource(
                        R.string.put_away_freezer_reason,
                        dayText(suggestion.meal.date, today),
                        suggestion.meal.name,
                        dayText(suggestion.fridgeUseBy, today),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            Button(
                onClick = onFreeze,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary,
                ),
                modifier = Modifier.align(Alignment.End).padding(vertical = 4.dp),
            ) { Text(stringResource(R.string.put_away_action_freeze_instead)) }
        }
    }
}

@Composable
private fun UseByLine(row: PutAwayRowUi, today: LocalDate, onPickUseBy: () -> Unit, onReset: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                row.neverExpires -> Text(
                    stringResource(R.string.put_away_never_expires),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                else -> {
                    val useBy = row.useBy
                    OutlinedButton(
                        onClick = onPickUseBy,
                        colors = if (row.needsUseBy) {
                            ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        } else {
                            ButtonDefaults.outlinedButtonColors()
                        },
                    ) {
                        Icon(painterResource(R.drawable.ic_calendar_month), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            if (useBy != null) {
                                stringResource(R.string.put_away_use_by, fullDate(useBy, today))
                            } else {
                                stringResource(R.string.put_away_set_use_by)
                            },
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
            if (row.useByChosen) {
                TextButton(onClick = onReset) { Text(stringResource(R.string.put_away_action_reset_use_by)) }
            }
        }
        if (row.needsUseBy) {
            Text(
                stringResource(R.string.put_away_needs_use_by, locationLabel(row.location).lowercase()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun OffListSearch(state: PutAwayUiState, actions: PutAwayActions, modifier: Modifier) {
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

/** Today, Tomorrow, a weekday within the week ("Sat"), else "Sat 19 Dec". */
@Composable
private fun dayText(date: LocalDate, today: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return when {
        date == today -> stringResource(R.string.grocery_day_today)
        date == today.plusDays(1) -> stringResource(R.string.grocery_day_tomorrow)
        date.isAfter(today) && date.isBefore(today.plusDays(7)) -> date.format(DateTimeFormatter.ofPattern("EEE", locale))
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))
    }
}

/** "Thu 10 Dec", with the year when it isn't [today]'s ("Tue 5 Oct 2027"). */
@Composable
private fun fullDate(date: LocalDate, today: LocalDate): String {
    val pattern = if (date.year == today.year) "EEE d MMM" else "EEE d MMM yyyy"
    return date.format(DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0]))
}

@PreviewLightDark
@Composable
private fun PutAwayScreenPreview() {
    val today = LocalDate.of(2026, 12, 6)
    val meal = GroceryMealSource(1, today.plusDays(6), MealType.DINNER, "Chicken curry", 500.0, Instant.EPOCH)
    SousTheme {
        PutAwayScreen(
            state = PutAwayUiState(
                isLoaded = true,
                today = today,
                rows = listOf(
                    PutAwayRowUi(
                        key = 0, ingredientId = 1, name = "Chicken thighs",
                        amount = PutAwayAmountUi.Amount("500", "g", listOf("g", "kg"), "g"),
                        location = Location.FRIDGE, useBy = today.plusDays(2), useByChosen = false, neverExpires = false,
                        needsUseBy = false, freezerSuggestion = FreezerSuggestion(today.plusDays(2), meal), thaw = null,
                        offList = false, problem = null,
                    ),
                    PutAwayRowUi(
                        key = 1, ingredientId = 2, name = "Paprika", amount = PutAwayAmountUi.Full,
                        location = Location.PANTRY, useBy = null, useByChosen = false, neverExpires = true,
                        needsUseBy = false, freezerSuggestion = null, thaw = null, offList = false, problem = null,
                    ),
                ),
                textRows = listOf(PutAwayTextRowUi(2, "Paper towels", "2 roll")),
            ),
            actions = PutAwayActions(),
        )
    }
}
