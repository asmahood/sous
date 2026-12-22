package com.asmahood.sous.ui.kitchen

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.ui.components.Badge
import com.asmahood.sous.ui.components.UndoSnackbarEffect
import com.asmahood.sous.ui.cook.shortDayText
import com.asmahood.sous.ui.ingredient.locationLabel
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors
import com.asmahood.sous.ui.usesoon.UseSoonBanner
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Kitchen tab home: what is in the pantry, fridge and freezer, with use-by dates, sorted by
 * category or use-by and searchable from the top bar.
 * [onAddItem] shows the Add item button; null hides it until the add screen exists.
 * [onBulkAdd] shows the Bulk add action in the top bar and on an empty kitchen; null hides it.
 * [onOpenUseSoon] opens the use-soon list from the banner above the list, shown while something
 * needs using soon (and not while searching); null hides it.
 * [snackbarHostState] shows messages from screens that return here ("Added 5 items").
 * [onOpenItem] opens one item: a row with a single item, a leftover, or a batch of an expanded row.
 * The view model's undoable change (handed back by the item screen) is offered in the snackbar.
 */
@Composable
fun KitchenScreen(
    onAddItem: (() -> Unit)?,
    onOpenItem: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onBulkAdd: (() -> Unit)? = null,
    onOpenUseSoon: (() -> Unit)? = null,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    viewModel: KitchenViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    UndoSnackbarEffect(
        action = viewModel.undoAction,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel::onUndo,
        onDismissed = viewModel::onUndoDismissed,
    )
    LaunchedEffect(viewModel) {
        viewModel.undoProblems.collect { problem ->
            launch { snackbarHostState.showSnackbar(resources.getString(problem.message)) }
        }
    }
    KitchenScreen(
        state = state,
        onSelectTab = viewModel::onSelectTab,
        onToggleExpanded = viewModel::onToggleExpanded,
        onAddItem = onAddItem,
        onOpenItem = onOpenItem,
        modifier = modifier,
        onBulkAdd = onBulkAdd,
        onOpenUseSoon = onOpenUseSoon,
        snackbarHostState = snackbarHostState,
        query = viewModel.query,
        onQueryChange = viewModel::onQueryChange,
        onOpenSearch = viewModel::onOpenSearch,
        onCloseSearch = viewModel::onCloseSearch,
        onSortChange = viewModel::onSortChange,
    )
}

@Composable
internal fun KitchenScreen(
    state: KitchenUiState,
    onSelectTab: (KitchenTab) -> Unit,
    onToggleExpanded: (String) -> Unit,
    onAddItem: (() -> Unit)?,
    onOpenItem: (Long) -> Unit,
    modifier: Modifier = Modifier,
    /** The search field's text; [KitchenUiState.query] is what the shown list was loaded for. */
    query: String = state.query,
    onQueryChange: (String) -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onCloseSearch: () -> Unit = {},
    onSortChange: (KitchenSort) -> Unit = {},
    onBulkAdd: (() -> Unit)? = null,
    onOpenUseSoon: (() -> Unit)? = null,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    BackHandler(enabled = state.searching, onBack = onCloseSearch)
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            // No scroll behaviour: the bar would tint on scroll while the tabs under it don't.
            Column {
                KitchenTopBar(
                    searching = state.searching,
                    query = query,
                    sort = state.sort,
                    onQueryChange = onQueryChange,
                    onOpenSearch = onOpenSearch,
                    onCloseSearch = onCloseSearch,
                    onSortChange = onSortChange,
                    onBulkAdd = onBulkAdd,
                )
                PrimaryTabRow(selectedTabIndex = state.selected.ordinal) {
                    KitchenTab.entries.forEach { tab ->
                        Tab(
                            selected = tab == state.selected,
                            onClick = { onSelectTab(tab) },
                            text = { Text(stringResource(tab.label)) },
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (onAddItem != null) {
                ExtendedFloatingActionButton(
                    onClick = onAddItem,
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(R.string.kitchen_action_add_item)) },
                )
            }
        },
    ) { innerPadding ->
        val useSoon = state.useSoon.takeUnless { state.searching }
        // The banner sits above whatever the list area shows, the empty states included.
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            if (useSoon != null && onOpenUseSoon != null) {
                UseSoonBanner(useSoon, onOpenUseSoon, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
            }
            KitchenContent(state, onToggleExpanded, onOpenItem, onBulkAdd, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

/** The list, or loading, or why it is empty. */
@Composable
private fun KitchenContent(
    state: KitchenUiState,
    onToggleExpanded: (String) -> Unit,
    onOpenItem: (Long) -> Unit,
    onBulkAdd: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    // A new search, sort or tab starts at the top; coming back from an item keeps the position.
    val arrangement = "${state.selected}|${state.sort}|${state.query}"
    var shownArrangement by rememberSaveable { mutableStateOf(arrangement) }
    LaunchedEffect(arrangement, state.isLoaded) {
        if (state.isLoaded && arrangement != shownArrangement) {
            shownArrangement = arrangement
            listState.scrollToItem(0)
        }
    }
    when {
        !state.isLoaded -> Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        state.sections.isEmpty() && state.query.isNotEmpty() -> NoMatches(state.query, state.selected, modifier)
        state.sections.isEmpty() -> EmptyKitchen(state.selected, onBulkAdd, modifier)
        else -> LazyColumn(
            modifier = modifier,
            state = listState,
            // Bottom padding keeps the last row clear of the FAB.
            contentPadding = PaddingValues(top = 8.dp, bottom = 88.dp),
        ) {
            state.sections.forEach { section ->
                section.header?.let { sectionHeader(section.key, it) }
                section.rows.forEach { row -> kitchenRow(row, onToggleExpanded, onOpenItem) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KitchenTopBar(
    searching: Boolean,
    query: String,
    sort: KitchenSort,
    onQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSortChange: (KitchenSort) -> Unit,
    onBulkAdd: (() -> Unit)?,
) {
    if (searching) {
        TopAppBar(
            navigationIcon = {
                IconButton(onClick = onCloseSearch) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.kitchen_action_close_search),
                    )
                }
            },
            title = { SearchField(query, onQueryChange) },
            actions = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.action_clear_search),
                        )
                    }
                }
                SortAction(sort, onSortChange)
            },
        )
    } else {
        TopAppBar(
            title = {
                Text(stringResource(R.string.tab_kitchen), modifier = Modifier.semantics { heading() })
            },
            actions = {
                if (onBulkAdd != null) {
                    IconButton(onClick = onBulkAdd) {
                        Icon(
                            painter = painterResource(R.drawable.ic_playlist_add),
                            contentDescription = stringResource(R.string.kitchen_action_bulk_add),
                        )
                    }
                }
                IconButton(onClick = onOpenSearch) {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = stringResource(R.string.kitchen_action_search),
                    )
                }
                SortAction(sort, onSortChange)
            },
        )
    }
}

/** The search text in the top bar; focused with the keyboard up when it appears. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    // Results update as you type, so the Search key only needs to put the keyboard away.
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        placeholder = { Text(stringResource(R.string.kitchen_search_hint)) },
        singleLine = true,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
    )
}

/** The sort button and its menu; the current order is checked. */
@Composable
private fun SortAction(sort: KitchenSort, onSortChange: (KitchenSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_sort), contentDescription = stringResource(R.string.kitchen_action_sort))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            KitchenSort.entries.forEach { option ->
                val selected = option == sort
                DropdownMenuItem(
                    text = { Text(stringResource(option.label)) },
                    onClick = {
                        open = false
                        onSortChange(option)
                    },
                    trailingIcon = if (selected) {
                        @Composable { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
                    } else {
                        null
                    },
                    modifier = Modifier.semantics { this.selected = selected },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.sectionHeader(key: String, header: SectionHeader) {
    stickyHeader(key = key, contentType = "header") {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = when (header) {
                    is SectionHeader.Category -> header.name
                    SectionHeader.Leftovers -> stringResource(R.string.kitchen_section_leftovers)
                    SectionHeader.MadeAhead -> stringResource(R.string.kitchen_section_made_ahead)
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .semantics { heading() },
            )
        }
    }
}

private fun LazyListScope.kitchenRow(row: KitchenRow, onToggleExpanded: (String) -> Unit, onOpenItem: (Long) -> Unit) {
    item(key = row.key, contentType = row::class) {
        when (row) {
            is KitchenRow.Ingredient -> IngredientRow(
                row = row,
                onToggle = { onToggleExpanded(row.key) },
                onOpen = { row.itemId?.let(onOpenItem) },
            )
            is KitchenRow.Leftover -> LeftoverRow(row, onOpen = { onOpenItem(row.itemId) })
            is KitchenRow.Prepared -> PreparedRow(row, onOpen = { onOpenItem(row.itemId) })
        }
    }
    if (row is KitchenRow.Ingredient && row.expanded) {
        items(row.batches, key = { "${row.key}-batch-${it.itemId}" }) { batch ->
            BatchItem(batch, onOpen = { onOpenItem(batch.itemId) })
        }
    }
}

@Composable
private fun IngredientRow(row: KitchenRow.Ingredient, onToggle: () -> Unit, onOpen: () -> Unit) {
    val quantity = quantityText(row.quantity)
    val rest = buildList {
        if (row.alwaysOnHand) add(stringResource(R.string.kitchen_always_on_hand))
        if (row.opened) add(stringResource(R.string.kitchen_batch_opened))
        if (row.expandable) add(pluralStringResource(R.plurals.kitchen_batches, row.batches.size, row.batches.size))
        row.location?.let { add(locationLabel(it)) }
    }
    val toggleLabel = stringResource(if (row.expanded) R.string.kitchen_hide_batches else R.string.kitchen_show_batches)
    ListItem(
        modifier = when {
            row.expandable -> Modifier.clickable(onClickLabel = toggleLabel, onClick = onToggle)
            row.itemId != null -> Modifier.clickable(onClick = onOpen)
            else -> Modifier
        },
        headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (row.lowOnStock) {
                    LowOnStockDetails(quantity, rest.joinToString(" · "), row.useBy)
                } else {
                    Details((listOf(quantity) + rest).joinToString(" · "), row.useBy)
                }
                row.reserved?.let { ReservedLine(it) }
            }
        },
        trailingContent = if (row.expandable) {
            @Composable {
                Icon(
                    painter = painterResource(if (row.expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                    contentDescription = toggleLabel,
                )
            }
        } else {
            null
        },
    )
}

@Composable
private fun LeftoverRow(row: KitchenRow.Leftover, onOpen: () -> Unit) {
    val portions = stringResource(
        if (row.singlePortion) R.string.kitchen_portion_one else R.string.kitchen_portions,
        row.portions,
    )
    val details = listOfNotNull(portions, row.location?.let { locationLabel(it) })
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen),
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Badge(
                    text = stringResource(R.string.kitchen_leftovers_badge),
                    container = MaterialTheme.colorScheme.tertiaryContainer,
                    content = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        },
        supportingContent = { Details(details.joinToString(" · "), row.useBy) },
    )
}

@Composable
private fun PreparedRow(row: KitchenRow.Prepared, onOpen: () -> Unit) {
    val details = listOfNotNull(stringResource(row.level.label), row.location?.let { locationLabel(it) })
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen),
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                MadeAheadBadge()
            }
        },
        supportingContent = { Details(details.joinToString(" · "), row.useBy) },
    )
}

/** Marks a prepared item (a rub or marinade made ahead), coloured apart from the Leftovers badge. */
@Composable
internal fun MadeAheadBadge(modifier: Modifier = Modifier) {
    Badge(
        text = stringResource(R.string.kitchen_made_ahead_badge),
        container = MaterialTheme.colorScheme.secondaryContainer,
        content = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier,
    )
}

@Composable
private fun BatchItem(batch: BatchRow, onOpen: () -> Unit) {
    val text = listOfNotNull(
        quantityText(batch.quantity),
        if (batch.opened) stringResource(R.string.kitchen_batch_opened) else null,
    ).joinToString(" · ")
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen).padding(start = 24.dp),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        headlineContent = { Text(text, style = MaterialTheme.typography.bodyMedium) },
        supportingContent = if (batch.useBy == null && batch.reserved == null) {
            null
        } else {
            @Composable {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    batch.useBy?.let { UseByLine(it) }
                    batch.reserved?.let { ReservedLine(it) }
                }
            }
        },
    )
}

/** What planned meals hold (#40): "300 g reserved for Thu", or "450 g reserved for 2 meals". Plain, not a warning. */
@Composable
internal fun ReservedLine(reserved: ReservedSummary, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    val text = when (reserved) {
        is ReservedSummary.OneMeal ->
            stringResource(R.string.recipe_status_reserved, reserved.amount, shortDayText(reserved.date, reserved.today))
        is ReservedSummary.SeveralMeals ->
            pluralStringResource(R.plurals.kitchen_reserved_meals, reserved.meals, reserved.amount, reserved.meals)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
            painterResource(R.drawable.ic_calendar_month),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Text(text, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The amount or level line, and the use-by under it. */
@Composable
private fun Details(text: String, useBy: UseByDisplay?) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        useBy?.let { UseByLine(it) }
    }
}

/**
 * The details line of a keep-stocked ingredient below its minimum: the amount, then a filled "Low"
 * pill, then the rest. A Level item's Low is the amount itself, plain text with no pill.
 */
@Composable
private fun LowOnStockDetails(quantity: String, rest: String, useBy: UseByDisplay?) {
    val description = stringResource(R.string.kitchen_low_on_stock_description)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(quantity, maxLines = 1)
            Badge(
                text = stringResource(R.string.kitchen_low_on_stock),
                container = MaterialTheme.extendedColors.warning.colorContainer,
                content = MaterialTheme.extendedColors.warning.onColorContainer,
                modifier = Modifier.clearAndSetSemantics { contentDescription = description },
            )
            if (rest.isNotEmpty()) {
                Text("· $rest", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
        }
        useBy?.let { UseByLine(it) }
    }
}

/** The relative use-by, coloured by status; use soon and expired also get an icon so colour isn't the only cue. */
@Composable
internal fun UseByLine(useBy: UseByDisplay, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    val (color, icon) = when (useBy.status) {
        UseByStatus.FINE -> MaterialTheme.colorScheme.onSurfaceVariant to null
        UseByStatus.USE_SOON -> MaterialTheme.extendedColors.warning.color to
            (R.drawable.ic_schedule to R.string.kitchen_use_soon)
        UseByStatus.EXPIRED -> MaterialTheme.colorScheme.error to (R.drawable.ic_error to R.string.kitchen_expired)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        icon?.let { (drawable, description) -> StatusIcon(drawable, description, color) }
        Text(useByText(useBy.label), color = color, style = style)
    }
}

@Composable
private fun StatusIcon(drawable: Int, @StringRes description: Int, tint: Color) {
    Icon(
        painter = painterResource(drawable),
        contentDescription = stringResource(description),
        tint = tint,
        modifier = Modifier.size(16.dp),
    )
}

@Composable
private fun quantityText(quantity: Quantity): String = when (quantity) {
    is Quantity.Amount -> quantity.text
    is Quantity.AtLevel -> stringResource(quantity.level.label)
}

/**
 * "Use by today", "Use by Thu · 2 days", "Use by 14 Dec · 9 days", "Use by 2 Dec 2027 · 360 days",
 * "Expired 3 days ago".
 */
@Composable
internal fun useByText(label: UseByLabel): String {
    val locale = LocalConfiguration.current.locales[0]
    return when (label.kind) {
        UseByLabel.Kind.TODAY -> stringResource(R.string.kitchen_use_by_today)
        UseByLabel.Kind.TOMORROW -> stringResource(R.string.kitchen_use_by_tomorrow)
        UseByLabel.Kind.WEEKDAY ->
            stringResource(R.string.kitchen_use_by_days, label.date.format(DateTimeFormatter.ofPattern("EEE", locale)), label.days)
        UseByLabel.Kind.DATE ->
            stringResource(R.string.kitchen_use_by_days, useByDateText(label.date, label.showYear, locale), label.days)
        UseByLabel.Kind.EXPIRED_YESTERDAY -> stringResource(R.string.kitchen_expired_yesterday)
        UseByLabel.Kind.EXPIRED_DAYS_AGO -> pluralStringResource(R.plurals.kitchen_expired_days_ago, label.days, label.days)
    }
}

/**
 * A use-by date as day and month in [locale] ("2 Dec", or "Wed 2 Dec" [withWeekday]), with the year
 * when [withYear] ("2 Dec 2027"), so a date in another year doesn't read like one this year.
 */
internal fun useByDateText(date: LocalDate, withYear: Boolean, locale: Locale, withWeekday: Boolean = false): String {
    val pattern = buildString {
        if (withWeekday) append("EEE ")
        append("d MMM")
        if (withYear) append(" yyyy")
    }
    return date.format(DateTimeFormatter.ofPattern(pattern, locale))
}

@Composable
private fun EmptyKitchen(tab: KitchenTab, onBulkAdd: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_kitchen),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = stringResource(tab.emptyTitle),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.kitchen_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (onBulkAdd != null) {
            FilledTonalButton(onClick = onBulkAdd) {
                Icon(
                    painter = painterResource(R.drawable.ic_playlist_add),
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.kitchen_action_bulk_add))
            }
        }
    }
}

@Composable
private fun NoMatches(query: String, tab: KitchenTab, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_search),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = stringResource(R.string.kitchen_no_matches_title, query),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(if (tab == KitchenTab.ALL) R.string.kitchen_no_matches_body_all else R.string.kitchen_no_matches_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@get:StringRes
internal val KitchenSort.label: Int
    get() = when (this) {
        KitchenSort.CATEGORY -> R.string.kitchen_sort_category
        KitchenSort.USE_BY -> R.string.kitchen_sort_use_by
    }

@get:StringRes
internal val KitchenTab.emptyTitle: Int
    get() = when (this) {
        KitchenTab.PANTRY -> R.string.kitchen_empty_pantry_title
        KitchenTab.FRIDGE -> R.string.kitchen_empty_fridge_title
        KitchenTab.FREEZER -> R.string.kitchen_empty_freezer_title
        KitchenTab.ALL -> R.string.kitchen_empty_all_title
    }

private val previewToday = LocalDate.of(2026, 12, 7)

private fun previewUseBy(daysLeft: Long, window: Int = 2): UseByDisplay {
    val date = previewToday.plusDays(daysLeft)
    return UseByDisplay(UseByStatus.of(date, previewToday, window), UseByLabel.of(date, previewToday)!!)
}

private val previewChicken = KitchenRow.Ingredient(
    key = "ingredient-1-FRIDGE",
    name = "Chicken thigh",
    location = Location.FRIDGE,
    quantity = Quantity.Amount("1.2 kg"),
    useBy = previewUseBy(-1),
    batches = listOf(
        BatchRow(10, Quantity.Amount("400 g"), previewUseBy(-1), opened = true),
        BatchRow(11, Quantity.Amount("800 g"), previewUseBy(1), opened = false),
    ),
    expanded = true,
)

private val previewEggs = KitchenRow.Ingredient(
    key = "ingredient-2-PANTRY",
    name = "Eggs",
    location = Location.PANTRY,
    quantity = Quantity.Amount("6 egg"),
    useBy = previewUseBy(9),
    batches = emptyList(),
    expanded = false,
    lowOnStock = true,
)

private val previewLeftover = KitchenRow.Leftover(
    key = "leftover-3",
    name = "Garlic chicken thighs with lemon",
    location = Location.FRIDGE,
    portions = "2",
    useBy = previewUseBy(2),
    itemId = 3,
)

private val previewRub = KitchenRow.Prepared(
    key = "prepared-6",
    name = "Smoky paprika rub",
    location = Location.PANTRY,
    level = Level.FULL,
    useBy = previewUseBy(170),
    itemId = 6,
)

private val previewOil = KitchenRow.Ingredient(
    key = "ingredient-4-PANTRY",
    name = "Olive oil",
    location = Location.PANTRY,
    quantity = Quantity.AtLevel(Level.LOW),
    useBy = previewUseBy(4),
    batches = emptyList(),
    expanded = false,
    itemId = 4,
    opened = true,
)

private val previewSalt = KitchenRow.Ingredient(
    key = "ingredient-5-PANTRY",
    name = "Salt",
    location = Location.PANTRY,
    quantity = Quantity.AtLevel(Level.OUT),
    useBy = null,
    batches = emptyList(),
    expanded = false,
)

private val previewSections = listOf(
    KitchenSection("section-leftovers", SectionHeader.Leftovers, listOf(previewLeftover)),
    KitchenSection("section-made-ahead", SectionHeader.MadeAhead, listOf(previewRub)),
    KitchenSection("section-category-1", SectionHeader.Category("Meat & fish"), listOf(previewChicken)),
    KitchenSection("section-category-2", SectionHeader.Category("Dairy & eggs"), listOf(previewEggs)),
    KitchenSection("section-category-3", SectionHeader.Category("Oils, spices & condiments"), listOf(previewOil, previewSalt)),
)

@PreviewLightDark
@Composable
private fun KitchenScreenPreview() {
    SousTheme {
        KitchenScreen(
            KitchenUiState(isLoaded = true, sections = previewSections, useSoon = UseSoonCount(3, 1)),
            {},
            {},
            onAddItem = {},
            onOpenItem = {},
            onOpenUseSoon = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun KitchenScreenUseByPreview() {
    SousTheme {
        KitchenScreen(
            KitchenUiState(
                isLoaded = true,
                sort = KitchenSort.USE_BY,
                sections = listOf(
                    KitchenSection("section-all", null, listOf(previewChicken, previewLeftover, previewOil, previewEggs, previewRub, previewSalt)),
                ),
            ),
            {},
            {},
            onAddItem = {},
            onOpenItem = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun KitchenScreenSearchPreview() {
    SousTheme {
        KitchenScreen(
            KitchenUiState(
                isLoaded = true,
                searching = true,
                query = "chi",
                sections = listOf(
                    KitchenSection("section-leftovers", SectionHeader.Leftovers, listOf(previewLeftover)),
                    KitchenSection("section-category-1", SectionHeader.Category("Meat & fish"), listOf(previewChicken)),
                ),
            ),
            {},
            {},
            onAddItem = {},
            onOpenItem = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun KitchenScreenNoMatchesPreview() {
    SousTheme {
        KitchenScreen(
            KitchenUiState(isLoaded = true, selected = KitchenTab.FRIDGE, searching = true, query = "saffron"),
            {},
            {},
            onAddItem = {},
            onOpenItem = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun KitchenScreenEmptyPreview() {
    SousTheme {
        KitchenScreen(KitchenUiState(isLoaded = true, selected = KitchenTab.FREEZER), {}, {}, onAddItem = null, onOpenItem = {}, onBulkAdd = {})
    }
}
