package com.asmahood.sous.ui.ingredient

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import kotlin.math.roundToInt

// Form pieces shared by the ingredient screens (New ingredient, Ingredient detail).

/** A small uppercase-style section label, marked as a heading for TalkBack. */
@Composable
internal fun FormSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.semantics { heading() },
    )
}

/** Exact amount / Level segmented control. */
@Composable
internal fun TrackingModeSelector(
    selected: TrackingMode,
    onSelect: (TrackingMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FormSectionLabel(stringResource(R.string.ingredient_tracking))
        SegmentedChoice(
            options = TrackingMode.entries,
            selected = selected,
            label = {
                when (it) {
                    TrackingMode.EXACT -> R.string.ingredient_tracking_exact
                    TrackingMode.LEVEL -> R.string.ingredient_tracking_level
                }
            },
            onSelect = onSelect,
        )
        Text(
            text = stringResource(
                when (selected) {
                    TrackingMode.EXACT -> R.string.ingredient_tracking_exact_help
                    TrackingMode.LEVEL -> R.string.ingredient_tracking_level_help
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Grams / Millilitres / Each segmented control. */
@Composable
internal fun BaseUnitSelector(
    selected: BaseUnit,
    onSelect: (BaseUnit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FormSectionLabel(stringResource(R.string.ingredient_unit))
        SegmentedChoice(
            options = BaseUnit.entries,
            selected = selected,
            label = {
                when (it) {
                    BaseUnit.GRAM -> R.string.ingredient_unit_gram
                    BaseUnit.MILLILITRE -> R.string.ingredient_unit_millilitre
                    BaseUnit.EACH -> R.string.ingredient_unit_each
                }
            },
            onSelect = onSelect,
        )
    }
}

@Composable
private fun <T> SegmentedChoice(
    options: List<T>,
    selected: T,
    label: (T) -> Int,
    onSelect: (T) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                label = { Text(stringResource(label(option)), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

/**
 * Shelf life in days for Pantry, Fridge and Freezer; a blank field means the ingredient isn't
 * stored there. Long values get a months/years hint.
 *
 * @param days the typed text per location
 * @param hasError whether a location's text is invalid
 */
@Composable
internal fun ShelfLifeDaysFields(
    days: (Location) -> String,
    hasError: (Location) -> Boolean,
    onDaysChange: (Location, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FormSectionLabel(stringResource(R.string.ingredient_shelf_life))
        Text(
            text = stringResource(R.string.ingredient_shelf_life_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Location.entries.forEachIndexed { index, location ->
                val text = days(location)
                val error = hasError(location)
                OutlinedTextField(
                    value = text,
                    onValueChange = { onDaysChange(location, it) },
                    modifier = Modifier.weight(1f),
                    label = { Text(stringResource(location.label()), maxLines = 1) },
                    placeholder = { Text(stringResource(R.string.ingredient_not_stored), maxLines = 1) },
                    suffix = { Text(stringResource(R.string.ingredient_days_suffix)) },
                    supportingText = {
                        when {
                            error -> Text(stringResource(R.string.ingredient_days_error))
                            else -> text.toIntOrNull()?.let { daysHint(it) }?.let { Text(it, maxLines = 1) }
                        }
                    },
                    isError = error,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = if (index == Location.entries.lastIndex) ImeAction.Done else ImeAction.Next,
                    ),
                )
            }
        }
    }
}

@StringRes
internal fun Location.label(): Int = when (this) {
    Location.PANTRY -> R.string.ingredient_location_pantry
    Location.FRIDGE -> R.string.ingredient_location_fridge
    Location.FREEZER -> R.string.ingredient_location_freezer
}

/** "≈ 8 months" for 240 days, "≈ 2 years" for 730; null under two months. */
@Composable
internal fun daysHint(days: Int): String? {
    val months = (days / DAYS_PER_MONTH).roundToInt()
    return when {
        days < 2 * DAYS_PER_MONTH -> null
        months >= 12 && months % 12 == 0 ->
            pluralStringResource(R.plurals.ingredient_days_about_years, months / 12, months / 12)
        else -> pluralStringResource(R.plurals.ingredient_days_about_months, months, months)
    }
}

private const val DAYS_PER_MONTH = 30.4
