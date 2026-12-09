package com.asmahood.sous.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.plan.slotRefLabel
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate

/**
 * A missed meal (#40 AC4): "Garlic chicken with rice, planned for last night. Did you cook it?"
 * with **Cooked it** ([onCookedIt], the Mark as cooked review for the meal), **Move** and
 * **Remove**. Move and Remove wait while [busy].
 */
@Composable
internal fun MissedMealCard(
    meal: MissedMeal,
    today: LocalDate,
    busy: Boolean,
    onCookedIt: () -> Unit,
    onMove: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_history), contentDescription = null, modifier = Modifier.size(20.dp))
                Text(
                    stringResource(R.string.today_missed_label),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Text(dishesText(meal.dishes), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(R.string.today_missed_planned, slotRefLabel(meal.slot, today)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onRemove, enabled = !busy) { Text(stringResource(R.string.today_missed_remove)) }
                TextButton(onClick = onMove, enabled = !busy) { Text(stringResource(R.string.today_missed_move)) }
                FilledTonalButton(onClick = onCookedIt) { Text(stringResource(R.string.today_tonight_cooked_it)) }
            }
        }
    }
}

/** Remove's confirmation for missed meal [meal]: its leftovers slots go with it. */
@Composable
internal fun RemoveMissedDialog(meal: MissedMeal, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plan_remove_title, dishesText(meal.dishes))) },
        text = { Text(stringResource(R.string.plan_remove_message)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.today_missed_remove)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * The leftovers slots the day rollover marked eaten lately (#43 AC1), each with **Didn't eat**
 * ([onNotEaten], #43 AC4), which waits while [busy].
 */
@Composable
internal fun RolledLeftoversCard(
    rows: List<RolledLeftovers>,
    today: LocalDate,
    busy: Boolean,
    onNotEaten: (RolledLeftovers) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Text(
            text = stringResource(R.string.today_rolled_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp).semantics { heading() },
        )
        Column(Modifier.padding(bottom = 4.dp)) {
            rows.forEach { row ->
                val slot = slotRefLabel(row.slot, today)
                val name = dishesText(row.dishes)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, end = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(R.string.today_rolled_slot, slot),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val description = stringResource(R.string.today_rolled_not_eaten_description, name, slot)
                    TextButton(
                        onClick = { onNotEaten(row) },
                        enabled = !busy,
                        modifier = Modifier.semantics { contentDescription = description },
                    ) {
                        Text(stringResource(R.string.today_rolled_not_eaten))
                    }
                }
            }
        }
    }
}

private val previewToday: LocalDate = LocalDate.of(2026, 12, 8)

@PreviewLightDark
@Composable
private fun PastMealCardsPreview() {
    SousTheme {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MissedMealCard(
                MissedMeal(1, SlotRef(previewToday.minusDays(1), MealType.DINNER), listOf("Garlic chicken", "Rice")),
                previewToday,
                busy = false,
                onCookedIt = {},
                onMove = {},
                onRemove = {},
            )
            RolledLeftoversCard(
                listOf(
                    RolledLeftovers(SlotRef(previewToday.minusDays(2), MealType.DINNER), 2, listOf("Chili")),
                    RolledLeftovers(SlotRef(previewToday.minusDays(1), MealType.LUNCH), 3, listOf("Lentil soup")),
                ),
                previewToday,
                busy = false,
                onNotEaten = {},
            )
        }
    }
}
