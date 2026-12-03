package com.asmahood.sous.ui.ingredient

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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

// Form controls shared by the ingredient screens (Ingredient detail, New ingredient), so both
// pick values, show shelf life and switch tracking the same way.

/** Exact amount / Level segmented control. */
@Composable
internal fun TrackingModeChoice(selected: TrackingMode, onSelect: (TrackingMode) -> Unit) {
    SegmentedChoice(
        options = listOf(
            TrackingMode.EXACT to stringResource(R.string.ingredient_tracking_exact),
            TrackingMode.LEVEL to stringResource(R.string.ingredient_tracking_level),
        ),
        selected = selected,
        onSelect = onSelect,
    )
}

/** Grams / Millilitres / Each segmented control. */
@Composable
internal fun BaseUnitChoice(selected: BaseUnit, onSelect: (BaseUnit) -> Unit) {
    SegmentedChoice(
        options = listOf(
            BaseUnit.GRAM to stringResource(R.string.ingredient_unit_gram),
            BaseUnit.MILLILITRE to stringResource(R.string.ingredient_unit_millilitre),
            BaseUnit.EACH to stringResource(R.string.ingredient_unit_each),
        ),
        selected = selected,
        onSelect = onSelect,
    )
}

@Composable
private fun <T> SegmentedChoice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/**
 * The name of one [BaseUnit.EACH] unit ("bulb"). When [required], a blank name shows an error;
 * otherwise the label says it's optional.
 */
@Composable
internal fun EachUnitNameField(value: String, onValueChange: (String) -> Unit, required: Boolean) {
    val missing = required && value.isBlank()
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = {
            Text(stringResource(if (required) R.string.ingredient_each_unit_name_required else R.string.ingredient_each_unit_name))
        },
        placeholder = { Text(stringResource(R.string.ingredient_each_unit_name_hint)) },
        isError = missing,
        supportingText = if (missing) {
            { Text(stringResource(R.string.ingredient_each_unit_name_missing)) }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    )
}

/** Pantry / Fridge / Freezer shelf-life cells; tapping one calls [onEdit] with its location. */
@Composable
internal fun ShelfLifeCells(days: (Location) -> Int?, onEdit: (Location) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Location.entries.forEach { location ->
            ShelfLifeCell(location, days(location), { onEdit(location) }, Modifier.weight(1f))
        }
    }
}

@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
internal fun ValueRow(label: String, value: String, onClick: () -> Unit) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("$value ▾", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        }
        HorizontalDivider()
    }
}

@Composable
private fun ShelfLifeCell(location: Location, days: Int?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = locationLabel(location)
    val stored = days != null
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 72.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (stored) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
        border = if (stored) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = if (days == null) stringResource(R.string.ingredient_not_stored) else shelfLifeText(days),
                style = if (stored) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                color = if (stored) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "2 days", or "6 mo" for a whole number of months from 60 days up. */
@Composable
internal fun shelfLifeText(days: Int): String = if (days >= 60 && days % 30 == 0) {
    stringResource(R.string.ingredient_shelf_months, days / 30)
} else {
    pluralStringResource(R.plurals.ingredient_shelf_days, days, days)
}

@Composable
internal fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = value == selected,
                                role = Role.RadioButton,
                                onClick = {
                                    onSelect(value)
                                    onDismiss()
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Spacer(Modifier.width(16.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
internal fun ShelfLifeDialog(location: Location, days: Int?, onDone: (Int?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(days?.toString().orEmpty()) }
    val parsed = text.trim().toIntOrNull()?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ingredient_shelf_life_dialog_title, locationLabel(location))) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit).take(4) },
                label = { Text(stringResource(R.string.ingredient_shelf_life_days)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDone(parsed)
                    onDismiss()
                },
                enabled = parsed != null,
            ) { Text(stringResource(R.string.action_done)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    onDone(null)
                    onDismiss()
                }) { Text(stringResource(R.string.ingredient_not_stored)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

@Composable
internal fun locationLabel(location: Location): String = stringResource(
    when (location) {
        Location.PANTRY -> R.string.location_pantry
        Location.FRIDGE -> R.string.location_fridge
        Location.FREEZER -> R.string.location_freezer
    },
)
