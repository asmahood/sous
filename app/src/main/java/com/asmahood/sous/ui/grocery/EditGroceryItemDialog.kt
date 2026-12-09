package com.asmahood.sous.ui.grocery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.ui.kitchen.parseAmount
import com.asmahood.sous.ui.theme.SousTheme

/** One item's fields as typed in the Edit dialog. */
internal data class EditDraft(val item: EditableItem, val text: String, val amount: String, val unit: String?, val note: String) {
    val amountValid: Boolean get() = amount.isBlank() || parseAmount(amount) != null
    val textValid: Boolean get() = item.text == null || text.isNotBlank()

    /** What saving this draft changes; null when nothing does. */
    fun toEdit(): ManualItemEdit? {
        val newAmount = parseAmount(amount)
        val newUnit = unit?.trim()?.ifEmpty { null }?.takeIf { newAmount != null }
        val newNote = note.trim().ifEmpty { null }
        val newText = item.text?.let { text.trim() }
        val oldUnit = item.unit.takeIf { item.amount != null }
        val unchanged = newAmount == item.amount && newUnit == oldUnit && newNote == item.note && newText == item.text
        return if (unchanged) null else ManualItemEdit(item.manualItemId, newText, newAmount, newUnit, newNote)
    }

    companion object {
        fun of(item: EditableItem) = EditDraft(
            item = item,
            text = item.text.orEmpty(),
            amount = amountFieldText(item.amount),
            unit = if (item.amount != null) item.unit else item.unitChoices?.firstOrNull(),
            note = item.note.orEmpty(),
        )
    }
}

/**
 * Edits the items the user added to [row] (#26 AC3): a text item's name, and each item's amount,
 * unit and note. A row with several (added by the user, and for recipes) shows a block for each.
 * [onSave] gets the items that changed.
 */
@Composable
internal fun EditGroceryItemDialog(
    row: GroceryRow,
    onSave: (List<ManualItemEdit>) -> Unit,
    onDismiss: () -> Unit,
) {
    val drafts = remember(row.key) { mutableStateListOf(*row.editable.map(EditDraft::of).toTypedArray()) }
    val valid = drafts.all { it.amountValid && it.textValid }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.grocery_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (row.editable.firstOrNull()?.text == null) Text(row.name)
                drafts.forEachIndexed { index, draft ->
                    if (drafts.size > 1) {
                        Text(
                            text = draft.item.recipe?.let { stringResource(R.string.grocery_edit_for_recipe, it) }
                                ?: stringResource(R.string.grocery_edit_yours),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    DraftFields(draft) { drafts[index] = it }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(drafts.mapNotNull { it.toEdit() }) },
                enabled = valid,
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun DraftFields(draft: EditDraft, onChange: (EditDraft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (draft.item.text != null) {
            GroceryTextField(
                value = draft.text,
                onValueChange = { onChange(draft.copy(text = it.take(MAX_TEXT_LENGTH))) },
                label = stringResource(R.string.grocery_field_name),
                isError = !draft.textValid,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        GroceryAmountFields(
            amount = draft.amount,
            unit = draft.unit,
            unitChoices = draft.item.unitChoices,
            onAmountChange = { text -> onChange(draft.copy(amount = text.filter { it.isDigit() || it == '.' || it == ',' }.take(9))) },
            onUnitChange = { onChange(draft.copy(unit = it)) },
            amountError = !draft.amountValid,
            // "Amount (optional)" wraps in a dialog's half-width field.
            amountLabel = stringResource(R.string.add_item_amount),
        )
        GroceryTextField(
            value = draft.note,
            onValueChange = { onChange(draft.copy(note = it.take(MAX_TEXT_LENGTH))) },
            label = stringResource(R.string.grocery_field_note),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private const val MAX_TEXT_LENGTH = 200

@PreviewLightDark
@Composable
private fun EditGroceryItemDialogPreview() {
    SousTheme {
        EditGroceryItemDialog(
            row = GroceryRow(
                key = "i:1", target = GroceryTarget.Ingredient(1), name = "Chickpeas", amount = "1 can + 200 g", state = null,
                meals = emptyList(), notes = emptyList(), recipes = listOf("Chickpea curry"), inCart = false, bought = null,
                expanded = false, removal = GroceryRemoval.REMOVE, unitChoices = listOf("g", "kg"), defaultUnit = "g",
                editable = listOf(
                    EditableItem(5, null, 200.0, "g", null, null, listOf("g", "kg")),
                    EditableItem(6, null, 1.0, "can", "low sodium", "Chickpea curry", listOf("g", "can", "kg")),
                ),
            ),
            onSave = {},
            onDismiss = {},
        )
    }
}
