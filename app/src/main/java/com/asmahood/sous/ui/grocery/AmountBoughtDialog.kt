package com.asmahood.sous.ui.grocery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.ui.kitchen.AmountUnitFields
import com.asmahood.sous.ui.kitchen.parseAmount

/**
 * Asks how much of [row] was bought (#28 AC1): an amount and a unit, from the row's unit choices
 * or typed for a plain text item. [onConfirm] gets a positive amount and the unit.
 */
@Composable
internal fun AmountBoughtDialog(
    row: GroceryRow,
    onConfirm: (amount: Double, unit: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var amountText by rememberSaveable(row.key) { mutableStateOf("") }
    var unit by rememberSaveable(row.key) { mutableStateOf(row.defaultUnit) }
    val amount = parseAmount(amountText)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.grocery_amount_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(row.name)
                val choices = row.unitChoices
                if (choices != null) {
                    AmountUnitFields(
                        amount = amountText,
                        unit = unit,
                        units = choices,
                        baseUnitName = choices.firstOrNull(),
                        onAmountChange = { amountText = it },
                        onUnitChange = { unit = it },
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        OutlinedTextField(
                            value = amountText,
                            onValueChange = { amountText = it },
                            modifier = Modifier.weight(1f),
                            label = { Text(stringResource(R.string.add_item_amount)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                        )
                        OutlinedTextField(
                            value = unit.orEmpty(),
                            onValueChange = { unit = it },
                            modifier = Modifier.weight(1f),
                            label = { Text(stringResource(R.string.grocery_unit_free)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { amount?.let { onConfirm(it, unit?.trim()?.ifEmpty { null }) } },
                enabled = amount != null,
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
