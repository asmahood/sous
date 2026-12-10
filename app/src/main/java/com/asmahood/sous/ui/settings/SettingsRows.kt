package com.asmahood.sous.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R

// Building blocks of the Settings screen. A section is a title over rows; each row is one
// setting. Add a setting by adding a row to a section, or a section to SettingsContent.

/** A titled group of settings rows. */
@Composable
internal fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp)
                .semantics { heading() },
        )
        content()
    }
}

/** A count changed with − and + buttons, kept within [range]; [valueText] is the count as shown. */
@Composable
internal fun StepperRow(
    label: String,
    value: Int,
    valueText: String,
    range: IntRange,
    onStep: (delta: Int) -> Unit,
    supporting: String? = null,
) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = supporting?.let { { Text(it) } },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onStep(-1) }, enabled = value > range.first) {
                    Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.settings_step_fewer, label))
                }
                val spoken = stringResource(R.string.settings_step_value, label, valueText)
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(min = 56.dp).semantics {
                        contentDescription = spoken
                        liveRegion = LiveRegionMode.Polite
                    },
                )
                IconButton(onClick = { onStep(1) }, enabled = value < range.last) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.settings_step_more, label))
                }
            }
        },
    )
}

/** A setting showing its [value]; tapping it opens a picker. */
@Composable
internal fun ValueRow(label: String, value: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(value) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

/** Opens another screen. */
@Composable
internal fun LinkRow(label: String, onClick: () -> Unit, supporting: String? = null) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = supporting?.let { { Text(it) } },
        trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}
