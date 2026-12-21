package com.asmahood.sous.ui.week

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.ui.kitchen.UseByDatePickerDialog
import com.asmahood.sous.ui.plan.dayLabel
import com.asmahood.sous.ui.plan.dishesText
import com.asmahood.sous.ui.plan.shortDate
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate

/** What the setup screen can do. */
internal data class PlanWeekSetupActions(
    val onBack: () -> Unit = {},
    val onStartChange: (LocalDate) -> Unit = {},
    val onLengthChange: (Int) -> Unit = {},
    val onCookChange: (LocalDate, Boolean) -> Unit = { _, _ -> },
    val onPlan: () -> Unit = {},
)

/**
 * Plan my week's setup (#37 AC1), full screen: the days to plan, the dinners I can cook on them,
 * and what the plan already holds, kept. Plan builds the draft; [onBuilt] then opens it.
 */
@Composable
fun PlanWeekSetupScreen(
    onBack: () -> Unit,
    onBuilt: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlanWeekSetupViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnBuilt by rememberUpdatedState(onBuilt)
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                PlanWeekSetupEvent.Built -> currentOnBuilt()
                PlanWeekSetupEvent.Failed -> failed = true
            }
        }
    }
    PlanWeekSetupScreen(
        state = state,
        actions = PlanWeekSetupActions(
            onBack = onBack,
            onStartChange = viewModel::setStart,
            onLengthChange = viewModel::setLength,
            onCookChange = viewModel::setCook,
            onPlan = viewModel::plan,
        ),
        modifier = modifier,
        failed = failed,
        onFailedShown = { failed = false },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanWeekSetupScreen(
    state: PlanWeekSetupUiState,
    actions: PlanWeekSetupActions,
    modifier: Modifier = Modifier,
    failed: Boolean = false,
    onFailedShown: () -> Unit = {},
) {
    val ready = state as? PlanWeekSetupUiState.Ready
    val snackbarHostState = remember { SnackbarHostState() }
    if (failed) {
        val text = stringResource(R.string.plan_week_failed)
        LaunchedEffect(Unit) {
            snackbarHostState.showSnackbar(text, withDismissAction = true)
            onFailedShown()
        }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.plan_week_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        bottomBar = { if (ready != null) PlanBar(ready, actions.onPlan) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        if (ready == null) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            SetupList(ready, actions, Modifier.fillMaxSize().padding(innerPadding))
        }
    }
}

@Composable
private fun SetupList(state: PlanWeekSetupUiState.Ready, actions: PlanWeekSetupActions, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier, contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "days-title") { SectionTitle(stringResource(R.string.plan_week_days_section)) }
        item(key = "range") { RangeControls(state, actions) }
        item(key = "dinners-title") {
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp)) {
                HorizontalDivider(Modifier.padding(bottom = 8.dp))
                SectionTitle(stringResource(R.string.plan_week_dinners_section), Modifier)
                Text(
                    stringResource(R.string.plan_week_dinners_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(state.days, key = { it.date.toString() }) { day ->
            DayRow(day, state.today, enabled = !state.building, onCookChange = { actions.onCookChange(day.date, it) })
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
private fun RangeControls(state: PlanWeekSetupUiState.Ready, actions: PlanWeekSetupActions) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val enabled = !state.building
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.plan_week_starts), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            val label = dayLabel(state.start, state.today)
            val description = stringResource(R.string.plan_week_starts_description, label)
            OutlinedButton(
                onClick = { picking = true },
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = description },
            ) {
                Icon(painterResource(R.drawable.ic_calendar_month), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(label, modifier = Modifier.padding(start = 8.dp))
            }
        }
        LengthStepper(state.length, state.maxLength, enabled, actions.onLengthChange)
        val end = state.start.plusDays(state.length - 1L)
        Text(
            if (state.length == 1) shortDate(state.start) else stringResource(R.string.plan_week_range, shortDate(state.start), shortDate(end)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (picking) {
        UseByDatePickerDialog(
            initial = state.start,
            today = state.today,
            allowPast = false,
            onPick = {
                picking = false
                actions.onStartChange(it)
            },
            onDismiss = { picking = false },
            last = state.last,
        )
    }
}

@Composable
private fun LengthStepper(length: Int, maxLength: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    val label = stringResource(R.string.plan_week_length)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = { onChange(length - 1) }, enabled = enabled && length > 1) {
            Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.plan_week_length_fewer))
        }
        val spoken = pluralStringResource(R.plurals.plan_week_length_value, length, length)
        Text(
            length.toString(),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 40.dp).semantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
        )
        IconButton(onClick = { onChange(length + 1) }, enabled = enabled && length < maxLength) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.plan_week_length_more))
        }
    }
}

@Composable
private fun DayRow(day: SetupDay, today: LocalDate, enabled: Boolean, onCookChange: (Boolean) -> Unit) {
    val dinner = day.dinner
    val rowModifier = if (dinner is DinnerChoice.Open) {
        Modifier.toggleable(value = dinner.cook, enabled = enabled, role = Role.Switch, onValueChange = onCookChange)
    } else {
        Modifier.semantics(mergeDescendants = true) {}
    }
    Row(
        modifier = Modifier.fillMaxWidth().then(rowModifier).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(dayLabel(day.date, today), style = MaterialTheme.typography.bodyLarge)
            val dinnerText = when (dinner) {
                is DinnerChoice.Kept -> stringResource(R.string.plan_week_dinner_kept, keptText(dinner.slot))
                is DinnerChoice.Open -> stringResource(if (dinner.cook) R.string.plan_week_dinner_cook else R.string.plan_week_dinner_no_cook)
            }
            Text(
                dinnerText,
                style = MaterialTheme.typography.bodyMedium,
                color = if (dinner is DinnerChoice.Open && dinner.cook) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            day.lunch?.let { lunch ->
                Text(
                    stringResource(R.string.plan_week_lunch_kept, keptText(lunch)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (dinner is DinnerChoice.Open) {
            Switch(checked = dinner.cook, onCheckedChange = null, enabled = enabled)
        }
    }
}

@Composable
internal fun keptText(slot: KeptSlot): String = when (slot) {
    is KeptSlot.Cook -> dishesText(slot.dishes)
    is KeptSlot.Leftovers -> stringResource(R.string.plan_week_kept_leftovers, slot.dishes.firstOrNull().orEmpty())
    KeptSlot.Skipped -> stringResource(R.string.plan_skipped)
}

@Composable
private fun PlanBar(state: PlanWeekSetupUiState.Ready, onPlan: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val count = state.cookDinners.size
            Text(
                if (count == 0) {
                    stringResource(R.string.plan_week_no_dinners)
                } else {
                    pluralStringResource(R.plurals.plan_week_dinners_count, count, count)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Button(onClick = onPlan, enabled = state.canPlan, modifier = Modifier.fillMaxWidth()) {
                if (state.building) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.plan_week_planning), modifier = Modifier.padding(start = 8.dp))
                } else {
                    Text(stringResource(R.string.plan_week_plan))
                }
            }
        }
    }
}

@PreviewLightDark
@Composable
private fun PlanWeekSetupScreenPreview() {
    val today = LocalDate.of(2026, 12, 8)
    val days = (0L until 7L).map { offset ->
        val date = today.plusDays(offset)
        when (offset) {
            1L -> SetupDay(date, DinnerChoice.Kept(KeptSlot.Cook(listOf("Garlic chicken", "Rice"))))
            2L -> SetupDay(date, DinnerChoice.Kept(KeptSlot.Leftovers(listOf("Garlic chicken"))), KeptSlot.Leftovers(listOf("Garlic chicken")))
            4L -> SetupDay(date, DinnerChoice.Kept(KeptSlot.Skipped))
            else -> SetupDay(date, DinnerChoice.Open(cook = offset % 3 == 0L))
        }
    }
    SousTheme {
        PlanWeekSetupScreen(PlanWeekSetupUiState.Ready(today, today, 7, days), PlanWeekSetupActions())
    }
}
