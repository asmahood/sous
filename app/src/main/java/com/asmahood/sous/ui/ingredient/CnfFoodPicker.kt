package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.data.nutrition.NutritionRepository
import com.asmahood.sous.data.seed.CnfFood
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the CNF food picker shows: the [query] as typed and the [results] found for [resultsFor]
 * (the last query searched, which can trail [query] while typing).
 */
data class CnfPickerView(
    val query: String = "",
    val results: List<CnfFood> = emptyList(),
    val resultsFor: String = "",
) {
    /** True when a query was typed, searched, and nothing matched: "No matches". */
    val noMatches: Boolean get() = query.isNotBlank() && resultsFor == query && results.isEmpty()
}

/**
 * Searches the bundled CNF list as the user types, for a ViewModel that shows [CnfFoodPicker].
 * Queries are debounced by [debounceMillis] and only the latest one's results are kept;
 * [NutritionRepository.searchCnf] runs the search off the main thread.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class CnfSearch(
    private val repository: NutritionRepository,
    scope: CoroutineScope,
    debounceMillis: Long = DEBOUNCE_MILLIS,
) {
    private val _state = MutableStateFlow(CnfPickerView())
    val state: StateFlow<CnfPickerView> = _state.asStateFlow()

    private val queries = MutableStateFlow("")

    init {
        scope.launch {
            queries
                .debounce { if (it.isBlank()) 0L else debounceMillis }
                .mapLatest { query -> query to search(query) }
                .collect { (query, results) -> _state.update { it.copy(results = results, resultsFor = query) } }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        queries.value = query
    }

    /** Starts over with an empty query, as when the picker opens. */
    fun clear() {
        _state.value = CnfPickerView()
        queries.value = ""
    }

    private suspend fun search(query: String): List<CnfFood> =
        if (query.isBlank()) {
            emptyList()
        } else {
            try {
                repository.searchCnf(query)
            } catch (e: SQLiteException) {
                // The bundled list couldn't be read: show no matches rather than fail.
                emptyList()
            }
        }

    companion object {
        const val DEBOUNCE_MILLIS = 150L
    }
}

/**
 * A CNF serving measure worth adding to the grams: "125 ml" for CNF's "125ml". A gram measure
 * ("75g") adds nothing and gives null, as does no measure. Any other text is shown as it is.
 */
internal fun cnfMeasure(label: String?): String? {
    val text = label?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val match = MEASURE.matchEntire(text) ?: return text
    val (amount, unit) = match.destructured
    return if (unit.equals("g", ignoreCase = true)) null else "$amount $unit"
}

private val MEASURE = Regex("""([0-9]+(?:[.,][0-9]+)?)\s*([A-Za-z]+)""")

/**
 * Picks a Canadian Nutrient File food (#67 AC3, AC4): a search field over the bundled list,
 * "Leave unlinked" first, then the matches with their typical serving. [currentCode] (the food
 * linked now) is marked. [onPick] gets the food, or null for "Leave unlinked"; the sheet closes
 * itself first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CnfFoodPicker(
    picker: CnfPickerView,
    currentCode: Int?,
    onQueryChange: (String) -> Unit,
    onPick: (CnfFood?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val pick: (CnfFood?) -> Unit = { food ->
        scope.launch { sheetState.hide() }.invokeOnCompletion { onPick(food) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        CnfFoodPickerContent(picker, currentCode, onQueryChange, pick)
    }
}

@Composable
private fun CnfFoodPickerContent(
    picker: CnfPickerView,
    currentCode: Int?,
    onQueryChange: (String) -> Unit,
    onPick: (CnfFood?) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().imePadding()) {
        Text(
            stringResource(R.string.cnf_picker_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp).semantics { heading() },
        )
        OutlinedTextField(
            value = picker.query,
            onValueChange = onQueryChange,
            label = { Text(stringResource(R.string.cnf_picker_search)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )
        LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            item(key = "unlinked") {
                PickerRow(
                    title = stringResource(R.string.cnf_picker_leave_unlinked),
                    detail = null,
                    current = false,
                    onClick = { onPick(null) },
                )
                HorizontalDivider(Modifier.padding(horizontal = 24.dp))
            }
            when {
                picker.query.isBlank() -> item(key = "hint") {
                    Text(
                        stringResource(R.string.cnf_picker_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
                picker.noMatches -> item(key = "none") {
                    Text(
                        stringResource(R.string.cnf_picker_no_matches),
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
                else -> items(picker.results, key = { it.foodCode }) { food ->
                    PickerRow(
                        title = food.name,
                        detail = servingText(food),
                        current = food.foodCode == currentCode,
                        onClick = { onPick(food) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerRow(title: String, detail: String?, current: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (current) {
            Spacer(Modifier.width(16.dp))
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = stringResource(R.string.cnf_picker_current),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** A food's typical serving: "Serving 125 ml · 129 g", "Serving 75 g", or null without one. */
@Composable
private fun servingText(food: CnfFood): String? {
    val grams = food.servingGrams?.takeIf { it > 0 } ?: return null
    val measure = cnfMeasure(food.servingLabel)
    return if (measure != null) {
        stringResource(R.string.cnf_picker_serving_with_measure, measure, formatAmount(grams))
    } else {
        stringResource(R.string.cnf_picker_serving, formatAmount(grams))
    }
}

private fun previewFood(code: Int, name: String, grams: Double?, label: String?) = CnfFood(
    foodCode = code, name = name, caloriesKcal = null, fatG = null, satTransFatG = null, cholesterolMg = null,
    sodiumMg = null, carbohydrateG = null, fibreG = null, sugarsG = null, proteinG = null, potassiumMg = null,
    calciumMg = null, ironMg = null, servingGrams = grams, servingLabel = label,
)

@PreviewLightDark
@Composable
private fun CnfFoodPickerPreview() {
    SousTheme {
        Surface {
            CnfFoodPickerContent(
                picker = CnfPickerView(
                    query = "ched",
                    results = listOf(
                        previewFood(1, "Cheese, cheddar", 30.0, "30g"),
                        previewFood(2, "Cheese, cheddar, reduced fat", 30.0, "30g"),
                        previewFood(3, "Soup, cheddar cheese, condensed", 129.0, "125ml"),
                    ),
                    resultsFor = "ched",
                ),
                currentCode = 1,
                onQueryChange = {},
                onPick = {},
            )
        }
    }
}
