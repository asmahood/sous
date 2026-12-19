package com.asmahood.sous.ui.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.stats.DateSpan
import com.asmahood.sous.engine.stats.PeriodVariety
import com.asmahood.sous.engine.stats.PeriodWaste
import com.asmahood.sous.engine.stats.StatsPeriod
import com.asmahood.sous.engine.stats.TrendDirection
import com.asmahood.sous.engine.stats.VarietySummary
import com.asmahood.sous.engine.stats.WasteSummary
import com.asmahood.sous.engine.stats.WasteTrend
import com.asmahood.sous.engine.stats.WastedIngredient
import com.asmahood.sous.ui.ingredient.formatAmount
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import kotlin.math.abs

/** The Stats screen (#48): waste for a week or month and cooking variety this month vs last. */
@Composable
fun StatsScreen(onBack: () -> Unit, modifier: Modifier = Modifier, viewModel: StatsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    StatsContent(state, onPeriodChange = viewModel::onPeriodChange, onBack = onBack, modifier = modifier)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatsContent(
    state: StatsUiState,
    onPeriodChange: (StatsPeriod) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.stats_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            WasteCard(state.period, state.waste, onPeriodChange)
            VarietyCard(state.variety)
        }
    }
}

@Composable
private fun WasteCard(period: StatsPeriod, section: StatsSection<WasteSummary>, onPeriodChange: (StatsPeriod) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PeriodSwitch(period, onPeriodChange)
            Text(
                stringResource(if (period == StatsPeriod.WEEK) R.string.stats_waste_heading_week else R.string.stats_waste_heading_month),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            when (section) {
                StatsSection.Loading -> SectionLoading()
                StatsSection.Empty -> EmptyText(
                    stringResource(if (period == StatsPeriod.WEEK) R.string.stats_waste_empty_week else R.string.stats_waste_empty_month),
                )
                is StatsSection.Content -> WasteFigures(section.summary)
            }
        }
    }
}

@Composable
private fun PeriodSwitch(period: StatsPeriod, onPeriodChange: (StatsPeriod) -> Unit) {
    val label = stringResource(R.string.stats_period_label)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().semantics { contentDescription = label }) {
        StatsPeriod.entries.forEachIndexed { index, value ->
            SegmentedButton(
                selected = value == period,
                onClick = { onPeriodChange(value) },
                shape = SegmentedButtonDefaults.itemShape(index, StatsPeriod.entries.size),
            ) {
                Text(
                    stringResource(if (value == StatsPeriod.WEEK) R.string.stats_period_week else R.string.stats_period_month),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun WasteFigures(summary: WasteSummary) {
    val week = summary.period == StatsPeriod.WEEK
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(wasteHeadline(summary.current), style = MaterialTheme.typography.headlineSmall)
        TrendLine(summary.trend, summary.previous, week)
    }
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            pluralStringResource(R.plurals.stats_saved, summary.current.saved, summary.current.saved),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(stringResource(R.string.stats_saved_detail), style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(if (week) R.string.stats_saved_previous_week else R.string.stats_saved_previous_month, summary.previous.saved),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (summary.mostWasted.isNotEmpty()) {
        HorizontalDivider()
        Text(stringResource(R.string.stats_most_wasted), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        summary.mostWasted.forEach { WastedRow(it) }
    }
}

@Composable
private fun wasteHeadline(waste: PeriodWaste): String {
    val items = pluralStringResource(R.plurals.stats_items, waste.items, waste.items)
    if (waste.leftoverPortions <= 0.0) return items
    val portions = pluralStringResource(
        R.plurals.stats_leftover_portions,
        if (waste.leftoverPortions == 1.0) 1 else 2,
        formatAmount(waste.leftoverPortions),
    )
    return stringResource(R.string.stats_items_and_portions, items, portions)
}

/** Which way waste moved, in words; the icon only repeats it. */
@Composable
private fun TrendLine(trend: WasteTrend, previous: PeriodWaste, week: Boolean) {
    val difference = formatAmount(abs(trend.difference))
    val before = formatAmount(previous.total)
    val (icon, text) = when (trend.direction) {
        TrendDirection.DOWN -> R.drawable.ic_expand_more to
            stringResource(if (week) R.string.stats_trend_down_week else R.string.stats_trend_down_month, difference, before)
        TrendDirection.UP -> R.drawable.ic_expand_less to
            stringResource(if (week) R.string.stats_trend_up_week else R.string.stats_trend_up_month, difference, before)
        TrendDirection.SAME -> R.drawable.ic_remove to
            stringResource(if (week) R.string.stats_trend_same_week else R.string.stats_trend_same_month)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun WastedRow(ingredient: WastedIngredient) {
    val separator = stringResource(R.string.stats_list_separator)
    val reasons = DiscardReason.entries
        .mapNotNull { reason -> ingredient.reasons[reason]?.let { reason to it } }
        .map { (reason, count) -> stringResource(R.string.stats_reason_count, reasonLabel(reason), count) }
        .joinToString(separator)
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(ingredient.name, style = MaterialTheme.typography.bodyLarge)
        val times = pluralStringResource(R.plurals.stats_thrown_out_times, ingredient.discards, ingredient.discards)
        Text(
            if (reasons.isEmpty()) times else times + separator + reasons,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun reasonLabel(reason: DiscardReason): String = stringResource(
    when (reason) {
        DiscardReason.EXPIRED -> R.string.item_detail_reason_expired
        DiscardReason.SPOILED -> R.string.item_detail_reason_spoiled
        DiscardReason.OTHER -> R.string.item_detail_reason_other
    },
)

@Composable
private fun VarietyCard(section: StatsSection<VarietySummary>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(stringResource(R.string.stats_variety_heading), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.stats_variety_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (section) {
                StatsSection.Loading -> SectionLoading()
                StatsSection.Empty -> EmptyText(stringResource(R.string.stats_variety_empty))
                is StatsSection.Content -> {
                    val current = section.summary.current
                    val previous = section.summary.previous
                    VarietyRow(stringResource(R.string.stats_variety_recipes), current.recipeCount, previous.recipeCount, current.recipes)
                    VarietyRow(stringResource(R.string.stats_variety_cuisines), current.cuisineCount, previous.cuisineCount, current.cuisines)
                    VarietyRow(
                        stringResource(R.string.stats_variety_proteins),
                        current.proteinCount,
                        previous.proteinCount,
                        current.proteins.map { proteinLabel(it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun VarietyRow(label: String, count: Int, previous: Int, names: List<String>) {
    val change = when {
        count > previous -> pluralStringResource(R.plurals.stats_variety_more, count - previous, count - previous)
        count < previous -> pluralStringResource(R.plurals.stats_variety_fewer, previous - count, previous - count)
        else -> stringResource(R.string.stats_variety_same)
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(count.toString(), style = MaterialTheme.typography.titleLarge)
        }
        Text(
            stringResource(R.string.stats_variety_last_month, previous) + stringResource(R.string.stats_list_separator) + change,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (names.isNotEmpty()) {
            Text(names.joinToString(", "), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun proteinLabel(protein: Protein): String = stringResource(
    when (protein) {
        Protein.CHICKEN -> R.string.protein_chicken
        Protein.TURKEY -> R.string.protein_turkey
        Protein.BEEF -> R.string.protein_beef
        Protein.PORK -> R.string.protein_pork
        Protein.LAMB -> R.string.protein_lamb
        Protein.FISH -> R.string.protein_fish
        Protein.SEAFOOD -> R.string.protein_seafood
        Protein.TOFU -> R.string.protein_tofu
        Protein.LEGUMES -> R.string.protein_legumes
        Protein.EGGS -> R.string.protein_eggs
        Protein.VEGETABLES -> R.string.protein_vegetables
        // Variety never lists NONE.
        Protein.NONE -> R.string.protein_not_a_protein
    },
)

@Composable
private fun SectionLoading() {
    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun EmptyText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@PreviewLightDark
@Composable
private fun StatsContentPreview() {
    val span = DateSpan(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 16))
    SousTheme {
        StatsContent(
            state = StatsUiState(
                period = StatsPeriod.WEEK,
                waste = StatsSection.Content(
                    WasteSummary(
                        period = StatsPeriod.WEEK,
                        current = PeriodWaste(span, items = 4, leftoverPortions = 1.5, saved = 3),
                        previous = PeriodWaste(span, items = 7, leftoverPortions = 1.0, saved = 1),
                        trend = WasteTrend(TrendDirection.DOWN, -2.5),
                        mostWasted = listOf(
                            WastedIngredient(1, "Spinach", 2, mapOf(DiscardReason.SPOILED to 2)),
                            WastedIngredient(2, "Milk", 1, mapOf(DiscardReason.EXPIRED to 1)),
                        ),
                    ),
                ),
                variety = StatsSection.Content(
                    VarietySummary(
                        current = PeriodVariety(span, listOf("Chicken tikka", "Tacos"), listOf("Indian", "Mexican"), listOf(Protein.CHICKEN, Protein.BEEF)),
                        previous = PeriodVariety(span, listOf("Tacos"), listOf("Mexican"), listOf(Protein.BEEF)),
                    ),
                ),
            ),
            onPeriodChange = {},
            onBack = {},
        )
    }
}
