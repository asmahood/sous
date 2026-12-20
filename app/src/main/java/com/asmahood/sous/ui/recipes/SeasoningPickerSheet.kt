package com.asmahood.sous.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.pairing.SeasoningOption
import com.asmahood.sous.ui.kitchen.label
import kotlinx.coroutines.launch

/**
 * The seasoning picker (#14 AC2-AC4): the rubs or marinades for a base, best first, each with its
 * pairing rating and how the base stands with it, then "None this time". The switch at the top
 * limits them to those that suit the base's protein (not shown when the base has none). Choosing
 * one applies it and closes the sheet; [onChoose] gets its recipe id, or null for "None this time".
 * With none to choose, [onSuggest] (when AI can suggest one) offers Suggest a rub or marinade (#51 AC1).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeasoningPickerSheet(
    picker: SeasoningPickerView,
    onChoose: (Long?) -> Unit,
    onSuitsOnlyChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSuggest: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val choose: (Long?) -> Unit = { id ->
        scope.launch { sheetState.hide() }.invokeOnCompletion { onChoose(id) }
    }
    val rub = picker.kind != Seasoning.MARINATED
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                stringResource(if (rub) R.string.recipe_seasoning_picker_rub else R.string.recipe_seasoning_picker_marinade),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            val protein = picker.protein?.let { stringResource(proteinLabel(it)).inSentence() }
            if (protein != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .toggleable(value = picker.suitsOnly, role = Role.Switch, onValueChange = onSuitsOnlyChange),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(
                            if (rub) R.string.recipe_seasoning_suits_only_rub else R.string.recipe_seasoning_suits_only_marinade,
                            protein,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = picker.suitsOnly, onCheckedChange = null)
                }
                HorizontalDivider()
            }
            if (picker.options.isEmpty()) {
                val empty = when {
                    picker.suitsOnly && protein != null ->
                        stringResource(if (rub) R.string.recipe_seasoning_none_suit_rub else R.string.recipe_seasoning_none_suit_marinade, protein)
                    else -> stringResource(if (rub) R.string.recipe_seasoning_none_rub else R.string.recipe_seasoning_none_marinade)
                }
                Text(
                    empty,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                if (onSuggest != null) {
                    FilledTonalButton(onClick = onSuggest, modifier = Modifier.padding(bottom = 8.dp)) {
                        Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            stringResource(if (rub) R.string.recipe_ai_rub_entry_rub else R.string.recipe_ai_rub_entry_marinade),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
            Column(Modifier.selectableGroup()) {
                picker.options.forEach { option ->
                    PickerRow(
                        selected = picker.selected == option.recipeId,
                        title = option.name,
                        details = listOf(ratingText(option.rating), readinessText(option)),
                        onClick = { choose(option.recipeId) },
                    )
                }
                PickerRow(
                    selected = picker.selected == null,
                    title = stringResource(R.string.recipe_seasoning_none_this_time),
                    details = emptyList(),
                    onClick = { choose(null) },
                )
            }
        }
    }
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
 * The picker for a base seasoned as [kind] with main [protein]: [suiting] its protein while
 * [suitsOnly], else [all], with [selected] (the one chosen) always among the options.
 */
internal fun seasoningPickerView(
    kind: Seasoning,
    protein: Protein?,
    suitsOnly: Boolean,
    suiting: List<SeasoningOption>,
    all: List<SeasoningOption>,
    selected: Long?,
): SeasoningPickerView {
    val listed = if (suitsOnly) suiting else all
    val extra = all.firstOrNull { it.recipe.id == selected }?.takeIf { s -> listed.none { it.recipe.id == s.recipe.id } }
    return SeasoningPickerView(
        kind = kind,
        protein = protein,
        suitsOnly = suitsOnly,
        options = (listOfNotNull(extra) + listed).map { it.toView() },
        selected = selected,
    )
}

private fun SeasoningOption.toView(): SeasoningOptionView = SeasoningOptionView(
    recipeId = recipe.id,
    name = recipe.name,
    rating = pairingRating,
    bucket = match.bucket,
    missingCount = match.missingCount,
    madeAhead = match.madeAhead?.level,
)
