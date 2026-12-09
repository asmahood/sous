package com.asmahood.sous.ui.plan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.MealType
import java.time.LocalDate

/**
 * Days of lunch and dinner slots under a header each ("Today", "Thu 10 Dec"). An open slot calls
 * [onPick]; a taken one is disabled and says what's there. Knows nothing of what is being planned,
 * so any flow that needs an empty slot can use it.
 */
@Composable
fun SlotPickerList(
    days: List<SlotChoiceDay>,
    today: LocalDate,
    onPick: (SlotRef) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(bottom = 16.dp),
) {
    LazyColumn(modifier, contentPadding = contentPadding) {
        days.forEach { day ->
            item(key = "day-${day.date}") {
                Text(
                    dayLabel(day.date, today),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                        .semantics { heading() },
                )
            }
            items(listOf(day.lunch, day.dinner), key = { "${it.ref.date}-${it.ref.mealType}" }) { choice ->
                SlotChoiceRow(choice, onPick)
            }
        }
    }
}

@Composable
private fun SlotChoiceRow(choice: SlotChoice, onPick: (SlotRef) -> Unit) {
    val type = stringResource(if (choice.ref.mealType == MealType.LUNCH) R.string.meal_type_lunch else R.string.meal_type_dinner)
    when (choice) {
        is SlotChoice.Open -> ListItem(
            headlineContent = { Text(type) },
            trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
            modifier = Modifier.clickable { onPick(choice.ref) },
        )
        is SlotChoice.Taken -> ListItem(
            headlineContent = { Text(type) },
            supportingContent = { Text(occupantText(choice.occupant), maxLines = 2, overflow = TextOverflow.Ellipsis) },
            // Merged so it reads as one disabled row: "Dinner, Garlic chicken with Rice, disabled".
            modifier = Modifier.alpha(DISABLED_ALPHA).semantics(mergeDescendants = true) { disabled() },
        )
    }
}

@Composable
private fun occupantText(occupant: Occupant): String = when (occupant) {
    is Occupant.Cook -> dishesText(occupant.dishes)
    is Occupant.Leftovers -> stringResource(R.string.slot_picker_leftovers, dishesText(occupant.dishes))
    Occupant.Skip -> stringResource(R.string.plan_skipped)
}

private const val DISABLED_ALPHA = 0.5f
