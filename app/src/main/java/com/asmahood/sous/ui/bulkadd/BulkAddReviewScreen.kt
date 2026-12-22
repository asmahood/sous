package com.asmahood.sous.ui.bulkadd

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.ui.ingredient.SectionLabel
import com.asmahood.sous.ui.ingredient.locationLabel
import com.asmahood.sous.ui.kitchen.AmountUnitFields
import com.asmahood.sous.ui.kitchen.LevelChoice
import com.asmahood.sous.ui.kitchen.LocationChoice
import com.asmahood.sous.ui.kitchen.UseByField
import com.asmahood.sous.ui.kitchen.countedUnit
import com.asmahood.sous.ui.kitchen.label
import com.asmahood.sous.ui.kitchen.parseAmount
import com.asmahood.sous.ui.kitchen.unitLabel
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * Bulk add's review step (full-screen route): every ticked item with its location and amount or
 * level, editable, then Save all. [onBack] returns to browse with everything kept; [onSaved] gets
 * how many items were added, once.
 */
@Composable
fun BulkAddReviewScreen(
    viewModel: BulkAddViewModel,
    onBack: () -> Unit,
    onSaved: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.reviewState.collectAsStateWithLifecycle()
    val currentOnSaved by rememberUpdatedState(onSaved)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.savedCount) {
        val count = state.savedCount ?: return@LaunchedEffect
        // Delivered once, and not dropped if it arrives while the screen is still animating in.
        lifecycle.withResumed {}
        currentOnSaved(count)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.reviewMessages.collect { message ->
            val text = when (message) {
                is BulkAddReviewMessage.IngredientGone -> resources.getString(R.string.bulk_add_review_msg_gone, message.name)
                BulkAddReviewMessage.SaveFailed -> resources.getString(R.string.bulk_add_msg_save_failed)
            }
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    BulkAddReviewScreen(
        state = state,
        actions = BulkAddReviewActions(
            onBack = onBack,
            onSaveAll = viewModel::saveAll,
            onExpand = viewModel::onExpand,
            onRemove = viewModel::onRemove,
            onLocationChange = viewModel::onLocationChange,
            onAmountChange = viewModel::onAmountChange,
            onUnitChange = viewModel::onUnitChange,
            onLevelChange = viewModel::onLevelChange,
            onUseByChange = viewModel::onUseByChange,
            onResetUseBy = viewModel::onResetUseBy,
        ),
        today = viewModel.today(),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

/** What the review screen can do; each row action takes the row's ingredient id. */
internal data class BulkAddReviewActions(
    val onBack: () -> Unit = {},
    val onSaveAll: () -> Unit = {},
    val onExpand: (Long) -> Unit = {},
    val onRemove: (Long) -> Unit = {},
    val onLocationChange: (Long, Location) -> Unit = { _, _ -> },
    val onAmountChange: (Long, String) -> Unit = { _, _ -> },
    val onUnitChange: (Long, String?) -> Unit = { _, _ -> },
    val onLevelChange: (Long, Level) -> Unit = { _, _ -> },
    val onUseByChange: (Long, LocalDate) -> Unit = { _, _ -> },
    val onResetUseBy: (Long) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BulkAddReviewScreen(
    state: BulkAddReviewUiState,
    actions: BulkAddReviewActions,
    today: LocalDate,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_bulk_add_review), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        bottomBar = { SaveAllBar(state, actions.onSaveAll) },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding).imePadding()
        when {
            !state.isLoaded -> Box(contentModifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.rows.isEmpty() -> EmptyReview(actions.onBack, contentModifier)
            else -> LazyColumn(contentModifier) {
                items(state.rows, key = { it.ingredientId }) { row ->
                    ReviewRow(row, actions, today)
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun SaveAllBar(state: BulkAddReviewUiState, onSaveAll: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider()
            Button(
                onClick = onSaveAll,
                enabled = state.canSave,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                val count = state.rows.size
                Text(
                    if (count == 0) {
                        stringResource(R.string.bulk_add_save_none)
                    } else {
                        pluralStringResource(R.plurals.bulk_add_save_all, count, count)
                    },
                )
            }
        }
    }
}

@Composable
private fun EmptyReview(onBack: () -> Unit, modifier: Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.bulk_add_review_empty), style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(onClick = onBack) { Text(stringResource(R.string.bulk_add_review_back_to_browse)) }
    }
}

@Composable
private fun ReviewRow(row: BulkAddReviewRow, actions: BulkAddReviewActions, today: LocalDate) {
    val id = row.ingredientId
    val problem = row.problem
    val summary = stringResource(R.string.bulk_add_review_summary, locationLabel(row.location), quantityText(row))
    val expandedLabel = stringResource(if (row.expanded) R.string.bulk_add_review_expanded else R.string.bulk_add_review_collapsed)
    Column(Modifier.animateContentSize()) {
        ListItem(
            modifier = Modifier
                .clickable { actions.onExpand(id) }
                .semantics { stateDescription = expandedLabel },
            headlineContent = { Text(row.name) },
            supportingContent = {
                if (problem != null && !row.expanded) {
                    Text(problemText(row, problem), color = MaterialTheme.colorScheme.error)
                } else {
                    Text(summary)
                }
            },
            leadingContent = {
                Icon(
                    painterResource(if (row.expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                    contentDescription = null,
                )
            },
            trailingContent = {
                IconButton(onClick = { actions.onRemove(id) }) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.bulk_add_review_remove, row.name),
                    )
                }
            },
        )
        if (row.expanded) {
            ReviewEditor(row, actions, today)
        }
    }
}

@Composable
private fun ReviewEditor(row: BulkAddReviewRow, actions: BulkAddReviewActions, today: LocalDate) {
    val id = row.ingredientId
    Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (row.isExact) {
            AmountUnitFields(
                amount = row.amount,
                unit = row.unit,
                units = row.units,
                baseUnitName = row.baseUnitName,
                onAmountChange = { actions.onAmountChange(id, it) },
                onUnitChange = { actions.onUnitChange(id, it) },
                conversionFailed = row.conversionFailed,
                unconvertibleUnit = row.unconvertibleUnit,
                amountError = row.problem == ReviewProblem.AMOUNT,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.add_item_level))
                LevelChoice(selected = row.level, onSelect = { actions.onLevelChange(id, it) })
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(stringResource(R.string.add_item_location))
            LocationChoice(selected = row.location, onSelect = { actions.onLocationChange(id, it) })
            if (row.needsUseBy) {
                Text(
                    text = stringResource(R.string.add_item_needs_use_by, row.name, locationLabel(row.location).lowercase()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        UseByField(
            useBy = row.useBy,
            estimated = row.estimatedUseBy,
            neverExpires = row.neverExpires,
            today = today,
            onPick = { actions.onUseByChange(id, it) },
            onReset = { actions.onResetUseBy(id) },
        )
    }
}

/** "200 g", "6", "2 bulbs", or the level. */
@Composable
private fun quantityText(row: BulkAddReviewRow): String = if (row.isExact) {
    val amount = parseAmount(row.amount.trim())
    val unit = row.unit?.trim()?.ifEmpty { null }?.let { if (amount != null) countedUnit(it, amount) else it }
    listOfNotNull(row.amount.trim().ifEmpty { "–" }, unit).joinToString(" ")
} else {
    stringResource(row.level.label)
}

@Composable
private fun problemText(row: BulkAddReviewRow, problem: ReviewProblem): String = when (problem) {
    ReviewProblem.NEEDS_USE_BY -> stringResource(R.string.bulk_add_review_needs_use_by, locationLabel(row.location).lowercase())
    ReviewProblem.AMOUNT -> stringResource(R.string.bulk_add_review_needs_amount)
    ReviewProblem.CONVERSION -> stringResource(
        R.string.bulk_add_review_unconvertible,
        unitLabel(row.unconvertibleUnit),
        unitLabel(row.baseUnitName),
    )
}

private val previewRows = listOf(
    BulkAddReviewRow(1, "Garlic", isExact = true, location = Location.PANTRY, amount = "3", unit = "bulb", units = listOf("bulb"), baseUnitName = "bulb"),
    BulkAddReviewRow(
        2,
        "Milk",
        isExact = true,
        location = Location.FREEZER,
        amount = "1",
        unit = "l",
        units = listOf("ml", "l"),
        baseUnitName = "ml",
        needsUseBy = true,
    ),
    BulkAddReviewRow(3, "Salt", isExact = false, location = Location.PANTRY, level = Level.LOW, neverExpires = true, expanded = true),
    BulkAddReviewRow(4, "White rice", isExact = true, location = Location.PANTRY, amount = "", unit = "g", units = listOf("g", "kg"), baseUnitName = "g"),
)

@PreviewLightDark
@Composable
private fun BulkAddReviewPreview() {
    SousTheme {
        BulkAddReviewScreen(
            state = BulkAddReviewUiState(isLoaded = true, rows = previewRows),
            actions = BulkAddReviewActions(),
            today = LocalDate.of(2026, 12, 7),
        )
    }
}

@PreviewLightDark
@Composable
private fun BulkAddReviewEmptyPreview() {
    SousTheme {
        BulkAddReviewScreen(
            state = BulkAddReviewUiState(isLoaded = true),
            actions = BulkAddReviewActions(),
            today = LocalDate.of(2026, 12, 7),
        )
    }
}
