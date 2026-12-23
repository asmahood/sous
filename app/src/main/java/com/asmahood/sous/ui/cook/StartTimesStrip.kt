package com.asmahood.sous.ui.cook

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

/**
 * The Start times strip (#395): when the meal is ready ("Ready at 7:00 PM", or "Ready about" when
 * the eat time couldn't be met) with Change, then each dish's start, earliest first: "now", or its
 * clock time with a countdown. A dish with no times asks how long it takes. Tapping a dish opens
 * its minutes; Change opens a time picker for the eat time.
 */
@Composable
internal fun StartTimesStrip(
    startTimes: StartTimesView,
    now: Instant,
    zone: ZoneId,
    onEatAtChange: (LocalTime) -> Unit,
    onDishMinutesChange: (Long, Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pickingEatAt by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_schedule), contentDescription = null)
                val ready = formatClock(startTimes.readyAt, zone)
                Text(
                    stringResource(if (startTimes.shifted) R.string.cook_mode_ready_about else R.string.cook_mode_ready_at, ready),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(onClick = { pickingEatAt = true }) { Text(stringResource(R.string.cook_mode_ready_change)) }
            }
            startTimes.dishes.forEach { row -> StartRow(row, now, zone, onClick = { editing = row.recipeId }) }
        }
    }
    if (pickingEatAt) {
        EatAtPicker(
            initial = startTimes.eatAt.atZone(zone).toLocalTime(),
            onPick = {
                pickingEatAt = false
                onEatAtChange(it)
            },
            onDismiss = { pickingEatAt = false },
        )
    }
    editing?.let { id -> startTimes.of(id) }?.let { row ->
        DishMinutesDialog(
            row = row,
            onSave = {
                editing = null
                onDishMinutesChange(row.recipeId, it)
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun StartRow(row: StartTimeRow, now: Instant, zone: ZoneId, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp, horizontal = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            row.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            if (row.unknown) stringResource(R.string.cook_mode_start_how_long, row.name) else startText(row.startAt, now, zone),
            style = MaterialTheme.typography.bodyLarge,
            color = if (row.unknown) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.4f, fill = false),
        )
    }
}

/** "now" once [startAt] has come, else "6:30 PM (in 28 min)". */
@Composable
private fun startText(startAt: Instant, now: Instant, zone: ZoneId): String {
    if (!startAt.isAfter(now)) return stringResource(R.string.cook_mode_start_now)
    return stringResource(R.string.cook_mode_start_at, formatClock(startAt, zone), inText(Duration.between(now, startAt)))
}

/** "in 28 min", or "in 1 h 5 min" from an hour; rounded up to the minute. */
@Composable
private fun inText(remaining: Duration): String {
    val minutes = (remaining.toSeconds() + 59) / 60
    return if (minutes >= 60) {
        stringResource(R.string.cook_mode_start_in_hours, minutes / 60, minutes % 60)
    } else {
        stringResource(R.string.cook_mode_start_in_minutes, minutes)
    }
}

/** "7:30 PM", or "19:30" on a 24-hour device. */
@Composable
internal fun formatClock(at: Instant, zone: ZoneId): String {
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "H:mm" else "h:mm a"
    return at.atZone(zone).format(DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0]))
}

/**
 * The time on [clock], moved on at each minute (and at once when [clock] changes), for the
 * strip's countdowns and the Later tabs.
 */
@Composable
internal fun rememberMinuteTicks(clock: Clock): Instant {
    var now by remember { mutableStateOf(clock.instant()) }
    LaunchedEffect(clock) {
        while (true) {
            now = clock.instant()
            delay(MINUTE_MILLIS - now.toEpochMilli().mod(MINUTE_MILLIS))
        }
    }
    return now
}

private const val MINUTE_MILLIS = 60_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EatAtPicker(initial: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(LocalContext.current))
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cook_mode_eat_at_title)) },
        confirmButton = { TextButton(onClick = { onPick(LocalTime.of(state.hour, state.minute)) }) { Text(stringResource(R.string.action_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    ) {
        TimePicker(state)
    }
}

/**
 * How long [row]'s dish takes, for this meal only: prefilled with its minutes. Save takes 0 to a
 * day's minutes; Use recipe time drops minutes entered before.
 */
@Composable
private fun DishMinutesDialog(row: StartTimeRow, onSave: (Int?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(row.minutes?.toString().orEmpty()) }
    val minutes = text.trim().toIntOrNull()?.takeIf { it in 0..CookModeViewModel.MAX_DISH_MINUTES }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cook_mode_start_how_long, row.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(R.string.cook_mode_minutes_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text(
                    stringResource(if (row.madeAhead && !row.edited) R.string.cook_mode_minutes_reheat else R.string.cook_mode_minutes_this_meal),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(minutes) }, enabled = minutes != null) { Text(stringResource(R.string.cook_mode_minutes_save)) }
        },
        dismissButton = {
            Row {
                if (row.edited) {
                    TextButton(onClick = { onSave(null) }) { Text(stringResource(R.string.cook_mode_minutes_use_recipe)) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}
