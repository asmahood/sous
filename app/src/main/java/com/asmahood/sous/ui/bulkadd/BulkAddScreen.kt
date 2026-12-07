package com.asmahood.sous.ui.bulkadd

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.ui.catalog.CategoryFilter
import com.asmahood.sous.ui.components.DiscardChangesDialog
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.launch

/**
 * Bulk add (full-screen route): tick many ingredients from the catalog, by category or search, and
 * add them all at once. [onAdded] gets how many items were added, once.
 */
@Composable
fun BulkAddScreen(
    onClose: () -> Unit,
    onAdded: (Int) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BulkAddViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnAdded by rememberUpdatedState(onAdded)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.savedCount) {
        val count = state.savedCount ?: return@LaunchedEffect
        // Delivered once, and not dropped if it arrives while the screen is still animating in.
        lifecycle.withResumed {}
        currentOnAdded(count)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                is BulkAddMessage.StaplesTicked -> if (message.count == 0) {
                    resources.getString(R.string.bulk_add_msg_staples_already_ticked)
                } else {
                    resources.getQuantityString(R.plurals.bulk_add_msg_staples_ticked, message.count, message.count)
                }
                is BulkAddMessage.CantAdd -> resources.getString(R.string.bulk_add_msg_cant_add, message.names.joinToString(", "))
                BulkAddMessage.SaveFailed -> resources.getString(R.string.bulk_add_msg_save_failed)
            }
            // A new message replaces the one showing, so a quick second tap doesn't queue.
            snackbarHostState.currentSnackbarData?.dismiss()
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    BulkAddScreen(
        state = state,
        query = viewModel.query,
        actions = BulkAddActions(
            onClose = onClose,
            onQueryChange = viewModel::onQueryChange,
            onCategorySelected = viewModel::onCategorySelected,
            onStarterStaples = viewModel::onStarterStaples,
            onToggle = viewModel::onToggle,
            onIncrease = viewModel::onIncrease,
            onDecrease = viewModel::onDecrease,
            onAdd = viewModel::add,
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

/** What the bulk add screen can do. */
internal data class BulkAddActions(
    val onClose: () -> Unit = {},
    val onQueryChange: (String) -> Unit = {},
    val onCategorySelected: (Long?) -> Unit = {},
    val onStarterStaples: () -> Unit = {},
    val onToggle: (Long) -> Unit = {},
    val onIncrease: (Long) -> Unit = {},
    val onDecrease: (Long) -> Unit = {},
    val onAdd: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BulkAddScreen(
    state: BulkAddUiState,
    query: String,
    actions: BulkAddActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmingDiscard by rememberSaveable { mutableStateOf(false) }
    val hasTicks = state.tickedCount > 0 && state.savedCount == null
    val close = { if (hasTicks) confirmingDiscard = true else actions.onClose() }
    // System back and the back swipe; the close button goes through `close` too.
    BackHandler(enabled = hasTicks) { close() }

    if (confirmingDiscard) {
        DiscardChangesDialog(
            text = pluralStringResource(R.plurals.bulk_add_discard_text, state.tickedCount, state.tickedCount),
            onDiscard = {
                confirmingDiscard = false
                actions.onClose()
            },
            onKeepEditing = { confirmingDiscard = false },
        )
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_bulk_add), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.action_close),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = { AddBar(state, actions.onAdd) },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            SearchField(query = query, onQueryChange = actions.onQueryChange)
            Chips(
                categories = state.categories,
                selectedCategoryId = state.selectedCategoryId,
                onCategorySelected = actions.onCategorySelected,
                onStarterStaples = actions.onStarterStaples,
            )
            if (!state.isLoaded) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                BulkAddList(
                    content = state.content,
                    selectedCategoryName = state.categories.find { it.id == state.selectedCategoryId }?.name,
                    actions = actions,
                )
            }
        }
    }
}

@Composable
private fun AddBar(state: BulkAddUiState, onAdd: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider()
            Button(
                onClick = onAdd,
                enabled = state.canAdd,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    if (state.tickedCount == 0) {
                        stringResource(R.string.bulk_add_add_none)
                    } else {
                        pluralStringResource(R.plurals.bulk_add_add, state.tickedCount, state.tickedCount)
                    },
                )
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    // Results update as you type, so the Search key only needs to put the keyboard away.
    val keyboardController = LocalSoftwareKeyboardController.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        placeholder = { Text(stringResource(R.string.catalog_search_hint)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.action_clear_search),
                    )
                }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
    )
}

/** Starter staples first, then the category filters. */
@Composable
private fun Chips(
    categories: List<CategoryFilter>,
    selectedCategoryId: Long?,
    onCategorySelected: (Long?) -> Unit,
    onStarterStaples: () -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "staples") {
            AssistChip(
                onClick = onStarterStaples,
                label = { Text(stringResource(R.string.bulk_add_starter_staples)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_playlist_add),
                        contentDescription = null,
                    )
                },
                colors = AssistChipDefaults.assistChipColors(
                    leadingIconContentColor = MaterialTheme.colorScheme.primary,
                ),
            )
        }
        item(key = "all") {
            FilterChip(
                selected = selectedCategoryId == null,
                onClick = { onCategorySelected(null) },
                label = { Text(stringResource(R.string.catalog_filter_all)) },
            )
        }
        items(categories, key = { it.id }) { category ->
            FilterChip(
                selected = category.id == selectedCategoryId,
                onClick = { onCategorySelected(category.id) },
                label = { Text(category.name) },
            )
        }
    }
}

@Composable
private fun BulkAddList(content: BulkAddContent, selectedCategoryName: String?, actions: BulkAddActions) {
    val isEmpty = when (content) {
        is BulkAddContent.Browse -> content.sections.isEmpty()
        is BulkAddContent.Results -> content.rows.isEmpty()
    }
    if (isEmpty) {
        val message = when (content) {
            is BulkAddContent.Browse -> if (selectedCategoryName == null) {
                stringResource(R.string.catalog_empty)
            } else {
                stringResource(R.string.catalog_empty_category)
            }
            is BulkAddContent.Results -> if (selectedCategoryName == null) {
                stringResource(R.string.catalog_no_results, content.query)
            } else {
                stringResource(R.string.catalog_no_results_in_category, content.query, selectedCategoryName)
            }
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp)) {
        when (content) {
            is BulkAddContent.Browse -> content.sections.forEach { section ->
                sectionHeader(section)
                items(section.rows, key = { it.id }) { row -> IngredientRow(row, actions) }
            }
            is BulkAddContent.Results -> items(content.rows, key = { it.id }) { row -> IngredientRow(row, actions) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.sectionHeader(section: BulkAddSection) {
    stickyHeader(key = "category-${section.categoryId}", contentType = "header") {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column {
                HorizontalDivider()
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = section.categoryName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    if (section.tickedCount > 0) {
                        Text(
                            text = pluralStringResource(R.plurals.bulk_add_ticked_in_section, section.tickedCount, section.tickedCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IngredientRow(row: BulkAddRow, actions: BulkAddActions) {
    ListItem(
        modifier = Modifier.toggleable(
            value = row.tick != null,
            role = Role.Checkbox,
            onValueChange = { actions.onToggle(row.id) },
        ),
        leadingContent = { Checkbox(checked = row.tick != null, onCheckedChange = null) },
        headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (row.aliases.isEmpty()) {
            null
        } else {
            {
                Text(
                    text = stringResource(R.string.catalog_also_known_as, row.aliases.joinToString(", ")),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        trailingContent = when (val tick = row.tick) {
            null -> null
            BulkAddTick.Full -> {
                {
                    Text(
                        text = stringResource(R.string.level_full),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            is BulkAddTick.Amount -> {
                { Stepper(row, tick, actions) }
            }
        },
    )
}

@Composable
private fun Stepper(row: BulkAddRow, tick: BulkAddTick.Amount, actions: BulkAddActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { actions.onDecrease(row.id) }, enabled = tick.canDecrease) {
            Icon(
                painter = painterResource(R.drawable.ic_remove),
                contentDescription = stringResource(R.string.bulk_add_decrease, row.name),
            )
        }
        Text(
            text = tick.text,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 48.dp),
        )
        IconButton(onClick = { actions.onIncrease(row.id) }) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = stringResource(R.string.bulk_add_increase, row.name),
            )
        }
    }
}

// ---- Previews ----------------------------------------------------------------------------

private val previewState = BulkAddUiState(
    isLoaded = true,
    categories = listOf(CategoryFilter(1, "Produce"), CategoryFilter(5, "Grains & Baking"), CategoryFilter(6, "Spices & Seasonings")),
    content = BulkAddContent.Browse(
        listOf(
            BulkAddSection(
                1, "Produce", 1,
                listOf(
                    BulkAddRow(1, "Garlic", listOf("garlic bulb"), BulkAddTick.Amount("2 bulb", canDecrease = true)),
                    BulkAddRow(2, "Onion", emptyList(), null),
                ),
            ),
            BulkAddSection(
                5, "Grains & Baking", 2,
                listOf(
                    BulkAddRow(3, "All-purpose flour", emptyList(), BulkAddTick.Full),
                    BulkAddRow(4, "White rice", emptyList(), BulkAddTick.Amount("100 g", canDecrease = false)),
                ),
            ),
        ),
    ),
    tickedCount = 3,
)

@PreviewLightDark
@Composable
private fun BulkAddScreenPreview() {
    SousTheme {
        BulkAddScreen(previewState, "", BulkAddActions())
    }
}
