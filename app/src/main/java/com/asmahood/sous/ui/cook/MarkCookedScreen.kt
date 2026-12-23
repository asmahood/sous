package com.asmahood.sous.ui.cook

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.ui.ingredient.locationLabel
import com.asmahood.sous.ui.kitchen.useByText
import com.asmahood.sous.ui.recipes.AskAiSeasoning
import com.asmahood.sous.ui.recipes.AskAiSeasoningHost
import com.asmahood.sous.ui.recipes.AskAiSeasoningViewModel
import com.asmahood.sous.ui.recipes.SeasoningChoiceRow
import com.asmahood.sous.ui.recipes.SeasoningPickerSheet
import com.asmahood.sous.ui.recipes.SubstituteChoices
import com.asmahood.sous.ui.recipes.SubstituteSheet
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * The Mark as cooked review (full-screen route). [onDone] closes it: after saving (the shell
 * offers the undo), when the meal turned out to be cooked or gone, or when the recipe is gone.
 */
@Composable
fun MarkCookedScreen(
    onClose: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MarkCookedViewModel = hiltViewModel(),
    askAiViewModel: AskAiSeasoningViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val canAskAi by askAiViewModel.available.collectAsStateWithLifecycle()
    AskAiSeasoningHost(askAiViewModel, onChoose = viewModel::onChooseSeasoning)
    val currentOnDone by rememberUpdatedState(onDone)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(state is MarkCookedUiState.Gone) {
        if (state !is MarkCookedUiState.Gone) return@LaunchedEffect
        lifecycle.withResumed {}
        currentOnDone()
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                MarkCookedEvent.Done -> {
                    lifecycle.withResumed {}
                    currentOnDone()
                }
                MarkCookedEvent.Replanned ->
                    launch { snackbarHostState.showSnackbar(resources.getString(R.string.cook_msg_replanned)) }
                MarkCookedEvent.SaveFailed ->
                    launch { snackbarHostState.showSnackbar(resources.getString(R.string.cook_msg_save_failed)) }
            }
        }
    }
    MarkCookedScreen(
        state = state,
        note = viewModel.note,
        actions = MarkCookedActions(
            onClose = onClose,
            onCookedChange = viewModel::onCookedChange,
            onEatenChange = viewModel::onEatenChange,
            onLeftoversChange = viewModel::onLeftoversChange,
            onToFreezerChange = viewModel::onToFreezerChange,
            onEditAmount = viewModel::onEditAmount,
            onAmountChange = viewModel::onAmountChange,
            onResetAmount = viewModel::onResetAmount,
            onDismissEdit = viewModel::onDismissEdit,
            onOptionalUsedChange = viewModel::onOptionalUsedChange,
            onStapleLevelChange = viewModel::onStapleLevelChange,
            onMadeAheadLevelChange = viewModel::onMadeAheadLevelChange,
            onOpenSwitch = viewModel::onOpenSwitch,
            onDismissSwitch = viewModel::onDismissSwitch,
            onOpenSeasoningPicker = viewModel::onOpenSeasoningPicker,
            onDismissSeasoningPicker = viewModel::onDismissSeasoningPicker,
            onChooseSeasoning = viewModel::onChooseSeasoning,
            onAskAi = if (canAskAi) askAiViewModel::open else null,
            onSwitchSubstitute = viewModel::onSwitchSubstitute,
            onConfirm = viewModel::onConfirm,
            onUseOtherSlot = viewModel::onUseOtherSlot,
            onDismissDialog = viewModel::onDismissDialog,
            onNoteChange = viewModel::onNoteChange,
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

internal data class MarkCookedActions(
    val onClose: () -> Unit = {},
    val onCookedChange: (Int) -> Unit = {},
    val onEatenChange: (Int) -> Unit = {},
    val onLeftoversChange: (Int) -> Unit = {},
    val onToFreezerChange: (Int) -> Unit = {},
    /** Opens the edit dialog for a line. */
    val onEditAmount: (Long) -> Unit = {},
    val onAmountChange: (Long, Double) -> Unit = { _, _ -> },
    val onResetAmount: (Long) -> Unit = {},
    val onDismissEdit: () -> Unit = {},
    val onOptionalUsedChange: (Long, Boolean) -> Unit = { _, _ -> },
    val onStapleLevelChange: (Long, Level?) -> Unit = { _, _ -> },
    /** Made-ahead batch [Long] is set to [Level] (Low or Out), or left as it is when null. */
    val onMadeAheadLevelChange: (Long, Level?) -> Unit = { _, _ -> },
    /** Opens line [Long]'s substitute sheet. */
    val onOpenSwitch: (Long) -> Unit = {},
    val onDismissSwitch: () -> Unit = {},
    /** Line [Long] uses substitution [Long], or the original when null. */
    val onSwitchSubstitute: (Long, Long?) -> Unit = { _, _ -> },
    val onConfirm: () -> Unit = {},
    val onUseOtherSlot: () -> Unit = {},
    val onDismissDialog: () -> Unit = {},
    /** The note for next time as typed. */
    val onNoteChange: (String) -> Unit = {},
    /** A dish's seasoning row (#389): opens the picker for it (its recipe id). */
    val onOpenSeasoningPicker: (Long) -> Unit = {},
    val onDismissSeasoningPicker: () -> Unit = {},
    /** The picker's choice: a seasoning's id, null for None this time. */
    val onChooseSeasoning: (Long?) -> Unit = {},
    /** Ask AI in the seasoning picker (#390); null hides it (no cloud AI set up). */
    val onAskAi: ((AskAiSeasoning) -> Unit)? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarkCookedScreen(
    state: MarkCookedUiState,
    actions: MarkCookedActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /** The note for next time as typed. */
    note: String = "",
) {
    val loaded = state as? MarkCookedUiState.Loaded
    loaded?.editing?.let { EditAmountDialog(it, actions) }
    loaded?.dialog?.let { CookDialogView(it, actions) }
    loaded?.switching?.let { lineId ->
        loaded.substitutes[lineId]?.let { choices ->
            SubstituteSheet(
                choices = choices,
                onChoose = { substitutionId -> actions.onSwitchSubstitute(lineId, substitutionId) },
                onDismiss = actions.onDismissSwitch,
            )
        }
    }
    loaded?.seasoningPicker?.let {
        SeasoningPickerSheet(it, onChoose = actions.onChooseSeasoning, onDismiss = actions.onDismissSeasoningPicker, onAskAi = actions.onAskAi)
    }
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            stringResource(if (loaded?.made == true) R.string.cook_title_made else R.string.cook_title),
                            modifier = Modifier.semantics { heading() },
                        )
                        loaded?.let {
                            Text(
                                it.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = actions.onClose) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.action_close))
                    }
                },
            )
        },
        bottomBar = {
            if (loaded != null) {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = actions.onConfirm,
                        enabled = !loaded.saving,
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    ) {
                        Text(stringResource(if (loaded.made) R.string.cook_confirm_made else R.string.cook_confirm))
                    }
                }
            }
        },
    ) { innerPadding ->
        if (loaded == null) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(innerPadding),
        ) {
            item(key = "portions") { Portions(loaded, actions) }
            if (loaded.seasonings.isNotEmpty()) {
                item(key = "seasonings") {
                    Column {
                        loaded.seasonings.forEach { seasoning ->
                            SeasoningChoiceRow(
                                kind = seasoning.kind,
                                name = seasoning.selectedName,
                                noneChosen = seasoning.noneChosen,
                                onOpen = { if (!loaded.saving) actions.onOpenSeasoningPicker(seasoning.baseId) },
                            )
                        }
                    }
                }
            }
            ingredients(loaded, actions)
            if (loaded.optional.isNotEmpty()) optional(loaded.optional, loaded.substitutes, actions)
            if (loaded.madeAhead.isNotEmpty()) madeAhead(loaded.madeAhead, actions)
            if (loaded.staples.isNotEmpty()) staples(loaded.staples, actions)
            if (loaded.notDeducted.isNotEmpty()) notDeducted(loaded.notDeducted, loaded.substitutes, actions)
            loaded.noteRecipe?.let { recipe ->
                item(key = "note") { NoteForNextTime(note, recipe, enabled = !loaded.saving, onChange = actions.onNoteChange) }
            }
        }
    }
}

// ---- Portions ----

@Composable
private fun Portions(state: MarkCookedUiState.Loaded, actions: MarkCookedActions) {
    val portions = state.portions
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // A snack or dessert is counted in servings made, and the rest go to the kitchen (#368).
        val made = state.made
        SectionTitle(stringResource(if (made) R.string.cook_servings_title else R.string.cook_portions_title))
        slotText(state)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Stepper(
            stringResource(if (made) R.string.cook_servings_made else R.string.cook_portions_cooked),
            portions.cooked,
            1,
            MarkCookedViewModel.MAX_PORTIONS,
            actions.onCookedChange,
        )
        if (portions.showLeftovers) {
            Stepper(stringResource(R.string.cook_portions_eaten), portions.eaten, 0, portions.cooked, actions.onEatenChange)
            Stepper(
                stringResource(if (made) R.string.cook_servings_left else R.string.cook_portions_leftovers),
                portions.leftovers,
                0,
                portions.cooked,
                actions.onLeftoversChange,
            )
            if (portions.leftovers > 0) {
                Stepper(stringResource(R.string.cook_portions_to_freezer), portions.toFreezer, 0, portions.leftovers, actions.onToFreezerChange)
                Text(
                    stringResource(R.string.cook_portions_split, portions.toFridge, portions.toFreezer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun slotText(state: MarkCookedUiState.Loaded): String? {
    if (!state.portions.showLeftovers) return stringResource(R.string.cook_made_ahead)
    state.madeKeepDays?.let { days -> return pluralStringResource(R.plurals.cook_made_hint, days, days) }
    val type = state.mealType ?: return null
    return stringResource(
        when {
            state.planned && type == MealType.LUNCH -> R.string.cook_slot_planned_lunch
            state.planned -> R.string.cook_slot_planned_dinner
            type == MealType.LUNCH -> R.string.cook_slot_lunch
            else -> R.string.cook_slot_dinner
        },
    )
}

@Composable
private fun Stepper(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = { onChange(value - 1) }, enabled = value > min) {
            Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.cook_portions_fewer, label))
        }
        val spoken = stringResource(R.string.cook_portions_value, label, value)
        Text(
            value.toString(),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 40.dp).semantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
        )
        IconButton(onClick = { onChange(value + 1) }, enabled = value < max) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.cook_portions_more, label))
        }
    }
}

// ---- Ingredients ----

private fun LazyListScope.ingredients(state: MarkCookedUiState.Loaded, actions: MarkCookedActions) {
    item(key = "ingredients-title") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionTitle(stringResource(R.string.cook_section_ingredients))
            Text(
                stringResource(if (state.lines.isEmpty()) R.string.cook_ingredients_none else R.string.cook_ingredients_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (state.reservedMeals.isNotEmpty()) {
        item(key = "reserved") { ReservedSummary(state.reservedMeals) }
    }
    items(state.lines, key = { "line-${it.key}" }) { line ->
        DeductLine(
            line,
            onClick = { actions.onEditAmount(line.lineId) },
            choices = state.substitutes[line.lineId],
            onSwitch = { actions.onOpenSwitch(line.lineId) },
        )
    }
}

/** Other planned meals' stock is being taken: say so, and that they'll be short (#40 AC3). Confirm still saves. */
@Composable
private fun ReservedSummary(meals: List<ReservedMealView>) {
    Surface(
        color = MaterialTheme.extendedColors.warning.colorContainer,
        contentColor = MaterialTheme.extendedColors.warning.onColorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(12.dp)) {
            Icon(painterResource(R.drawable.ic_error), contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                if (meals.size == 1) {
                    stringResource(R.string.cook_reserved_summary_one, reservedMealText(meals.single()))
                } else {
                    stringResource(R.string.cook_reserved_summary_many, meals.size)
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun DeductLine(
    line: DeductLineView,
    onClick: () -> Unit,
    used: Boolean = true,
    choices: SubstituteChoices? = null,
    onSwitch: () -> Unit = {},
    trailing: @Composable (() -> Unit)? = null,
) {
    // The line's substitutes are offered on its first row only.
    val lineChoices = choices?.takeIf { line.firstOfLine }
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth().clickable(enabled = used, onClick = onClick),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Text(line.text, style = MaterialTheme.typography.bodyLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val substitute = line.substituteFor?.let { original ->
                    val name = if (used) line.name else sentenceName(line.name)
                    stringResource(R.string.cook_substitute_amount, stringResource(R.string.cook_substitute_for, name, original), line.amount)
                }
                val amount = when {
                    used -> substitute ?: stringResource(R.string.cook_line_amount, line.amount)
                    else -> stringResource(R.string.cook_optional_would_use, substitute ?: line.amount)
                }
                Text(
                    amount,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (used) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (line.edited) {
                    Text(
                        " · " + stringResource(R.string.cook_edited),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (used) {
                    Icon(
                        painterResource(R.drawable.ic_edit),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp).size(16.dp),
                    )
                }
                if (lineChoices != null && !lineChoices.originalChosen) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onSwitch, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text(stringResource(R.string.recipe_substitute_switch))
                    }
                }
            }
            line.substituteNote?.let { note ->
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (line.allocations.isEmpty() && line.short != null && used) {
                Text(
                    stringResource(R.string.cook_none_in_stock),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            line.allocations.forEach { Allocation(it) }
            if (used) {
                line.reserved.forEach { use ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painterResource(R.drawable.ic_error),
                            contentDescription = null,
                            tint = MaterialTheme.extendedColors.warning.color,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            stringResource(R.string.cook_line_reserved, sentenceName(line.name), reservedMealText(use.meal), use.amount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.extendedColors.warning.color,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
                line.short?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painterResource(R.drawable.ic_error),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            stringResource(R.string.cook_short, it),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }
            if (lineChoices != null && lineChoices.originalChosen) SubstituteAvailable(lineChoices, onSwitch)
        }
        trailing?.invoke()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Allocation(allocation: AllocationView) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        val parts = listOfNotNull(
            allocation.amount,
            locationLabel(allocation.location),
            allocation.useBy?.takeIf { allocation.source != AllocationSourceView.Expired }?.let { useByText(it) },
        )
        Text(
            "• " + parts.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (allocation.source) {
            AllocationSourceView.Expired -> Flag(
                stringResource(R.string.cook_allocation_expired),
                MaterialTheme.colorScheme.errorContainer,
                MaterialTheme.colorScheme.onErrorContainer,
            )
            is AllocationSourceView.OtherMeal -> Flag(
                stringResource(R.string.cook_allocation_reserved),
                MaterialTheme.extendedColors.warning.colorContainer,
                MaterialTheme.extendedColors.warning.onColorContainer,
            )
            AllocationSourceView.Free -> Unit
        }
        if (allocation.location == Location.FREEZER) {
            Flag(
                stringResource(R.string.cook_allocation_frozen),
                MaterialTheme.colorScheme.secondaryContainer,
                MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        if (allocation.opens) {
            Flag(
                stringResource(R.string.cook_allocation_opens),
                MaterialTheme.colorScheme.surfaceContainerHighest,
                MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Flag(text: String, container: Color, content: Color) {
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.small) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

// ---- Optional, staples, not deducted ----

private fun LazyListScope.optional(lines: List<OptionalLineView>, substitutes: Map<Long, SubstituteChoices>, actions: MarkCookedActions) {
    item(key = "optional-title") { SectionTitle(stringResource(R.string.cook_section_optional)) }
    items(lines, key = { "optional-${it.line.key}" }) { optional ->
        val usedLabel = stringResource(R.string.cook_optional_used)
        DeductLine(
            optional.line,
            onClick = { actions.onEditAmount(optional.line.lineId) },
            used = optional.used,
            choices = substitutes[optional.line.lineId],
            onSwitch = { actions.onOpenSwitch(optional.line.lineId) },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(start = 8.dp)) {
                Switch(
                    checked = optional.used,
                    onCheckedChange = { actions.onOptionalUsedChange(optional.line.lineId, it) },
                    modifier = Modifier.semantics { contentDescription = "$usedLabel: ${optional.line.name}" },
                )
                Text(usedLabel, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private fun LazyListScope.staples(staples: List<StapleView>, actions: MarkCookedActions) {
    item(key = "staples-title") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionTitle(stringResource(R.string.cook_section_staples))
            Text(
                stringResource(R.string.cook_staples_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    items(staples, key = { "staple-${it.ingredientId}" }) { staple -> Staple(staple, actions) }
}

@Composable
private fun Staple(staple: StapleView, actions: MarkCookedActions) {
    LevelRow(
        name = staple.name,
        status = staple.current?.let { stringResource(R.string.cook_staple_now, levelLabel(it)) }
            ?: stringResource(R.string.cook_staple_not_in_stock),
        current = staple.current,
        chosen = staple.chosen,
        onChange = { actions.onStapleLevelChange(staple.ingredientId, it) },
    )
}

private fun LazyListScope.madeAhead(batches: List<MadeAheadView>, actions: MarkCookedActions) {
    item(key = "made-ahead-title") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionTitle(stringResource(R.string.cook_section_made_ahead))
            Text(
                stringResource(R.string.cook_made_ahead_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    items(batches, key = { "made-ahead-${it.batchId}" }) { batch ->
        LevelRow(
            name = batch.name,
            status = stringResource(R.string.cook_made_ahead_now, levelLabel(batch.current)),
            current = batch.current,
            chosen = batch.chosen,
            onChange = { actions.onMadeAheadLevelChange(batch.batchId, it) },
        )
    }
}

/**
 * A level-tracked item at [current] (null: none in stock) with Low and Out chips: tapping one
 * selects it, tapping the selected one clears it ([onChange] gets null, leaving the level as it is).
 */
@Composable
private fun LevelRow(name: String, status: String, current: Level?, chosen: Level?, onChange: (Level?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = when (current) {
                    null, Level.OUT -> MaterialTheme.colorScheme.error
                    Level.LOW -> MaterialTheme.extendedColors.warning.color
                    Level.FULL -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        if (current != null) {
            listOf(Level.LOW, Level.OUT).forEach { level ->
                val selected = chosen == level
                FilterChip(
                    selected = selected,
                    onClick = { onChange(if (selected) null else level) },
                    label = { Text(levelLabel(level)) },
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

private fun LazyListScope.notDeducted(lines: List<NotDeductedView>, substitutes: Map<Long, SubstituteChoices>, actions: MarkCookedActions) {
    item(key = "not-deducted-title") { SectionTitle(stringResource(R.string.cook_section_not_deducted)) }
    items(lines.withIndex().toList(), key = { "skipped-${it.index}" }) { (_, line) ->
        val choices = substitutes[line.lineId]
        val onSwitch = { actions.onOpenSwitch(line.lineId) }
        Column {
            Text(line.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val reason = stringResource(if (line.toTaste) R.string.cook_to_taste else R.string.cook_unconverted)
                val substitute = line.substitute?.let { stringResource(R.string.cook_substitute_for, it, line.substituteFor.orEmpty()) }
                Text(
                    substitute?.let { stringResource(R.string.cook_substitute_amount, it, sentenceName(reason)) } ?: reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (choices != null && !choices.originalChosen) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onSwitch, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text(stringResource(R.string.recipe_substitute_switch))
                    }
                }
            }
            if (choices != null && choices.originalChosen) SubstituteAvailable(choices, onSwitch)
        }
    }
}

/** A line on the original by choice, with a substitute in stock: say so, and offer the sheet. */
@Composable
private fun SubstituteAvailable(choices: SubstituteChoices, onSwitch: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.recipe_substitute_available, choices.options.first().names),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false),
        )
        TextButton(onClick = onSwitch, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(stringResource(R.string.recipe_substitute_switch))
        }
    }
}

// ---- Note ----

/** The optional note for next time (#45 AC1), saved to [recipe]'s cook notes with the cook. */
@Composable
private fun NoteForNextTime(note: String, recipe: String, enabled: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = note,
        onValueChange = onChange,
        enabled = enabled,
        label = { Text(stringResource(R.string.cook_note_label)) },
        placeholder = { Text(stringResource(R.string.note_hint)) },
        supportingText = { Text(stringResource(R.string.cook_note_supporting, recipe)) },
        minLines = 2,
        maxLines = 6,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth().testTag(COOK_NOTE_TAG),
    )
}

/** The note for next time's test tag. */
internal const val COOK_NOTE_TAG = "cookNote"

// ---- Dialogs ----

@Composable
private fun EditAmountDialog(edit: EditAmountView, actions: MarkCookedActions) {
    var text by rememberSaveable(edit.lineId) { mutableStateOf(plainNumber(edit.amount)) }
    val amount = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
    AlertDialog(
        onDismissRequest = actions.onDismissEdit,
        title = { Text(stringResource(R.string.cook_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(edit.text, style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.cook_edit_amount)) },
                    suffix = edit.unit.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
                    isError = amount == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Text(
                    stringResource(R.string.cook_edit_recipe, edit.recipeAmountText),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { actions.onResetAmount(edit.lineId) }) {
                    Text(stringResource(R.string.cook_edit_reset))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { amount?.let { actions.onAmountChange(edit.lineId, it) } }, enabled = amount != null) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissEdit) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun CookDialogView(dialog: CookDialog, actions: MarkCookedActions) {
    when (dialog) {
        is CookDialog.SlotTaken -> AlertDialog(
            onDismissRequest = actions.onDismissDialog,
            title = { Text(stringResource(R.string.cook_slot_taken_title, mealTypeLower(dialog.taken))) },
            text = { Text(stringResource(R.string.cook_slot_taken_body, mealTypeLower(dialog.taken), mealTypeLower(dialog.other))) },
            confirmButton = {
                TextButton(onClick = actions.onUseOtherSlot) {
                    Text(stringResource(R.string.cook_slot_taken_confirm, mealTypeLower(dialog.other)))
                }
            },
            dismissButton = { TextButton(onClick = actions.onDismissDialog) { Text(stringResource(R.string.action_cancel)) } },
        )
        CookDialog.NoFreeSlot, CookDialog.AlreadyCooked, CookDialog.MealNotFound -> AlertDialog(
            onDismissRequest = actions.onDismissDialog,
            text = {
                Text(
                    stringResource(
                        when (dialog) {
                            CookDialog.AlreadyCooked -> R.string.cook_already_cooked
                            CookDialog.MealNotFound -> R.string.cook_meal_not_found
                            else -> R.string.cook_no_free_slot
                        },
                    ),
                )
            },
            confirmButton = { TextButton(onClick = actions.onDismissDialog) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

// ---- Helpers ----

@Composable
private fun SectionTitle(text: String) {
    Column {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        HorizontalDivider(Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun levelLabel(level: Level): String = stringResource(
    when (level) {
        Level.FULL -> R.string.level_full
        Level.LOW -> R.string.level_low
        Level.OUT -> R.string.level_out
    },
)

/** An ingredient's name mid-sentence: "Chicken" reads "chicken", but "BBQ sauce" stays as it is. */
internal fun sentenceName(name: String): String =
    if (name.length > 1 && name[1].isUpperCase()) name else name.replaceFirstChar { it.lowercase() }

/** [value] for the edit field: up to 2 decimals, no trailing zeros. */
internal fun plainNumber(value: Double): String =
    BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

// ---- Previews ----

private val previewMeal = ReservedMealView(mealId = 9, date = LocalDate.of(2026, 12, 11), daysAway = 3, mealType = MealType.DINNER, name = "Tray bake")

private val previewState = MarkCookedUiState.Loaded(
    title = "Chicken stew",
    mealType = MealType.DINNER,
    planned = false,
    portions = PortionsView(cooked = 6, eaten = 4, leftovers = 2, toFreezer = 1, showLeftovers = true),
    lines = listOf(
        DeductLineView(
            lineId = 1,
            name = "Chicken thighs",
            text = "900 g chicken thighs",
            amount = "900 g",
            edited = false,
            allocations = listOf(
                AllocationView("600 g", Location.FRIDGE, UseByLabel.of(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 8)), AllocationSourceView.Free, false),
                AllocationView(
                    "300 g",
                    Location.FREEZER,
                    null,
                    AllocationSourceView.OtherMeal(previewMeal),
                    true,
                ),
            ),
            short = null,
            reserved = listOf(ReservedUseView(previewMeal, "300 g")),
        ),
        DeductLineView(
            lineId = 2,
            name = "Canned tomatoes",
            text = "3 canned tomatoes",
            amount = "2",
            edited = true,
            allocations = listOf(AllocationView("1", Location.PANTRY, null, AllocationSourceView.Expired, false)),
            short = "1",
        ),
    ),
    optional = listOf(
        OptionalLineView(
            DeductLineView(3, "Sour cream", "100 ml sour cream (optional)", "100 ml", false, emptyList(), "100 ml"),
            used = false,
        ),
    ),
    staples = listOf(
        StapleView(10, "Salt", Level.FULL, null),
        StapleView(11, "Olive oil", Level.LOW, Level.OUT),
        StapleView(12, "Cumin", null, null),
    ),
    notDeducted = listOf(NotDeductedView("Pepper, to taste", toTaste = true)),
)

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Light", uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun MarkCookedScreenPreview() {
    SousTheme {
        MarkCookedScreen(state = previewState, actions = MarkCookedActions())
    }
}
