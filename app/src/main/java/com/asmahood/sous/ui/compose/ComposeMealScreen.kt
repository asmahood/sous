package com.asmahood.sous.ui.compose

import androidx.activity.compose.BackHandler
import android.text.format.DateFormat
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.compose.ComposedMeal
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.ui.plan.dayLabel
import com.asmahood.sous.ui.recipes.AskAiSeasoning
import com.asmahood.sous.ui.recipes.AskAiSeasoningHost
import com.asmahood.sous.ui.recipes.AskAiSeasoningViewModel
import com.asmahood.sous.ui.recipes.RecipeBucketBadge
import com.asmahood.sous.ui.recipes.SeasoningPickerSheet
import com.asmahood.sous.ui.recipes.SeasoningChoiceRow
import com.asmahood.sous.ui.recipes.words
import com.asmahood.sous.ui.suggest.ReasonChips
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate

/**
 * Compose a meal (#34 AC1-AC5): start from a cuisine or a main, then the meal with its sides, its
 * rub or marinade, one portion count and its combined bucket. [onCookNow] (cook mode, with when to
 * eat when there's an eat time, #394), [onStraightToReview] (Mark cooked, for a meal already
 * cooked) and [onAddToPlan] get the meal as composed.
 */
@Composable
fun ComposeMealScreen(
    onClose: () -> Unit,
    onCookNow: (ComposedMeal, eatAt: Instant?) -> Unit,
    onAddToPlan: (ComposedMeal) -> Unit,
    modifier: Modifier = Modifier,
    onStraightToReview: (ComposedMeal) -> Unit = {},
    viewModel: ComposeMealViewModel = hiltViewModel(),
    askAiViewModel: AskAiSeasoningViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val canAskAi by askAiViewModel.available.collectAsStateWithLifecycle()
    AskAiSeasoningHost(askAiViewModel, onChoose = viewModel::onChooseSeasoning)
    ComposeMealScreen(
        state = state,
        actions = ComposeMealActions(
            onClose = onClose,
            onPickCuisine = viewModel::onPickCuisine,
            onMainQueryChange = viewModel::onMainQueryChange,
            onPickMain = viewModel::onPickMain,
            onClearMain = viewModel::onClearMain,
            onToggleSide = viewModel::onToggleSide,
            onPortionsChange = viewModel::onPortionsChange,
            onOpenSeasoningPicker = viewModel::onOpenSeasoningPicker,
            onDismissSeasoningPicker = viewModel::onDismissSeasoningPicker,
            onChooseSeasoning = viewModel::onChooseSeasoning,
            onAskAi = if (canAskAi) askAiViewModel::open else null,
            onCookNow = { meal -> onCookNow(meal, viewModel.eatAtInstant()) },
            onEatAtChange = viewModel::onEatAtChange,
            onOpenEatAtSheet = viewModel::onOpenEatAtSheet,
            onDismissEatAtSheet = viewModel::onDismissEatAtSheet,
            onStraightToReview = onStraightToReview,
            onAddToPlan = onAddToPlan,
        ),
        modifier = modifier,
    )
}

internal data class ComposeMealActions(
    val onClose: () -> Unit = {},
    /** A cuisine to compose from, or null for any. */
    val onPickCuisine: (cuisineId: Long?) -> Unit = {},
    val onMainQueryChange: (String) -> Unit = {},
    val onPickMain: (recipeId: Long) -> Unit = {},
    /** Back to the mains. */
    val onClearMain: () -> Unit = {},
    val onToggleSide: (recipeId: Long) -> Unit = {},
    val onPortionsChange: (Int) -> Unit = {},
    /** Opens the seasoning picker for the main or a side, by recipe id. */
    val onOpenSeasoningPicker: (baseId: Long) -> Unit = {},
    val onDismissSeasoningPicker: () -> Unit = {},
    val onChooseSeasoning: (recipeId: Long?) -> Unit = {},
    /** Ask AI in the seasoning picker (#390); null hides it (no cloud AI set up). */
    val onAskAi: ((AskAiSeasoning) -> Unit)? = null,
    /** Cook now or Start cooking: cook mode for the meal, at the eat time chosen when there's one. */
    val onCookNow: (ComposedMeal) -> Unit = {},
    /** Chooses when to eat (#394); false when the time isn't later today, and it stays as it was. */
    val onEatAtChange: (EatAt) -> Boolean = { true },
    /** The usual Compose's Cook now, with an eat time to choose: the sheet asking when to eat. */
    val onOpenEatAtSheet: () -> Unit = {},
    val onDismissEatAtSheet: () -> Unit = {},
    /** The overflow's Straight to review: Mark cooked for the meal, skipping cook mode. */
    val onStraightToReview: (ComposedMeal) -> Unit = {},
    val onAddToPlan: (ComposedMeal) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ComposeMealScreen(state: ComposeMealUiState, actions: ComposeMealActions, modifier: Modifier = Modifier) {
    val ready = state as? ComposeMealUiState.Ready
    // Back from the meal returns to the mains; the close button leaves the screen.
    BackHandler(enabled = ready?.main != null && ready.seasoningPicker == null && !ready.eatAtSheetOpen, onBack = actions.onClearMain)

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.compose_meal_title), modifier = Modifier.semantics { heading() })
                        if (ready != null) {
                            Text(
                                slotTitle(ready.slot, ready.today),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = actions.onClose) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.action_close))
                    }
                },
                actions = { if (ready?.main != null) ComposeMenu(ready.composed, actions.onStraightToReview) },
            )
        },
        bottomBar = { if (ready?.main != null) BottomActions(ready, actions) },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            ComposeMealUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is ComposeMealUiState.Ready -> LazyColumn(contentModifier) {
                item(key = "cuisines") { CuisineChips(state.cuisines, actions.onPickCuisine) }
                val main = state.main
                if (main == null) startItems(state, actions) else mealItems(state, main, actions)
            }
        }
    }
    ready?.seasoningPicker?.let {
        SeasoningPickerSheet(
            it,
            onChoose = actions.onChooseSeasoning,
            onDismiss = actions.onDismissSeasoningPicker,
            onAskAi = actions.onAskAi,
        )
    }
    if (ready != null && ready.eatAtSheetOpen) ready.composed?.let { EatAtSheet(ready.eatAt, it, actions) }
}

/** "Tonight · Dinner", "Fri 11 Dec · Lunch". */
@Composable
private fun slotTitle(slot: SlotRef, today: LocalDate): String = stringResource(
    R.string.plan_detail_title,
    dayLabel(slot.date, today),
    stringResource(if (slot.mealType == MealType.LUNCH) R.string.meal_type_lunch else R.string.meal_type_dinner),
)

@Composable
private fun CuisineChips(cuisines: List<CuisineUi>, onPick: (Long?) -> Unit) {
    val listState = rememberLazyListState()
    // Item 0 is "Any cuisine"; a chosen cuisine (from the route, say) is scrolled into view.
    val selectedIndex = cuisines.indexOfFirst { it.selected } + 1
    LaunchedEffect(selectedIndex, cuisines.size) {
        val visible = listState.layoutInfo.visibleItemsInfo
        val info = visible.firstOrNull { it.index == selectedIndex }
        val fullyVisible = info != null && info.offset >= 0 && info.offset + info.size <= listState.layoutInfo.viewportEndOffset
        if (!fullyVisible) listState.animateScrollToItem(selectedIndex)
    }
    Column {
        SectionLabel(stringResource(R.string.compose_meal_cuisine))
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "any") {
                FilterChip(
                    selected = selectedIndex == 0,
                    onClick = { onPick(null) },
                    label = { Text(stringResource(R.string.compose_meal_any_cuisine)) },
                )
            }
            items(cuisines, key = { it.id }) { cuisine ->
                FilterChip(
                    selected = cuisine.selected,
                    // Tapping the chosen cuisine again goes back to any.
                    onClick = { onPick(if (cuisine.selected) null else cuisine.id) },
                    label = { Text(cuisine.name) },
                )
            }
        }
    }
}

// ---- Start: the mains ----

private fun LazyListScope.startItems(state: ComposeMealUiState.Ready, actions: ComposeMealActions) {
    val cuisine = state.cuisines.firstOrNull { it.selected }?.name
    item(key = "search") {
        OutlinedTextField(
            value = state.mainQuery,
            onValueChange = actions.onMainQueryChange,
            placeholder = { Text(stringResource(R.string.compose_meal_search_mains)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    item(key = "mainsLabel") {
        SectionLabel(cuisine?.let { stringResource(R.string.compose_meal_mains_of, it) } ?: stringResource(R.string.compose_meal_mains))
    }
    if (state.mains.isEmpty()) {
        item(key = "noMains") {
            val query = state.mainQuery.trim()
            EmptyText(
                when {
                    query.isNotEmpty() -> stringResource(R.string.compose_meal_no_mains_match, query)
                    cuisine != null -> stringResource(R.string.compose_meal_no_mains_of, cuisine)
                    else -> stringResource(R.string.compose_meal_no_mains)
                },
            )
        }
    }
    items(state.mains, key = { "main-${it.id}" }) { main ->
        ListItem(
            headlineContent = { Text(main.name) },
            supportingContent = if (main.reasons.isEmpty()) null else ({ ReasonChips(main.reasons, Modifier.padding(top = 4.dp)) }),
            trailingContent = { RecipeBucketBadge(main.bucket) },
            modifier = Modifier.clickable(onClick = { actions.onPickMain(main.id) }),
        )
    }
}

// ---- The meal ----

private fun LazyListScope.mealItems(state: ComposeMealUiState.Ready, main: ComposedDishUi, actions: ComposeMealActions) {
    item(key = "main") {
        SectionLabel(stringResource(R.string.compose_meal_main))
        ListItem(
            headlineContent = { Text(main.name, style = MaterialTheme.typography.titleMedium) },
            supportingContent = state.cuisines.firstOrNull { it.selected }?.takeIf { state.mainOffCuisine }?.let { cuisine ->
                { Text(stringResource(R.string.compose_meal_off_cuisine, cuisine.name), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    main.bucket?.let { RecipeBucketBadge(it) }
                    TextButton(onClick = actions.onClearMain) { Text(stringResource(R.string.compose_meal_change_main)) }
                }
            },
        )
    }
    state.seasoning?.let { seasoning ->
        item(key = "seasoning") { SeasoningRow(seasoning) { actions.onOpenSeasoningPicker(seasoning.baseId) } }
    }
    item(key = "portions") { Portions(state.portions, actions.onPortionsChange) }
    // Cooked now (#394): when to eat, once there's a side to time with the main.
    if (state.cookNow && state.eatAtShown) {
        item(key = "eatAt") {
            Column {
                SectionLabel(stringResource(R.string.compose_meal_eat_at))
                EatAtChoices(state.eatAt, actions.onEatAtChange, Modifier.padding(horizontal = 16.dp))
            }
        }
    }

    if (state.chosenSides.isNotEmpty()) {
        item(key = "chosenLabel") { SectionLabel(stringResource(R.string.compose_meal_in_meal)) }
        // A chosen side kept across a cuisine change may not share it without being untagged: no label.
        state.chosenSides.forEach { side ->
            item(key = "chosen-${side.id}") { SideRow(side, checked = true, goesWithAnything = false, onToggle = actions.onToggleSide) }
            // Its seasoning, glaze or dressing right under it (#364).
            state.sideSeasonings[side.id]?.let { seasoning ->
                item(key = "chosen-seasoning-${side.id}") { SeasoningRow(seasoning) { actions.onOpenSeasoningPicker(side.id) } }
            }
        }
    }
    item(key = "suggestedLabel") { SectionLabel(stringResource(R.string.compose_meal_suggested_sides)) }
    if (state.suggestedSides.isEmpty()) {
        item(key = "noSides") { EmptyText(stringResource(R.string.compose_meal_no_sides)) }
    }
    // Suggested sides are of the cuisine or untagged, so one not sharing it goes with anything.
    items(state.suggestedSides, key = { "side-${it.id}" }) {
        SideRow(it, checked = false, goesWithAnything = !it.sharesCuisine, onToggle = actions.onToggleSide)
    }

    state.combined?.let { combined -> item(key = "combined") { CombinedCard(combined) } }
}

@Composable
private fun SeasoningRow(seasoning: SeasoningUi, onOpen: () -> Unit) =
    SeasoningChoiceRow(seasoning.kind, seasoning.selectedName, seasoning.noneChosen, onOpen)

@Composable
private fun Portions(portions: Int, onChange: (Int) -> Unit) {
    Column {
        SectionLabel(stringResource(R.string.compose_meal_portions))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            IconButton(onClick = { onChange(portions - 1) }, enabled = portions > 1) {
                Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.plan_portions_decrease))
            }
            Text("$portions", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 16.dp))
            IconButton(onClick = { onChange(portions + 1) }, enabled = portions < ComposeMealViewModel.MAX_PORTIONS) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.plan_portions_increase))
            }
        }
        Text(
            stringResource(R.string.compose_meal_portions_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun SideRow(side: SideOptionUi, checked: Boolean, goesWithAnything: Boolean, onToggle: (Long) -> Unit) {
    ListItem(
        headlineContent = { Text(side.name) },
        supportingContent = if (!goesWithAnything) null else ({ Text(stringResource(R.string.compose_meal_goes_with_anything)) }),
        leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
        trailingContent = side.bucket?.let { { RecipeBucketBadge(it) } },
        modifier = Modifier.clickable(role = Role.Checkbox, onClick = { onToggle(side.id) }),
    )
}

@Composable
private fun CombinedCard(combined: CombinedBucketUi) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.compose_meal_this_meal),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                RecipeBucketBadge(combined.bucket)
            }
            Text(
                if (combined.missing.isEmpty()) {
                    stringResource(R.string.compose_meal_nothing_missing)
                } else {
                    stringResource(R.string.compose_meal_missing, combined.missing.joinToString(", "))
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** The overflow menu, once a main is picked: Straight to review, for a meal already cooked. */
@Composable
private fun ComposeMenu(composed: ComposedMeal?, onStraightToReview: (ComposedMeal) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.recipe_form_more))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.compose_meal_straight_to_review)) },
                enabled = composed != null,
                onClick = {
                    expanded = false
                    composed?.let(onStraightToReview)
                },
            )
        }
    }
}

/**
 * Add to plan, and Cook now or, cooked now (#394), Start cooking. The usual Cook now asks when to
 * eat first when there's an eat time to choose.
 */
@Composable
private fun BottomActions(state: ComposeMealUiState.Ready, actions: ComposeMealActions) {
    val composed = state.composed
    Surface(tonalElevation = 3.dp) {
        Column {
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = { composed?.let(actions.onAddToPlan) },
                    enabled = composed != null,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.compose_meal_add_to_plan)) }
                Button(
                    onClick = {
                        when {
                            composed == null -> Unit
                            !state.cookNow && state.eatAtShown -> actions.onOpenEatAtSheet()
                            else -> actions.onCookNow(composed)
                        }
                    },
                    enabled = composed != null,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(if (state.cookNow) R.string.compose_meal_start_cooking else R.string.compose_meal_cook_now))
                }
            }
        }
    }
}

/** The usual Compose's Cook now (#394): when to eat, then Start cooking. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EatAtSheet(eatAt: EatAt, composed: ComposedMeal, actions: ComposeMealActions) {
    ModalBottomSheet(onDismissRequest = actions.onDismissEatAtSheet, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.compose_meal_when_eat),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            EatAtChoices(eatAt, actions.onEatAtChange)
            Button(
                onClick = {
                    actions.onDismissEatAtSheet()
                    actions.onCookNow(composed)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.compose_meal_start_cooking)) }
        }
    }
}

/**
 * Now, In 1 hour or Pick a time (#394), [eatAt] selected. Pick a time opens a time picker; a time
 * [onChange] refuses (not later today) keeps it open, saying so.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EatAtChoices(eatAt: EatAt, onChange: (EatAt) -> Boolean, modifier: Modifier = Modifier) {
    var picking by rememberSaveable { mutableStateOf(false) }
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = eatAt == EatAt.Now,
            onClick = { onChange(EatAt.Now) },
            label = { Text(stringResource(R.string.compose_meal_eat_now)) },
        )
        FilterChip(
            selected = eatAt == EatAt.InAnHour,
            onClick = { onChange(EatAt.InAnHour) },
            label = { Text(stringResource(R.string.compose_meal_eat_in_an_hour)) },
        )
        FilterChip(
            selected = eatAt is EatAt.At,
            onClick = { picking = true },
            label = {
                Text(
                    if (eatAt is EatAt.At) {
                        stringResource(R.string.compose_meal_eat_at_time, formatTime(eatAt.time))
                    } else {
                        stringResource(R.string.compose_meal_eat_pick_time)
                    },
                )
            },
        )
    }
    if (picking) {
        // Starts at the time chosen, else about an hour from now.
        val initial = (eatAt as? EatAt.At)?.time ?: pickTimeStart(LocalTime.now())
        val state = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(LocalContext.current))
        var refused by remember { mutableStateOf(false) }
        TimePickerDialog(
            onDismissRequest = { picking = false },
            title = {
                Column {
                    Text(stringResource(R.string.compose_meal_eat_at))
                    if (refused) {
                        Text(
                            stringResource(R.string.compose_meal_eat_later_today),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (onChange(EatAt.At(LocalTime.of(state.hour, state.minute)))) picking = false else refused = true
                }) { Text(stringResource(R.string.action_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.action_cancel)) } },
        ) {
            TimePicker(state)
        }
    }
}

/**
 * Where Pick a time starts from [now]: an hour later, rounded up to 5 minutes, but no later than
 * 23:55, so late in the evening it still starts on a time later today.
 */
internal fun pickTimeStart(now: LocalTime): LocalTime {
    val seconds = now.toSecondOfDay() + SECONDS_PER_HOUR
    val rounded = (seconds + FIVE_MINUTES - 1) / FIVE_MINUTES * FIVE_MINUTES
    return if (rounded > LATEST_PICK_START.toSecondOfDay()) LATEST_PICK_START else LocalTime.ofSecondOfDay(rounded.toLong())
}

private const val SECONDS_PER_HOUR = 3_600
private const val FIVE_MINUTES = 300
private val LATEST_PICK_START: LocalTime = LocalTime.of(23, 55)

/** "7:30 pm", or "19:30" on a 24-hour device. */
@Composable
private fun formatTime(time: LocalTime): String {
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "H:mm" else "h:mm a"
    return time.format(DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0]))
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun EmptyText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

// ---- Previews ----

private val previewToday = LocalDate.of(2026, 12, 12)
private val previewSlot = SlotRef(previewToday, MealType.DINNER)
private val previewCuisines = listOf(CuisineUi(1, "Italian", selected = true), CuisineUi(2, "Mexican", selected = false))

private fun previewReady(main: ComposedDishUi?) = ComposeMealUiState.Ready(
    slot = previewSlot,
    today = previewToday,
    cuisines = previewCuisines,
    cuisineId = 1,
    mainQuery = "",
    mains = if (main != null) {
        emptyList()
    } else {
        listOf(
            MainOptionUi(1, "Spaghetti al pomodoro", Bucket.READY, listOf(ReasonUi.NotMadeIn(3), ReasonUi.Quick(25))),
            MainOptionUi(2, "Lasagne", Bucket.ALMOST, emptyList()),
        )
    },
    main = main,
    mainOffCuisine = false,
    chosenSides = if (main == null) emptyList() else listOf(SideOptionUi(10, "Garlic bread", Bucket.READY, sharesCuisine = true)),
    suggestedSides = if (main == null) emptyList() else listOf(SideOptionUi(11, "Plain rice", Bucket.READY, sharesCuisine = false)),
    seasoning = main?.let { SeasoningUi(Seasoning.MARINATED, 5, "Lemon herb marinade") },
    seasoningPicker = null,
    portions = 2,
    combined = main?.let { CombinedBucketUi(Bucket.ALMOST, listOf("Basil", "Parmesan")) },
    composed = main?.let { ComposedMeal(it.id, listOf(10), 5, 2) },
)

@PreviewLightDark
@Composable
private fun ComposeMealStartPreview() {
    SousTheme { ComposeMealScreen(previewReady(main = null), ComposeMealActions()) }
}

@PreviewLightDark
@Composable
private fun ComposeMealMealPreview() {
    SousTheme { ComposeMealScreen(previewReady(main = ComposedDishUi(3, "Grilled chicken", Bucket.ALMOST)), ComposeMealActions()) }
}

@PreviewLightDark
@Composable
private fun ComposeMealCookNowPreview() {
    SousTheme {
        ComposeMealScreen(
            previewReady(main = ComposedDishUi(3, "Grilled chicken", Bucket.ALMOST)).copy(cookNow = true, eatAtShown = true, eatAt = EatAt.InAnHour),
            ComposeMealActions(),
        )
    }
}
