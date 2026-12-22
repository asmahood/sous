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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.nutrition.BadgeKind
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.ui.ingredient.IngredientPickerResults
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.nutrition.nutritionBadgeText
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
            if (field == FilterField.NUTRITION) {
                NutritionFilterChip(
                    filter = filters.nutrition,
                    onClick = { onOpenField(field) },
                    modifier = Modifier.testTag(filterChipTag(field)),
                )
                return@forEach
            }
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterSheet(
    field: FilterField,
    filters: RecipeFilters,
    options: RecipeFilterOptions,
    resultCount: Int,
    onFiltersChange: (RecipeFilters) -> Unit,
    onDismiss: () -> Unit,
) {
    FilterSheetFrame(
        title = stringResource(field.label),
        resultCount = resultCount,
        clearEnabled = filters.isSet(field),
        onClear = { onFiltersChange(filters.cleared(field)) },
        onDismiss = onDismiss,
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            choiceItems(field, filters, options, onFiltersChange).forEach { item ->
                CheckFilterChip(item.label, item.selected, item.onClick)
            }
        }
    }
}

/**
 * The Nutrition filter's chip (#68 AC1): "Nutrition" while unset, else its first pick ("High in
 * fibre", "No ⚠ sodium") and how many more. Takes only a [NutritionFilter] so any screen with
 * one can show it.
 */
@Composable
fun NutritionFilterChip(filter: NutritionFilter, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val picks = filter.picks
    val label = when (picks.size) {
        0 -> stringResource(R.string.recipes_filter_nutrition)
        1 -> nutritionPickText(picks.single())
        else -> stringResource(R.string.recipes_filter_more, nutritionPickText(picks.first()), picks.size - 1)
    }
    FilterChip(
        selected = filter.isSet,
        onClick = onClick,
        label = { Text(label) },
        trailingIcon = {
            Icon(
                painterResource(R.drawable.ic_expand_more),
                contentDescription = null,
                Modifier.size(FilterChipDefaults.IconSize),
            )
        },
        modifier = modifier,
    )
}

/**
 * The Nutrition filter's sheet (#68 AC1): High in fibre, iron, calcium or protein (any of them),
 * and cautions to leave out. Changes apply as they're tapped; [resultCount] is how many recipes
 * the filters leave. Takes only a [NutritionFilter] so any screen with one can show it.
 */
@Composable
fun NutritionFilterSheet(
    filter: NutritionFilter,
    resultCount: Int,
    onFilterChange: (NutritionFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    FilterSheetFrame(
        title = stringResource(R.string.recipes_filter_nutrition),
        resultCount = resultCount,
        clearEnabled = filter.isSet,
        onClear = { onFilterChange(NutritionFilter()) },
        onDismiss = onDismiss,
    ) {
        NutritionFilterChoices(filter, onFilterChange)
    }
}

/** The sheet's help line and its High in and Leave out groups. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NutritionFilterChoices(filter: NutritionFilter, onFilterChange: (NutritionFilter) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.recipes_nutrition_help),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        listOf(
            BadgeKind.HIGH_IN to R.string.recipes_nutrition_high_in,
            BadgeKind.CAUTION to R.string.recipes_nutrition_exclude,
        ).forEach { (kind, title) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    NutritionBadge.entries.filter { it.kind == kind }.forEach { badge ->
                        CheckFilterChip(
                            label = stringResource(badge.nutrientLabel),
                            selected = filter.isPicked(badge),
                            onClick = { onFilterChange(filter.toggle(badge)) },
                            modifier = Modifier.testTag(nutritionChoiceTag(badge)),
                        )
                    }
                }
            }
        }
    }
}

internal fun nutritionChoiceTag(badge: NutritionBadge) = "nutrition_choice_${badge.name}"

/** How a pick reads on the chip: "High in fibre", or "No ⚠ sodium" for a caution left out. */
@Composable
private fun nutritionPickText(badge: NutritionBadge): String = when (badge) {
    NutritionBadge.CAUTION_SODIUM -> stringResource(R.string.recipes_nutrition_no_sodium)
    NutritionBadge.CAUTION_SUGARS -> stringResource(R.string.recipes_nutrition_no_sugars)
    NutritionBadge.CAUTION_SAT_FAT -> stringResource(R.string.recipes_nutrition_no_sat_fat)
    else -> nutritionBadgeText(badge)
}

/** The badge's nutrient as the sheet lists it ("Fibre", "Saturated fat"). */
@get:StringRes
private val NutritionBadge.nutrientLabel: Int
    get() = when (this) {
        NutritionBadge.HIGH_FIBRE -> R.string.recipes_nutrition_fibre
        NutritionBadge.HIGH_IRON -> R.string.recipes_nutrition_iron
        NutritionBadge.HIGH_CALCIUM -> R.string.recipes_nutrition_calcium
        NutritionBadge.HIGH_PROTEIN -> R.string.recipes_nutrition_protein
        NutritionBadge.CAUTION_SODIUM -> R.string.recipes_nutrition_sodium
        NutritionBadge.CAUTION_SUGARS -> R.string.recipes_nutrition_sugars
        NutritionBadge.CAUTION_SAT_FAT -> R.string.recipes_nutrition_sat_fat
    }

/** A choice in a filter sheet, with a check while selected. */
@Composable
private fun CheckFilterChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) {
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
        modifier = modifier,
    )
}

/**
 * A filter sheet's frame: [title] with how many recipes the filters leave, the [content], then
 * Clear and Done.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheetFrame(
    title: String,
    resultCount: Int,
    clearEnabled: Boolean,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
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
            FilterSheetHeader(title, resultCount)
            content()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onClear, enabled = clearEnabled) {
                    Text(stringResource(R.string.recipes_filter_clear))
                }
                Button(onClick = close) { Text(stringResource(R.string.action_done)) }
            }
        }
    }
}

@Composable
private fun FilterSheetHeader(title: String, resultCount: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Text(
            text = pluralStringResource(R.plurals.recipes_filter_count, resultCount, resultCount),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The Ingredient field's sheet (#12 AC1, AC2): the picks as removable chips, and a catalog search
 * by name or alias whose matches say how many recipes use them; tapping one picks it (or unpicks
 * it) and clears the search for the next. Changes apply as they're made.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun IngredientFilterSheet(
    filters: RecipeFilters,
    options: RecipeFilterOptions,
    resultCount: Int,
    search: IngredientSearchState,
    onQueryChange: (String) -> Unit,
    onFiltersChange: (RecipeFilters) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }
    val keyboardController = LocalSoftwareKeyboardController.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilterSheetHeader(stringResource(R.string.recipes_filter_ingredient), resultCount)
            Text(
                text = stringResource(R.string.recipes_ingredient_help),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val picked = choiceItems(FilterField.INGREDIENT, filters, options, onFiltersChange)
            if (picked.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    picked.forEach { item ->
                        InputChip(
                            selected = true,
                            onClick = item.onClick,
                            label = { Text(item.label) },
                            trailingIcon = {
                                Icon(
                                    painterResource(R.drawable.ic_close),
                                    contentDescription = stringResource(R.string.recipes_ingredient_remove, item.label),
                                    Modifier.size(InputChipDefaults.IconSize),
                                )
                            },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = search.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth().testTag(INGREDIENT_SEARCH_TAG),
                placeholder = { Text(stringResource(R.string.recipes_ingredient_search_hint)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                trailingIcon = {
                    if (search.query.isNotEmpty()) {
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
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
            )
            if (search.query.isNotBlank()) {
                if (search.matches.isEmpty()) {
                    Text(
                        text = stringResource(R.string.recipes_ingredient_no_results, search.query.trim()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    IngredientPickerResults(
                        query = search.query,
                        results = search.matches.map { match ->
                            IngredientPickerRow(match.id, match.name, detail = match.recipeCount?.let { usageLabel(it) })
                        },
                        onPick = { id ->
                            onFiltersChange(filters.toggleIngredient(id))
                            onQueryChange("")
                        },
                        onAddNew = null,
                        selectedIds = filters.ingredientIds,
                        // Bounded so the buttons stay on screen above the keyboard.
                        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(
                    onClick = { onFiltersChange(filters.cleared(FilterField.INGREDIENT)) },
                    enabled = filters.isSet(FilterField.INGREDIENT),
                ) {
                    Text(stringResource(R.string.recipes_filter_clear))
                }
                Button(onClick = close) { Text(stringResource(R.string.action_done)) }
            }
        }
    }
}

internal const val INGREDIENT_SEARCH_TAG = "ingredient_filter_search"

/** "In 3 recipes", "In no recipes". */
@Composable
private fun usageLabel(count: Int): String =
    if (count == 0) {
        stringResource(R.string.recipes_ingredient_unused)
    } else {
        pluralStringResource(R.plurals.recipes_ingredient_usage, count, count)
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
    // Only the picks: the sheet searches the catalog for more (IngredientFilterSheet).
    FilterField.INGREDIENT -> filters.ingredientIds.mapNotNull { id ->
        options.ingredientNames?.get(id)?.let { name ->
            ChoiceItem(id, name, selected = true, { onFiltersChange(filters.toggleIngredient(id)) })
        }
    }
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
    // Its own chip and sheet (NutritionFilterChip, NutritionFilterSheet) list its choices.
    FilterField.NUTRITION -> emptyList()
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
        RecipeSort.PROTEIN -> R.string.recipes_sort_protein
    }

@get:StringRes
internal val FilterField.label: Int
    get() = when (this) {
        FilterField.INGREDIENT -> R.string.recipes_filter_ingredient
        FilterField.TYPE -> R.string.recipes_filter_type
        FilterField.CUISINE -> R.string.recipes_filter_cuisine
        FilterField.PROTEIN -> R.string.recipes_filter_protein
        FilterField.TAG -> R.string.recipes_filter_tag
        FilterField.MAX_TIME -> R.string.recipes_filter_max_time
        FilterField.NUTRITION -> R.string.recipes_filter_nutrition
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
                RecipeFilters(ingredientIds = setOf(50), types = setOf(RecipeType.MAIN), cuisineIds = setOf(1, 2), maxMinutes = 30),
                previewOptions.copy(ingredientNames = mapOf(50L to "Broccoli")),
                {},
                {},
            )
            FilterChipRow(
                RecipeFilters(
                    nutrition = NutritionFilter(
                        highIn = setOf(NutritionBadge.HIGH_FIBRE),
                        exclude = setOf(NutritionBadge.CAUTION_SODIUM),
                    ),
                ),
                previewOptions,
                {},
                {},
            )
        }
    }
}

@PreviewLightDark
@Composable
private fun NutritionFilterChoicesPreview() {
    SousTheme {
        Surface {
            Box(Modifier.padding(24.dp)) {
                NutritionFilterChoices(
                    NutritionFilter(highIn = setOf(NutritionBadge.HIGH_FIBRE), exclude = setOf(NutritionBadge.CAUTION_SODIUM)),
                    onFilterChange = {},
                )
            }
        }
    }
}
