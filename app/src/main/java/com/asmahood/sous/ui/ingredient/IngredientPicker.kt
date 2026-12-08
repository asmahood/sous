package com.asmahood.sous.ui.ingredient

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.asmahood.sous.R
import com.asmahood.sous.engine.search.IngredientName
import com.asmahood.sous.ui.theme.SousTheme

// The ingredient picker used wherever ingredients are searched (catalog, recipe form, inventory,
// grocery list): search matches plus "Add '[text]' as a new ingredient" when the text names
// nothing that's already there. The add option opens NewIngredient(name = text); the new
// ingredient comes back to the caller through NewIngredientResultEffect (NewIngredientNavigation.kt).

/** One search match in the picker. */
data class IngredientPickerRow(
    val id: Long,
    val name: String,
    /** The ingredient's aliases, sorted; empty when it has none. */
    val aliases: List<String> = emptyList(),
    /** A second line, e.g. the category; null for none. */
    val detail: String? = null,
)

/**
 * Whether to offer adding [query] as a new ingredient: it isn't blank, and no match's name or
 * alias ([matchNames]) is the same as it, ignoring case, accents and singular/plural. So "basil"
 * is offered when only Thai basil matches, but "tomatoes" isn't when Tomato does.
 */
fun offersNewIngredient(query: String, matchNames: Iterable<String>): Boolean =
    query.isNotBlank() && matchNames.none { IngredientName.same(query, it) }

/** The "Add '[query]' as a new ingredient" row, for callers that build their own list. */
fun LazyListScope.addAsNewIngredientItem(query: String, onAddNew: (String) -> Unit) {
    item(key = "add-as-new-ingredient", contentType = "add-as-new-ingredient") {
        AddAsNewIngredientRow(query = query.trim(), onClick = { onAddNew(query.trim()) })
    }
}

/** Rows take the colour of what they sit on, a screen or a bottom sheet. */
@Composable
private fun pickerItemColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

@Composable
fun AddAsNewIngredientRow(query: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ListItem(
        modifier = modifier.clickable(onClick = onClick),
        colors = pickerItemColors(),
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        headlineContent = {
            Text(
                text = stringResource(R.string.picker_add_as_new, query),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

/**
 * Search [results] for [query], best first, then the add-as-new row when [offersNewIngredient].
 * Tapping a match calls [onPick] with its id; the add row calls [onAddNew] with the trimmed query.
 * A null [onAddNew] never offers the add row; matches in [selectedIds] show a check.
 */
@Composable
fun IngredientPickerResults(
    query: String,
    results: List<IngredientPickerRow>,
    onPick: (Long) -> Unit,
    onAddNew: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    selectedIds: Set<Long> = emptySet(),
) {
    val offerNew = offersNewIngredient(query, results.flatMap { listOf(it.name) + it.aliases })
    LazyColumn(modifier = modifier) {
        items(results, key = { it.id }) { row ->
            val selected = row.id in selectedIds
            ListItem(
                modifier = Modifier.clickable { onPick(row.id) }.semantics { this.selected = selected },
                colors = pickerItemColors(),
                headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = row.detail?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                trailingContent = if (selected) {
                    {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else {
                    null
                },
            )
        }
        if (onAddNew != null && offerNew) addAsNewIngredientItem(query, onAddNew)
    }
}

@PreviewLightDark
@Composable
private fun IngredientPickerPartialMatchPreview() {
    SousTheme {
        IngredientPickerResults(
            query = "basil",
            results = listOf(IngredientPickerRow(1, "Thai basil", detail = "Produce")),
            onPick = {},
            onAddNew = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun IngredientPickerNoMatchPreview() {
    SousTheme {
        IngredientPickerResults(query = "dragon fruit", results = emptyList(), onPick = {}, onAddNew = {})
    }
}
