package com.asmahood.sous.ui.kitchen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.ui.components.Badge
import com.asmahood.sous.ui.ingredient.SectionLabel
import com.asmahood.sous.ui.ingredient.locationLabel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// The fields for adding an item, shared by Add item and bulk add's review.

/**
 * An amount field and a unit dropdown offering [units] (null is a plain count). When
 * [conversionFailed], the unit field is in error and a line says [unconvertibleUnit] doesn't convert
 * to [baseUnitName].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AmountUnitFields(
    amount: String,
    unit: String?,
    units: List<String?>,
    baseUnitName: String?,
    onAmountChange: (String) -> Unit,
    onUnitChange: (String?) -> Unit,
    modifier: Modifier = Modifier,
    conversionFailed: Boolean = false,
    unconvertibleUnit: String? = null,
    amountLabel: String = stringResource(R.string.add_item_amount),
    amountError: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            OutlinedTextField(
                value = amount,
                onValueChange = onAmountChange,
                modifier = Modifier.weight(1f),
                label = { Text(amountLabel) },
                singleLine = true,
                isError = amountError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            )
            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it },
                modifier = Modifier.weight(1f),
            ) {
                OutlinedTextField(
                    value = unitLabel(unit),
                    onValueChange = {},
                    readOnly = true,
                    singleLine = true,
                    label = { Text(stringResource(R.string.add_item_unit)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    isError = conversionFailed,
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    units.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(unitLabel(option)) },
                            onClick = {
                                onUnitChange(option)
                                expanded = false
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                        )
                    }
                }
            }
        }
        if (conversionFailed) {
            Text(
                text = stringResource(R.string.add_item_unit_unconvertible, unitLabel(unconvertibleUnit), unitLabel(baseUnitName)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** A unit as the add forms show it; null is a plain count ("each"). */
@Composable
internal fun unitLabel(unit: String?): String = unit ?: stringResource(R.string.catalog_unit_each)

/** Full / Low / Out. */
@Composable
internal fun LevelChoice(selected: Level, onSelect: (Level) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        Level.entries.forEachIndexed { index, level ->
            SegmentedButton(
                selected = level == selected,
                onClick = { onSelect(level) },
                shape = SegmentedButtonDefaults.itemShape(index, Level.entries.size),
            ) { Text(stringResource(level.label)) }
        }
    }
}

/** Pantry / Fridge / Freezer. */
@Composable
internal fun LocationChoice(selected: Location, onSelect: (Location) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        Location.entries.forEachIndexed { index, location ->
            SegmentedButton(
                selected = location == selected,
                onClick = { onSelect(location) },
                shape = SegmentedButtonDefaults.itemShape(index, Location.entries.size),
            ) { Text(locationLabel(location)) }
        }
    }
}

/** The "Already opened" switch, with how many days an opened one keeps. */
@Composable
internal fun OpenedSwitch(checked: Boolean, openedDays: Int, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.add_item_opened), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = pluralStringResource(R.plurals.add_item_opened_hint, openedDays, openedDays),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * "Use-by" with a button that picks a date, [today] or later (#385). It shows [useBy], the date the
 * user picked ("Set by you", with Reset when there's something to go back to), else [estimated]
 * ("Estimated"). A [neverExpires] ingredient says so and offers to set a date anyway; with neither
 * an estimate nor a pick the button asks for a date. Without [onReset] (Move's dialog) it's just the
 * date button.
 */
@Composable
internal fun UseByField(
    useBy: LocalDate?,
    today: LocalDate,
    onPick: (LocalDate) -> Unit,
    estimated: LocalDate? = null,
    neverExpires: Boolean = false,
    onReset: (() -> Unit)? = null,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val shown = useBy ?: estimated
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.add_item_use_by))
        if (shown == null && neverExpires) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.add_item_use_by_never_expires),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { picking = true }) { Text(stringResource(R.string.add_item_use_by_set)) }
            }
        } else {
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(painterResource(R.drawable.ic_calendar_month), contentDescription = null)
                Text(
                    text = shown?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
                        ?: stringResource(R.string.add_item_use_by_pick),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            when {
                onReset == null -> Unit
                useBy != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge(
                        text = stringResource(R.string.item_detail_set_by_you),
                        container = MaterialTheme.colorScheme.secondaryContainer,
                        content = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Spacer(Modifier.weight(1f))
                    if (estimated != null || neverExpires) {
                        TextButton(onClick = onReset) { Text(stringResource(R.string.add_item_use_by_reset)) }
                    }
                }
                estimated != null -> Text(
                    text = stringResource(R.string.add_item_use_by_estimated),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (picking) {
        UseByDatePickerDialog(
            initial = shown ?: today,
            today = today,
            allowPast = false,
            onPick = {
                onPick(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}
