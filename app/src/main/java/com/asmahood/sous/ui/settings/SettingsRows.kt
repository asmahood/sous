package com.asmahood.sous.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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

/** A setting showing its [value]; tapping it opens a picker. Greyed out and inert unless [enabled]. */
@Composable
internal fun ValueRow(label: String, value: String, onClick: () -> Unit, enabled: Boolean = true) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(value) },
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).dimmedUnless(enabled),
    )
}

/** An on/off setting; the whole row toggles. Greyed out and inert unless [enabled]. */
@Composable
internal fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = supporting?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = Modifier
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .dimmedUnless(enabled),
    )
}

/** The disabled look for a row's text: Material's 38% content alpha. */
private fun Modifier.dimmedUnless(enabled: Boolean): Modifier = if (enabled) this else alpha(DISABLED_ALPHA)

private const val DISABLED_ALPHA = 0.38f

/** A setting picked as any number of [options] shown as chips under [label]; tapping a chip toggles it. */
@Composable
internal fun <T> ChipGroupRow(
    label: String,
    options: Collection<T>,
    selected: Set<T>,
    optionLabel: @Composable (T) -> String,
    onToggle: (T) -> Unit,
    supporting: String? = null,
) {
    Column {
        ListItem(
            headlineContent = { Text(label) },
            supportingContent = supporting?.let { { Text(it) } },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = option in selected,
                    onClick = { onToggle(option) },
                    label = { Text(optionLabel(option)) },
                )
            }
        }
    }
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
