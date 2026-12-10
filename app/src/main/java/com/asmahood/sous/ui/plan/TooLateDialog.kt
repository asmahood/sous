package com.asmahood.sous.ui.plan

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.notifications.digest.marinateHoursText
import java.time.LocalDate

/**
 * Marinade [marinade], planned for [slot], needs [hours] h and it's already too late to start
 * it for that long (#15 AC5).
 */
data class TooLateUi(val marinade: String, val hours: Double, val slot: SlotRef)

/**
 * The too-late warning (#15 AC5): the meal can move to another day ([onMove]), take another
 * marinade ([onOtherMarinade]) or keep this one anyway ([onKeep], also on dismiss).
 */
@Composable
internal fun TooLateDialog(
    tooLate: TooLateUi,
    today: LocalDate,
    onMove: () -> Unit,
    onOtherMarinade: () -> Unit,
    onKeep: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.plan_too_late_title)) },
        text = {
            Text(
                stringResource(
                    R.string.plan_too_late_message,
                    tooLate.marinade,
                    marinateHoursText(tooLate.hours),
                    slotRefLabel(tooLate.slot, today),
                ),
            )
        },
        // Three choices: stacked, the way the dialog's buttons wrap anyway.
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onMove) { Text(stringResource(R.string.plan_too_late_move)) }
                TextButton(onClick = onOtherMarinade) { Text(stringResource(R.string.plan_too_late_other)) }
                TextButton(onClick = onKeep) { Text(stringResource(R.string.plan_too_late_keep)) }
            }
        },
    )
}
