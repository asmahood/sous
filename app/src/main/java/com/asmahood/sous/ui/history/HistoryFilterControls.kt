package com.asmahood.sous.ui.history

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.ui.recipes.proteinLabel
import kotlinx.coroutines.launch

/**
 * History's filter chips, in the Recipes tab's look: Clear all while any is set, then one chip per
 * field on offer, set fields first. Tapping a chip opens its sheet.
 */
@Composable
internal fun HistoryFilterChipRow(
    filters: HistoryFilters,
    options: HistoryFilterOptions,
    onOpenField: (HistoryFilterField) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(filters) { scrollState.animateScrollTo(0) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (filters.isActive) {
            AssistChip(
                onClick = onClearAll,
                label = { Text(stringResource(R.string.recipes_filter_clear_all)) },
                leadingIcon = {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = null, Modifier.size(18.dp))
                },
            )
        }
        HistoryFilterField.entries.filter(options::offers).sortedBy { !filters.isSet(it) }.forEach { field ->
            FilterChip(
                selected = filters.isSet(field),
                onClick = { onOpenField(field) },
                label = { Text(chipLabel(field, filters, options)) },
                trailingIcon = {
                    Icon(
                        painterResource(R.drawable.ic_expand_more),
                        contentDescription = null,
                        Modifier.size(FilterChipDefaults.IconSize),
                    )
                },
                modifier = Modifier.testTag(historyFilterChipTag(field)),
            )
        }
    }
}

internal fun historyFilterChipTag(field: HistoryFilterField) = "history_filter_chip_${field.name}"

/** The field's name, or its choice: "Chili", "Chili +1". */
@Composable
private fun chipLabel(field: HistoryFilterField, filters: HistoryFilters, options: HistoryFilterOptions): String {
    val names = choices(field, filters, options, onFiltersChange = {}).filter { it.selected }
    return when (names.size) {
        0 -> stringResource(field.label)
        1 -> names.single().label
        else -> stringResource(R.string.recipes_filter_more, names.first().label, names.size - 1)
    }
}

/** One field's choices in a bottom sheet; changes apply as they're tapped. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun HistoryFilterSheet(
    field: HistoryFilterField,
    filters: HistoryFilters,
    options: HistoryFilterOptions,
    resultCount: Int,
    onFiltersChange: (HistoryFilters) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(field.label),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                Text(
                    text = pluralStringResource(R.plurals.history_filter_count, resultCount, resultCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                choices(field, filters, options, onFiltersChange).forEach { choice ->
                    FilterChip(
                        selected = choice.selected,
                        onClick = choice.onClick,
                        label = { Text(choice.label) },
                        leadingIcon = if (choice.selected) {
                            {
                                Icon(
                                    painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    Modifier.size(FilterChipDefaults.IconSize),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = { onFiltersChange(filters.cleared(field)) }, enabled = filters.isSet(field)) {
                    Text(stringResource(R.string.recipes_filter_clear))
                }
                Button(onClick = close) { Text(stringResource(R.string.action_done)) }
            }
        }
    }
}

private class Choice(val label: String, val selected: Boolean, val onClick: () -> Unit)

@Composable
private fun choices(
    field: HistoryFilterField,
    filters: HistoryFilters,
    options: HistoryFilterOptions,
    onFiltersChange: (HistoryFilters) -> Unit,
): List<Choice> = when (field) {
    HistoryFilterField.RECIPE -> options.recipes.map { recipe ->
        Choice(recipe.name, recipe.id in filters.recipeIds) { onFiltersChange(filters.toggleRecipe(recipe.id)) }
    }
    HistoryFilterField.CUISINE -> options.cuisines.map { cuisine ->
        Choice(cuisine.name, cuisine.id in filters.cuisineIds) { onFiltersChange(filters.toggleCuisine(cuisine.id)) }
    }
    HistoryFilterField.PROTEIN -> options.proteins.map { protein ->
        Choice(stringResource(proteinLabel(protein)), protein in filters.proteins) {
            onFiltersChange(filters.toggleProtein(protein))
        }
    }
}

@get:StringRes
internal val HistoryFilterField.label: Int
    get() = when (this) {
        HistoryFilterField.RECIPE -> R.string.history_filter_recipe
        HistoryFilterField.CUISINE -> R.string.recipes_filter_cuisine
        HistoryFilterField.PROTEIN -> R.string.recipes_filter_protein
    }
