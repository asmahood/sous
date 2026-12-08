package com.asmahood.sous.ui.recipes

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.today.formatDuration
import kotlinx.coroutines.launch

/** The top bar's sort button: a menu of the sorts with a check on [current]. */
@Composable
internal fun SortMenuButton(current: RecipeSort, onSortChange: (RecipeSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                painter = painterResource(R.drawable.ic_sort),
                contentDescription = stringResource(R.string.action_sort, stringResource(current.label)),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            RecipeSort.entries.forEach { sort ->
                DropdownMenuItem(
                    text = { Text(stringResource(sort.label)) },
                    trailingIcon = {
                        if (sort == current) Icon(painterResource(R.drawable.ic_check), contentDescription = null)
                    },
                    onClick = {
                        open = false
                        onSortChange(sort)
                    },
                )
            }
        }
    }
}

/**
 * The filter chips under the search box, one per field on offer, each showing its choice and
 * opening that field's sheet. While any filter is set, "Clear all" leads the row, then the set
 * fields; the row scrolls back to the start when the filters change, so what's set is in view.
 */
@Composable
internal fun FilterChipRow(
    filters: RecipeFilters,
    options: RecipeFilterOptions,
    onOpenField: (FilterField) -> Unit,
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
        // Stable sort: set fields first, each group in field order.
        FilterField.entries.filter(options::offers).sortedBy { !filters.isSet(it) }.forEach { field ->
            val selected = filters.isSet(field)
            FilterChip(
                selected = selected,
                onClick = { onOpenField(field) },
                label = { Text(fieldChipLabel(field, filters, options)) },
                trailingIcon = {
                    Icon(
                        painterResource(R.drawable.ic_expand_more),
                        contentDescription = null,
                        Modifier.size(FilterChipDefaults.IconSize),
                    )
                },
                modifier = Modifier.testTag(filterChipTag(field)),
            )
        }
    }
}

internal fun filterChipTag(field: FilterField) = "filter_chip_${field.name}"

/** The field's name, or its choice: "Italian", "Italian +1", "Up to 30 min". */
@Composable
private fun fieldChipLabel(field: FilterField, filters: RecipeFilters, options: RecipeFilterOptions): String {
    val names = choiceItems(field, filters, options, onFiltersChange = {}).filter { it.selected && it.value != null }
    return when (names.size) {
        0 -> stringResource(field.label)
        1 -> names.single().chipLabel
        else -> stringResource(R.string.recipes_filter_more, names.first().chipLabel, names.size - 1)
    }
}

/** One field's choices in a bottom sheet; changes apply as they're tapped. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FilterSheet(
    field: FilterField,
    filters: RecipeFilters,
    options: RecipeFilterOptions,
    resultCount: Int,
    onFiltersChange: (RecipeFilters) -> Unit,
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
                    text = pluralStringResource(R.plurals.recipes_filter_count, resultCount, resultCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                choiceItems(field, filters, options, onFiltersChange).forEach { item ->
                    FilterChip(
                        selected = item.selected,
                        onClick = item.onClick,
                        label = { Text(item.label) },
                        leadingIcon = if (item.selected) {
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

/** A choice in a field's sheet; [value] is null for Max time's "Any". */
private class ChoiceItem(
    val value: Any?,
    val label: String,
    val selected: Boolean,
    val onClick: () -> Unit,
    /** How the field's chip shows it when chosen. */
    val chipLabel: String = label,
)

@Composable
private fun choiceItems(
    field: FilterField,
    filters: RecipeFilters,
    options: RecipeFilterOptions,
    onFiltersChange: (RecipeFilters) -> Unit,
): List<ChoiceItem> = when (field) {
    FilterField.TYPE -> options.types.map { type ->
        ChoiceItem(type, stringResource(type.label), type in filters.types, { onFiltersChange(filters.toggleType(type)) })
    }
    FilterField.CUISINE -> options.cuisines.map { cuisine ->
        ChoiceItem(cuisine.id, cuisine.name, cuisine.id in filters.cuisineIds, {
            onFiltersChange(filters.toggleCuisine(cuisine.id))
        })
    }
    FilterField.PROTEIN -> options.proteins.map { protein ->
        ChoiceItem(protein, stringResource(proteinLabel(protein)), protein in filters.proteins, {
            onFiltersChange(filters.toggleProtein(protein))
        })
    }
    FilterField.TAG -> options.tags.map { tag ->
        ChoiceItem(tag.id, tag.name, tag.id in filters.tagIds, { onFiltersChange(filters.toggleTag(tag.id)) })
    }
    FilterField.MAX_TIME -> listOf(
        ChoiceItem(null, stringResource(R.string.recipes_filter_any_time), filters.maxMinutes == null, {
            onFiltersChange(filters.copy(maxMinutes = null))
        }),
    ) + options.maxMinutes.map { minutes ->
        val duration = formatDuration(minutes)
        ChoiceItem(
            value = minutes,
            label = duration,
            selected = filters.maxMinutes == minutes,
            onClick = { onFiltersChange(filters.copy(maxMinutes = minutes.takeUnless { it == filters.maxMinutes })) },
            chipLabel = stringResource(R.string.recipes_filter_up_to, duration),
        )
    }
}

@get:StringRes
internal val RecipeSort.label: Int
    get() = when (this) {
        RecipeSort.NAME -> R.string.recipes_sort_name
        RecipeSort.READINESS -> R.string.recipes_sort_readiness
        RecipeSort.RATING -> R.string.recipes_sort_rating
        RecipeSort.TOTAL_TIME -> R.string.recipes_sort_total_time
        RecipeSort.RECENTLY_COOKED -> R.string.recipes_sort_recently_cooked
        RecipeSort.LEAST_RECENTLY_COOKED -> R.string.recipes_sort_least_recently_cooked
    }

@get:StringRes
internal val FilterField.label: Int
    get() = when (this) {
        FilterField.TYPE -> R.string.recipes_filter_type
        FilterField.CUISINE -> R.string.recipes_filter_cuisine
        FilterField.PROTEIN -> R.string.recipes_filter_protein
        FilterField.TAG -> R.string.recipes_filter_tag
        FilterField.MAX_TIME -> R.string.recipes_filter_max_time
    }

private val previewOptions = RecipeFilterOptions(
    cuisines = listOf(NamedOption(1, "Italian"), NamedOption(2, "Mediterranean"), NamedOption(3, "Thai")),
    proteins = listOf(Protein.CHICKEN, Protein.FISH, Protein.LEGUMES),
    tags = listOf(NamedOption(10, "Weeknight")),
)

@PreviewLightDark
@Composable
private fun FilterChipRowPreview() {
    SousTheme {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChipRow(RecipeFilters(), previewOptions, {}, {})
            FilterChipRow(
                RecipeFilters(types = setOf(RecipeType.MAIN), cuisineIds = setOf(1, 2), maxMinutes = 30),
                previewOptions,
                {},
                {},
            )
        }
    }
}
