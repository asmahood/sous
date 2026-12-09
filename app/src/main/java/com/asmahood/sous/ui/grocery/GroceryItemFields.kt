package com.asmahood.sous.ui.grocery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.ui.kitchen.AmountUnitFields

// The fields for a grocery list item, shared by Add item and the Edit dialog.

/**
 * An optional amount and its unit: a dropdown of [unitChoices] for an ingredient, or a typed unit
 * for a text item (null [unitChoices]). [amountError] marks an amount that isn't a positive number;
 * [amountLabel] is shorter where space is tight.
 */
@Composable
internal fun GroceryAmountFields(
    amount: String,
    unit: String?,
    unitChoices: List<String?>?,
    onAmountChange: (String) -> Unit,
    onUnitChange: (String?) -> Unit,
    amountError: Boolean,
    modifier: Modifier = Modifier,
    amountLabel: String = stringResource(R.string.grocery_field_amount_optional),
) {
    if (unitChoices != null) {
        AmountUnitFields(
            amount = amount,
            unit = unit,
            units = unitChoices,
            baseUnitName = unitChoices.firstOrNull(),
            onAmountChange = onAmountChange,
            onUnitChange = onUnitChange,
            amountLabel = amountLabel,
            amountError = amountError,
            modifier = modifier,
        )
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            OutlinedTextField(
                value = amount,
                onValueChange = onAmountChange,
                modifier = Modifier.weight(1f),
                label = { Text(amountLabel) },
                singleLine = true,
                isError = amountError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = unit.orEmpty(),
                onValueChange = { onUnitChange(it.take(MAX_UNIT_LENGTH)) },
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.grocery_unit_free)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
        }
    }
}

/** A single-line text field for an item's name or note. */
@Composable
internal fun GroceryTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
    )
}

private const val MAX_UNIT_LENGTH = 30
