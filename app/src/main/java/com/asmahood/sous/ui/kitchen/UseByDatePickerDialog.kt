package com.asmahood.sous.ui.kitchen

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.asmahood.sous.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Picks a use-by date, starting at [initial]. With [allowPast] false only [today] and later can be
 * picked (a new item); true allows earlier dates too (correcting an item bought a while ago).
 * [last], when set, is the latest date that can be picked (Plan my week's start, #372 AC3).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UseByDatePickerDialog(
    initial: LocalDate,
    today: LocalDate,
    allowPast: Boolean,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
    last: LocalDate? = null,
) {
    val todayMillis = today.toUtcMillis()
    val lastMillis = last?.toUtcMillis() ?: Long.MAX_VALUE
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = initial.toUtcMillis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
                (allowPast || utcTimeMillis >= todayMillis) && utcTimeMillis <= lastMillis

            override fun isSelectableYear(year: Int) =
                (allowPast || year >= today.year) && (last == null || year <= last.year)
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    pickerState.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                },
                enabled = pickerState.selectedDateMillis != null,
            ) { Text(stringResource(R.string.action_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    ) {
        DatePicker(state = pickerState)
    }
}

private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
