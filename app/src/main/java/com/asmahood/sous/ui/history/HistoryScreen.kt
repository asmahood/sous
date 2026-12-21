package com.asmahood.sous.ui.history

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** History (#46 AC3, #44 AC4): every cook session newest first, filterable, each dish rateable. */
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onOpenRecipe: (Long) -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val deleteDialog by viewModel.deleteDialog.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                HistoryMessage.COOK_GONE -> resources.getString(R.string.history_cook_gone)
                HistoryMessage.DELETED -> resources.getString(R.string.history_deleted)
                HistoryMessage.DELETED_RESTORED -> resources.getString(R.string.history_deleted_restored)
                HistoryMessage.DELETED_PARTLY_RESTORED -> resources.getString(R.string.history_deleted_partly_restored)
            }
            snackbarHostState.showSnackbar(text)
        }
    }
    HistoryScreen(
        state = state,
        onBack = onBack,
        onFiltersChange = viewModel::onFiltersChange,
        onRate = viewModel::rate,
        onEntryAction = { action ->
            when (action) {
                is HistoryEntryAction.OpenRecipe -> onOpenRecipe(action.recipeId)
                is HistoryEntryAction.Delete -> viewModel.requestDelete(action.mealId)
            }
        },
        snackbarHostState = snackbarHostState,
        deleteDialog = deleteDialog,
        onConfirmDelete = viewModel::confirmDelete,
        onDismissDelete = viewModel::dismissDelete,
    )
}

/** What an entry's menu offers. */
sealed interface HistoryEntryAction {
    /** Opens the recipe of one of the cook's dishes, while it exists. */
    data class OpenRecipe(val recipeId: Long, val name: String) : HistoryEntryAction

    /** Deletes the cook, after confirming (#46 AC4). */
    data class Delete(val mealId: Long) : HistoryEntryAction
}

/** The entry's menu: Open for each dish's recipe that still exists, main first, then Delete. */
internal fun HistoryEntryView.actions(): List<HistoryEntryAction> =
    dishes.mapNotNull { dish -> dish.recipeId?.let { HistoryEntryAction.OpenRecipe(it, dish.name) } }
        .distinctBy { it.recipeId } + HistoryEntryAction.Delete(mealId)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryScreen(
    state: HistoryUiState,
    onBack: () -> Unit,
    onFiltersChange: (HistoryFilters) -> Unit,
    onRate: (mealId: Long, dishId: Long, rating: Rating?) -> Unit,
    onEntryAction: (HistoryEntryAction) -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    deleteDialog: DeleteDialog? = null,
    onConfirmDelete: (restore: Boolean) -> Unit = {},
    onDismissDelete: () -> Unit = {},
) {
    var openField by rememberSaveable { mutableStateOf<HistoryFilterField?>(null) }
    deleteDialog?.let { DeleteCookDialog(it, onConfirm = onConfirmDelete, onDismiss = onDismissDelete) }
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.history_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            HistoryUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            is HistoryUiState.Loaded -> {
                if (state.totalCooks == 0) {
                    EmptyHistory(contentModifier)
                } else {
                    Column(contentModifier) {
                        HistoryFilterChipRow(
                            filters = state.filters,
                            options = state.options,
                            onOpenField = { openField = it },
                            onClearAll = { onFiltersChange(HistoryFilters()) },
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                        if (state.entries.isEmpty()) {
                            NoMatches(onClear = { onFiltersChange(HistoryFilters()) }, modifier = Modifier.fillMaxSize())
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(state.entries, key = { "cook${it.mealId}" }) { entry ->
                                    HistoryEntryCard(entry, onRate = onRate, onAction = onEntryAction)
                                }
                            }
                        }
                    }
                    openField?.let { field ->
                        HistoryFilterSheet(
                            field = field,
                            filters = state.filters,
                            options = state.options,
                            resultCount = state.entries.size,
                            onFiltersChange = onFiltersChange,
                            onDismiss = { openField = null },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHistory(modifier: Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.history_empty_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.history_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun NoMatches(onClear: () -> Unit, modifier: Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.history_no_matches), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        TextButton(onClick = onClear, modifier = Modifier.padding(top = 8.dp)) {
            Text(stringResource(R.string.history_clear_filters))
        }
    }
}

/** One cook: when, for which meal and how many; then its main and sides, each with its rating. */
@Composable
private fun HistoryEntryCard(
    entry: HistoryEntryView,
    onRate: (mealId: Long, dishId: Long, rating: Rating?) -> Unit,
    onAction: (HistoryEntryAction) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { DateTimeFormatter.ofPattern("EEE d MMM yyyy", locale) }
    OutlinedCard(modifier = Modifier.fillMaxWidth().testTag(historyEntryTag(entry.mealId))) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val mealType = entry.mealType?.let { stringResource(it.label) }
                val portions = pluralStringResource(R.plurals.recipe_detail_cook_portions, entry.portions, entry.portions)
                Text(
                    listOfNotNull(entry.date.format(format), mealType, portions).joinToString(" · "),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                EntryMenu(entry.actions(), onAction)
            }
            Column(modifier = Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                entry.rateable.forEachIndexed { index, dish ->
                    if (index > 0) HorizontalDivider()
                    DishRow(dish, onRate = { onRate(entry.mealId, dish.dishId, it) })
                    val seasonings = entry.seasoningsOf(dish)
                    if (seasonings.isNotEmpty()) {
                        Text(
                            stringResource(R.string.history_with_seasoning, seasonings.joinToString(", ") { it.name }),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                entry.substitutions.forEach { used ->
                    Text(
                        usedSubstituteText(used),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

internal fun historyEntryTag(mealId: Long) = "history_entry_$mealId"

/** The entry's ⋮ menu. */
@Composable
private fun EntryMenu(actions: List<HistoryEntryAction>, onAction: (HistoryEntryAction) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.history_entry_more))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = {
                        Text(
                            when (action) {
                                is HistoryEntryAction.OpenRecipe -> stringResource(R.string.history_open_recipe, action.name)
                                is HistoryEntryAction.Delete -> stringResource(R.string.action_delete)
                            },
                        )
                    },
                    onClick = {
                        expanded = false
                        onAction(action)
                    },
                )
            }
        }
    }
}

/**
 * Confirms deleting a cook. With [DeleteDialog.canRestore], a ticked Restore inventory checkbox;
 * otherwise a line saying the inventory stays (and, when [DeleteDialog.expired], why).
 */
@Composable
private fun DeleteCookDialog(dialog: DeleteDialog, onConfirm: (restore: Boolean) -> Unit, onDismiss: () -> Unit) {
    var restore by rememberSaveable(dialog.mealId) { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(DELETE_DIALOG_TAG),
        title = { Text(stringResource(R.string.history_delete_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.history_delete_body))
                if (dialog.canRestore) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(value = restore, role = Role.Checkbox, onValueChange = { restore = it })
                            .testTag(RESTORE_CHECKBOX_TAG),
                    ) {
                        Checkbox(checked = restore, onCheckedChange = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(stringResource(R.string.history_delete_restore), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(R.string.history_delete_restore_help),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    if (dialog.expired) Text(stringResource(R.string.history_delete_expired))
                    Text(stringResource(R.string.history_delete_inventory_stays))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(dialog.canRestore && restore) }) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

internal const val DELETE_DIALOG_TAG = "history_delete_dialog"
internal const val RESTORE_CHECKBOX_TAG = "history_delete_restore"

/** A main or side: its name, and a button with its rating (or Rate) that opens the rating menu. */
@Composable
private fun DishRow(dish: HistoryDishView, onRate: (Rating?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(
                dish.name,
                style = if (dish.role == DishRole.MAIN) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            )
            if (dish.role == DishRole.SIDE) {
                Text(
                    stringResource(R.string.history_side),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        RatingButton(dish, onRate)
    }
}

@Composable
private fun RatingButton(dish: HistoryDishView, onRate: (Rating?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val modifier = Modifier.testTag(rateButtonTag(dish.dishId))
        val rating = dish.rating
        if (rating == null) {
            OutlinedButton(onClick = { expanded = true }, modifier = modifier) { Text(stringResource(R.string.history_rate)) }
        } else {
            TextButton(onClick = { expanded = true }, modifier = modifier) { Text(stringResource(rating.label)) }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Rating.entries.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(stringResource(choice.label)) },
                    leadingIcon = {
                        if (choice == rating) {
                            Icon(painterResource(R.drawable.ic_check), contentDescription = null, Modifier.size(20.dp))
                        }
                    },
                    onClick = {
                        expanded = false
                        if (choice != rating) onRate(choice)
                    },
                )
            }
            if (rating != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.history_clear_rating)) },
                    onClick = {
                        expanded = false
                        onRate(null)
                    },
                )
            }
        }
    }
}

internal fun rateButtonTag(dishId: Long) = "history_rate_$dishId"

@get:StringRes
private val Rating.label: Int
    get() = when (this) {
        Rating.UP -> R.string.rating_up
        Rating.MEH -> R.string.rating_meh
        Rating.DOWN -> R.string.rating_down
    }

@get:StringRes
private val MealType.label: Int
    get() = when (this) {
        MealType.LUNCH -> R.string.meal_type_lunch
        MealType.DINNER -> R.string.meal_type_dinner
    }

private val previewState = HistoryUiState.Loaded(
    entries = listOf(
        HistoryEntryView(
            mealId = 2,
            date = LocalDate.of(2026, 12, 7),
            mealType = MealType.DINNER,
            portions = 4,
            dishes = listOf(
                HistoryDishView(1, 1, "Roast chicken", DishRole.MAIN, Rating.UP),
                HistoryDishView(2, 2, "Garlic rice", DishRole.SIDE, null),
                HistoryDishView(3, 3, "Cajun rub", DishRole.SEASONING, null),
            ),
        ),
        HistoryEntryView(
            mealId = 1,
            date = LocalDate.of(2026, 12, 3),
            mealType = null,
            portions = 2,
            dishes = listOf(HistoryDishView(4, null, "Old chili", DishRole.MAIN, Rating.MEH)),
        ),
    ),
    totalCooks = 2,
    filters = HistoryFilters(),
    options = HistoryFilterOptions(
        recipes = listOf(HistoryOption(1, "Roast chicken"), HistoryOption(2, "Garlic rice")),
        proteins = listOf(Protein.CHICKEN),
    ),
)

@PreviewLightDark
@Composable
private fun HistoryScreenPreview() {
    SousTheme {
        HistoryScreen(state = previewState, onBack = {}, onFiltersChange = {}, onRate = { _, _, _ -> }, onEntryAction = {})
    }
}
