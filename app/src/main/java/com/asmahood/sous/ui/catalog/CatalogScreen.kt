package com.asmahood.sous.ui.catalog

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.components.SourceBadgeLabel
import com.asmahood.sous.ui.ingredient.AddAsNewIngredientRow
import com.asmahood.sous.ui.ingredient.addAsNewIngredientItem
import com.asmahood.sous.ui.theme.SousTheme

/**
 * Ingredient catalog (full-screen route): browse by category, search names and aliases, and
 * narrow either to ingredients with no nutrition data.
 */
@Composable
fun CatalogScreen(
    onBack: () -> Unit,
    onOpenIngredient: (Long) -> Unit,
    onNewIngredient: () -> Unit,
    onAddNewIngredient: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CatalogViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CatalogScreen(
        state = state,
        query = viewModel.query,
        onQueryChange = viewModel::onQueryChange,
        onCategorySelected = viewModel::onCategorySelected,
        onNoNutritionFilterToggled = viewModel::onNoNutritionFilterToggled,
        onBack = onBack,
        onOpenIngredient = onOpenIngredient,
        onNewIngredient = onNewIngredient,
        onAddNewIngredient = onAddNewIngredient,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CatalogScreen(
    state: CatalogUiState,
    query: String,
    onQueryChange: (String) -> Unit,
    onCategorySelected: (Long?) -> Unit,
    onNoNutritionFilterToggled: () -> Unit,
    onBack: () -> Unit,
    onOpenIngredient: (Long) -> Unit,
    onNewIngredient: () -> Unit,
    /** Opens New ingredient with the searched text, from the picker's add-as-new row. */
    onAddNewIngredient: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.title_catalog), modifier = Modifier.semantics { heading() })
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewIngredient,
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.action_new_ingredient)) },
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            SearchField(query = query, onQueryChange = onQueryChange)
            FilterChips(
                categories = state.categories,
                selectedCategoryId = state.selectedCategoryId,
                noNutritionOnly = state.noNutritionOnly,
                onCategorySelected = onCategorySelected,
                onNoNutritionFilterToggled = onNoNutritionFilterToggled,
            )
            when {
                !state.isLoaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> CatalogList(
                    content = state.content,
                    selectedCategoryName = state.categories.find { it.id == state.selectedCategoryId }?.name,
                    noNutritionOnly = state.noNutritionOnly,
                    onOpenIngredient = onOpenIngredient,
                    onAddNewIngredient = onAddNewIngredient,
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
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            imeAction = ImeAction.Search,
        ),
        keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
    )
}

/** The No nutrition data toggle, set apart by a divider, then All and one chip per category. */
@Composable
private fun FilterChips(
    categories: List<CategoryFilter>,
    selectedCategoryId: Long?,
    noNutritionOnly: Boolean,
    onCategorySelected: (Long?) -> Unit,
    onNoNutritionFilterToggled: () -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "no-nutrition") {
            FilterChip(
                selected = noNutritionOnly,
                onClick = onNoNutritionFilterToggled,
                label = { Text(stringResource(R.string.catalog_filter_no_nutrition)) },
                leadingIcon = if (noNutritionOnly) {
                    { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
                } else {
                    null
                },
            )
        }
        item(key = "divider") {
            VerticalDivider(modifier = Modifier.height(24.dp))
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
private fun CatalogList(
    content: CatalogContent,
    /** The filter chip's category name; null when All is selected. */
    selectedCategoryName: String?,
    noNutritionOnly: Boolean,
    onOpenIngredient: (Long) -> Unit,
    onAddNewIngredient: (String) -> Unit,
) {
    val isEmpty = when (content) {
        is CatalogContent.Browse -> content.sections.isEmpty()
        is CatalogContent.Results -> content.rows.isEmpty()
    }
    if (isEmpty) {
        val message = when (content) {
            // An empty catalog with All selected: the seed hasn't been imported yet, or failed to.
            is CatalogContent.Browse -> when {
                noNutritionOnly && selectedCategoryName == null -> stringResource(R.string.catalog_empty_no_nutrition)
                noNutritionOnly -> stringResource(R.string.catalog_empty_category_no_nutrition)
                selectedCategoryName == null -> stringResource(R.string.catalog_empty)
                else -> stringResource(R.string.catalog_empty_category)
            }
            is CatalogContent.Results -> when {
                selectedCategoryName == null -> if (noNutritionOnly) {
                    stringResource(R.string.catalog_no_results_no_nutrition, content.query)
                } else {
                    stringResource(R.string.catalog_no_results, content.query)
                }
                noNutritionOnly ->
                    stringResource(R.string.catalog_no_results_in_category_no_nutrition, content.query, selectedCategoryName)
                else -> stringResource(R.string.catalog_no_results_in_category, content.query, selectedCategoryName)
            }
        }
        Column(Modifier.fillMaxSize()) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
            if (content is CatalogContent.Results && content.offerNewIngredient) {
                AddAsNewIngredientRow(query = content.query, onClick = { onAddNewIngredient(content.query) })
            }
        }
        return
    }
    // Bottom padding keeps the last row clear of the FAB.
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 88.dp),
    ) {
        when (content) {
            is CatalogContent.Browse -> content.sections.forEach { section ->
                sectionHeader(section)
                items(section.rows, key = { it.id }) { row ->
                    IngredientRow(row, onClick = { onOpenIngredient(row.id) })
                }
            }
            is CatalogContent.Results -> {
                items(content.rows, key = { it.id }) { row ->
                    IngredientRow(row, onClick = { onOpenIngredient(row.id) })
                }
                if (content.offerNewIngredient) addAsNewIngredientItem(content.query, onAddNewIngredient)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.sectionHeader(section: CatalogSection) {
    stickyHeader(key = "category-${section.categoryId}", contentType = "header") {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column {
                HorizontalDivider()
                Text(
                    text = section.categoryName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .semantics { heading() },
                )
            }
        }
    }
}

@Composable
private fun IngredientRow(row: CatalogRow, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                if (row.aliases.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.catalog_also_known_as, row.aliases.joinToString(", ")),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(trackingText(row))
            }
        },
        trailingContent = { SourceBadgeLabel(row.badge) },
    )
}

@Composable
private fun trackingText(row: CatalogRow): String {
    val mode = when (row.trackingMode) {
        TrackingMode.EXACT -> stringResource(R.string.catalog_tracking_exact)
        TrackingMode.LEVEL -> stringResource(R.string.catalog_tracking_level)
        TrackingMode.ALWAYS_ON_HAND -> stringResource(R.string.catalog_tracking_always_on_hand)
    }
    val unit = when (row.baseUnit) {
        BaseUnit.GRAM -> stringResource(R.string.catalog_unit_gram)
        BaseUnit.MILLILITRE -> stringResource(R.string.catalog_unit_millilitre)
        BaseUnit.EACH -> row.eachUnitName ?: stringResource(R.string.catalog_unit_each)
    }
    return stringResource(R.string.catalog_tracking_and_unit, mode, unit)
}

// ---- Previews ----------------------------------------------------------------------------

private val previewRows = listOf(
    CatalogRow(1, "Cilantro", listOf("chinese parsley", "coriander"), TrackingMode.EXACT, BaseUnit.GRAM, null, SourceBadge.FOODKEEPER),
    CatalogRow(2, "Garlic", listOf("garlic bulb"), TrackingMode.EXACT, BaseUnit.EACH, "bulb", SourceBadge.HEALTH_CANADA),
    CatalogRow(3, "Dragon fruit", emptyList(), TrackingMode.EXACT, BaseUnit.EACH, null, SourceBadge.ESTIMATE),
    CatalogRow(4, "Grandma's chili crisp", emptyList(), TrackingMode.LEVEL, BaseUnit.MILLILITRE, null, SourceBadge.ADDED_BY_YOU),
)

private val previewState = CatalogUiState(
    isLoaded = true,
    categories = listOf(CategoryFilter(1, "Produce"), CategoryFilter(2, "Meat & Poultry"), CategoryFilter(7, "Oils & Condiments")),
    content = CatalogContent.Browse(
        listOf(
            CatalogSection(1, "Produce", previewRows.take(3)),
            CatalogSection(7, "Oils & Condiments", previewRows.drop(3)),
        ),
    ),
)

@PreviewLightDark
@Composable
private fun CatalogScreenPreview() {
    SousTheme {
        CatalogScreen(previewState, "", {}, {}, {}, {}, {}, {}, {})
    }
}

@PreviewLightDark
@Composable
private fun CatalogSearchPreview() {
    SousTheme {
        CatalogScreen(
            state = previewState.copy(content = CatalogContent.Results("cor", previewRows.take(1))),
            query = "cor",
            onQueryChange = {},
            onCategorySelected = {},
            onNoNutritionFilterToggled = {},
            onBack = {},
            onOpenIngredient = {},
            onNewIngredient = {},
            onAddNewIngredient = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun CatalogNoResultsPreview() {
    SousTheme {
        CatalogScreen(
            state = previewState.copy(content = CatalogContent.Results("xyz", emptyList())),
            query = "xyz",
            onQueryChange = {},
            onCategorySelected = {},
            onNoNutritionFilterToggled = {},
            onBack = {},
            onOpenIngredient = {},
            onNewIngredient = {},
            onAddNewIngredient = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun CatalogNoNutritionPreview() {
    SousTheme {
        CatalogScreen(
            state = previewState.copy(
                noNutritionOnly = true,
                content = CatalogContent.Browse(listOf(CatalogSection(1, "Produce", previewRows.drop(2).take(1)))),
            ),
            query = "",
            onQueryChange = {},
            onCategorySelected = {},
            onNoNutritionFilterToggled = {},
            onBack = {},
            onOpenIngredient = {},
            onNewIngredient = {},
            onAddNewIngredient = {},
        )
    }
}
