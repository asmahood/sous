package com.asmahood.sous.ui.recipes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.data.kitchen.SeasoningChoices
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.pairing.SeasoningOption
import com.asmahood.sous.ui.kitchen.label
import com.asmahood.sous.ui.plan.shortDate
import kotlinx.coroutines.launch

/**
 * What Ask AI in the picker asks about (#389 hook, #390 flow): base recipe [baseId] seasoned as
 * [kind] at [portions], for planned meal [mealId] (null off the plan), avoiding the seasonings
 * already used with it ([avoid], design section 6).
 */
data class AskAiSeasoning(
    val baseId: Long,
    val kind: Seasoning,
    val portions: Int,
    val mealId: Long?,
    val avoid: List<Long>,
)

/** The library list gets a search field above this many (#389). */
internal const val SEASONING_SEARCH_THRESHOLD = 8

/** Test tag of the library search field. */
internal const val SEASONING_SEARCH_TAG = "seasoningSearch"

/**
 * The seasoning picker (#14, #389, design section 5):
 * - **Used before** with this dish: what it comes with first (labelled), then the others, newest
 *   first, each with when it was last used and its pairing rating;
 * - **Try something new**: the rest of the library (suiting the dish's protein first, nothing
 *   hidden, with a search field when long), and **Ask AI** when [onAskAi] is set (it is hidden
 *   otherwise: no AI set up, or a host that doesn't offer it yet);
 * - **None this time**.
 *
 * Each option shows how the dish stands with it, or its made-ahead batch. Choosing one closes the
 * sheet; [onChoose] gets its recipe id, or null for None this time. With nothing to choose at all,
 * [onSuggest] (when AI can suggest one) offers Suggest a rub, marinade, seasoning, glaze or
 * dressing (#51 AC1, #367).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeasoningPickerSheet(
    picker: SeasoningPickerView,
    onChoose: (Long?) -> Unit,
    onDismiss: () -> Unit,
    onSuggest: (() -> Unit)? = null,
    onAskAi: ((AskAiSeasoning) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val choose: (Long?) -> Unit = { id ->
        scope.launch { sheetState.hide() }.invokeOnCompletion { onChoose(id) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        SeasoningPickerContent(
            picker = picker,
            onChoose = choose,
            onSuggest = onSuggest,
            onAskAi = onAskAi?.let { ask -> picker.askAi?.let { request -> { ask(request) } } },
        )
    }
}

@Composable
internal fun SeasoningPickerContent(
    picker: SeasoningPickerView,
    onChoose: (Long?) -> Unit,
    onSuggest: (() -> Unit)? = null,
    onAskAi: (() -> Unit)? = null,
) {
    val words = picker.kind.words
    val protein = picker.protein?.let { stringResource(proteinLabel(it)).inSentence() }
    var query by rememberSaveable { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 16.dp),
    ) {
        Text(
            stringResource(words.pickerTitle),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
        )
        Column(Modifier.selectableGroup()) {
            if (picker.usedBefore.isNotEmpty()) {
                SectionHeading(stringResource(R.string.recipe_seasoning_used_before))
                picker.usedBefore.forEach { used ->
                    val lastUsed = used.lastUsed?.let { stringResource(R.string.recipe_seasoning_last_used, shortDate(it)) }
                        ?: stringResource(R.string.recipe_seasoning_not_used_yet)
                    PickerRow(
                        selected = picker.selected == used.option.recipeId,
                        title = used.option.name,
                        details = listOfNotNull(
                            stringResource(R.string.recipe_seasoning_comes_with_label).takeIf { used.comesWith },
                            "$lastUsed · ${ratingText(used.option.rating)}",
                            readinessText(used.option),
                        ),
                        onClick = { onChoose(used.option.recipeId) },
                    )
                }
            }
            val nothingAtAll = picker.usedBefore.isEmpty() && picker.library.isEmpty()
            if (picker.library.isNotEmpty() || onAskAi != null || nothingAtAll) {
                SectionHeading(stringResource(R.string.recipe_seasoning_try_new))
            }
            if (picker.library.isNotEmpty()) {
                Text(
                    stringResource(R.string.recipe_seasoning_from_library),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                val searchable = picker.library.size > SEASONING_SEARCH_THRESHOLD
                if (searchable) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(stringResource(R.string.recipe_seasoning_search)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(onClick = { query = "" }) {
                                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.action_clear_search))
                                }
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag(SEASONING_SEARCH_TAG),
                    )
                }
                val shown = if (searchable) filterLibrary(picker.library, query) else picker.library
                if (shown.isEmpty()) {
                    Text(
                        stringResource(R.string.recipe_seasoning_search_none, query.trim()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                shown.forEach { item ->
                    PickerRow(
                        selected = picker.selected == item.option.recipeId,
                        title = item.option.name,
                        details = listOfNotNull(
                            protein?.takeIf { item.suits }?.let { stringResource(R.string.recipe_seasoning_suits, it) },
                            ratingText(item.option.rating),
                            readinessText(item.option),
                        ),
                        onClick = { onChoose(item.option.recipeId) },
                    )
                }
            } else if (nothingAtAll) {
                Text(
                    stringResource(words.noneYet),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                if (onSuggest != null && onAskAi == null) {
                    FilledTonalButton(onClick = onSuggest, modifier = Modifier.padding(bottom = 8.dp)) {
                        Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            stringResource((SeasoningKind.of(picker.kind) ?: SeasoningKind.RUB).suggestWords.entry),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
            if (onAskAi != null) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.recipe_seasoning_ask_ai)) },
                    supportingContent = { Text(stringResource(R.string.recipe_seasoning_ask_ai_detail)) },
                    leadingContent = { Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clickable(role = Role.Button, onClick = onAskAi),
                )
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))
            PickerRow(
                selected = picker.selected == null && picker.noneChosen,
                title = stringResource(R.string.recipe_seasoning_none_this_time),
                details = emptyList(),
                onClick = { onChoose(null) },
            )
        }
    }
}

/** Library options whose name contains [query] (ignoring case and surrounding spaces); all of them for a blank one. */
internal fun filterLibrary(library: List<LibrarySeasoningView>, query: String): List<LibrarySeasoningView> {
    val q = query.trim()
    return if (q.isEmpty()) library else library.filter { it.option.name.contains(q, ignoreCase = true) }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun PickerRow(selected: Boolean, title: String, details: List<String>, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            details.forEach {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** "👍 Loved it", or "Not tried with this" for a pairing never rated. */
@Composable
private fun ratingText(rating: Rating?): String = stringResource(
    when (rating) {
        Rating.UP -> R.string.recipe_seasoning_rated_up
        Rating.MEH -> R.string.recipe_seasoning_rated_meh
        Rating.DOWN -> R.string.recipe_seasoning_rated_down
        null -> R.string.recipe_seasoning_untried
    },
)

/** "Made-ahead batch · Full", else how the base stands with it: "With it: ready", "With it: missing 2". */
@Composable
private fun readinessText(option: SeasoningOptionView): String {
    val bucket = if (option.bucket == Bucket.READY) {
        stringResource(R.string.recipe_seasoning_ready)
    } else {
        pluralStringResource(R.plurals.recipe_seasoning_missing, option.missingCount, option.missingCount)
    }
    return option.madeAhead?.let { "${stringResource(R.string.recipe_seasoning_made_ahead, stringResource(it.label))} · $bucket" } ?: bucket
}

/**
 * The picker for base [baseId] seasoned as [kind] with main [protein], at [portions] for planned
 * meal [mealId]: [choices] as offered, [selected] the one chosen (null for none, and [noneChosen]
 * when None this time was picked on purpose).
 */
internal fun seasoningPickerView(
    baseId: Long,
    kind: Seasoning,
    protein: Protein?,
    portions: Int,
    mealId: Long?,
    choices: SeasoningChoices,
    selected: Long?,
    noneChosen: Boolean = false,
): SeasoningPickerView = SeasoningPickerView(
    kind = kind,
    protein = protein,
    usedBefore = choices.usedBefore.map { UsedSeasoningView(it.option.toView(), it.lastUsed, it.comesWith) },
    library = choices.library.map { LibrarySeasoningView(it.option.toView(), it.suits) },
    selected = selected,
    noneChosen = selected == null && noneChosen,
    askAi = AskAiSeasoning(
        baseId = baseId,
        kind = kind,
        portions = portions,
        mealId = mealId,
        avoid = choices.usedBefore.map { it.option.recipe.id },
    ),
)

private fun SeasoningOption.toView(): SeasoningOptionView = SeasoningOptionView(
    recipeId = recipe.id,
    name = recipe.name,
    rating = pairingRating,
    bucket = match.bucket,
    missingCount = match.missingCount,
    madeAhead = match.madeAhead?.level,
)

/**
 * A dish's seasoning row on a screen that picks one (#389): "Marinade" (or "Glaze · Roast carrots"
 * for side [forDish]) over its name, "None this time" or "No marinade" ([seasoningSlotName]), and
 * Change or Choose. A tap opens the picker.
 */
@Composable
internal fun SeasoningChoiceRow(
    kind: Seasoning,
    name: String?,
    noneChosen: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    forDish: String? = null,
) {
    val words = kind.words
    val change = stringResource(words.change)
    val title = stringResource(words.title)
    ListItem(
        overlineContent = { Text(forDish?.let { "$title · $it" } ?: title) },
        headlineContent = {
            Text(
                seasoningSlotName(kind, name, noneChosen),
                color = if (name == null && !noneChosen) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            )
        },
        trailingContent = {
            Text(
                seasoningSlotAction(name, noneChosen),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        },
        modifier = modifier.clickable(onClickLabel = change, role = Role.Button, onClick = onOpen),
    )
}
