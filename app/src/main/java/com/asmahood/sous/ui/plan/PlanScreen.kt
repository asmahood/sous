package com.asmahood.sous.ui.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.recipes.AskAiSeasoningHost
import com.asmahood.sous.ui.recipes.AskAiSeasoningViewModel
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Plan tab home (#35): the days from today in weeks, each with its prep for later meals and its
 * lunch and dinner slots. A cook session and the slots eating its leftovers share an accent. Every
 * slot, empty ones too, opens its detail sheet (#35 AC7), whose plan changes are reported in a
 * snackbar.
 */
@Composable
fun PlanScreen(
    modifier: Modifier = Modifier,
    /** Cook now on today's planned meal: Mark as cooked for it. */
    onCookNow: (mealId: Long) -> Unit = {},
    /** Start cooking on today's planned meal: cook mode for it. */
    onStartCooking: (mealId: Long) -> Unit = {},
    /** Opens a dish's recipe; [mealId] is its planned meal, null once cooked. */
    onOpenRecipe: (recipeId: Long, mealId: Long?) -> Unit = { _, _ -> },
    /** Add meal on an empty slot, with main [recipeId] when a suggestion was picked. */
    onAddMeal: (slot: SlotRef, recipeId: Long?) -> Unit = { _, _ -> },
    /** Compose a meal (#34) on an empty slot. */
    onComposeMeal: (slot: SlotRef) -> Unit = {},
    /** Opens Plan my week's setup (#37). */
    onPlanWeek: () -> Unit = {},
    viewModel: PlanViewModel = hiltViewModel(),
    askAiViewModel: AskAiSeasoningViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val canAskAi by askAiViewModel.available.collectAsStateWithLifecycle()
    AskAiSeasoningHost(askAiViewModel, onChoose = viewModel::onChooseSeasoning)
    var message by remember { mutableStateOf<PlanMessage?>(null) }
    LaunchedEffect(viewModel) { viewModel.messages.collect { message = it } }
    PlanScreen(
        state = state,
        onSlotClick = viewModel::onSlotClick,
        onToggleEarlier = viewModel::onToggleEarlier,
        modifier = modifier,
        actions = SlotDetailActions(
            onDismiss = viewModel::onDismissDetail,
            onCookNow = { mealId ->
                viewModel.onDismissDetail()
                onCookNow(mealId)
            },
            onStartCooking = { mealId ->
                viewModel.onDismissDetail()
                onStartCooking(mealId)
            },
            onOpenRecipe = onOpenRecipe,
            onOpenSlot = viewModel::onSlotClick,
            onPickSwap = viewModel::onPickSwap,
            onPickerQueryChange = viewModel::onPickerQueryChange,
            onDismissPicker = viewModel::onDismissPicker,
            onSwap = viewModel::onSwap,
            onMove = viewModel::onMove,
            onSetPortions = viewModel::onSetPortions,
            onSkipMeal = viewModel::onSkipMeal,
            onRemove = viewModel::onRemove,
            onSkipSlot = viewModel::onSkipSlot,
            onClearSkip = viewModel::onClearSkip,
            onUnassign = viewModel::onUnassign,
            onAddMeal = { slot ->
                viewModel.onDismissDetail()
                onAddMeal(slot, null)
            },
            onComposeMeal = { slot ->
                viewModel.onDismissDetail()
                onComposeMeal(slot)
            },
            onAssignLeftovers = viewModel::onAssignLeftovers,
            onSetBuyOriginal = viewModel::onSetBuyOriginal,
            onOpenSeasoningPicker = viewModel::onOpenSeasoningPicker,
            onChooseSeasoning = viewModel::onChooseSeasoning,
            onAskAi = if (canAskAi) askAiViewModel::open else null,
            onDismissSeasoningPicker = viewModel::onDismissSeasoningPicker,
            onDismissTooLate = viewModel::onDismissTooLate,
            onTooLateOtherMarinade = viewModel::onTooLateOtherMarinade,
            onSetSlotPortions = viewModel::onSetSlotPortions,
            onScaleCook = viewModel::onScaleCook,
            onDismissSlotPortionsPrompt = viewModel::onDismissSlotPortionsPrompt,
            onSuggest = { slot, recipeId ->
                viewModel.onDismissDetail()
                onAddMeal(slot, recipeId)
            },
        ),
        message = message,
        onMessageShown = { message = null },
        onPlanWeek = onPlanWeek,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanScreen(
    state: PlanUiState,
    onSlotClick: (SlotRef) -> Unit,
    onToggleEarlier: () -> Unit,
    modifier: Modifier = Modifier,
    actions: SlotDetailActions = SlotDetailActions(),
    message: PlanMessage? = null,
    onMessageShown: () -> Unit = {},
    onPlanWeek: () -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val week = state as? PlanUiState.Week
    if (message != null && week != null) {
        val text = messageText(message, week.today)
        LaunchedEffect(message) {
            // Accepting a week can report skipped sessions and kept slots: give it time to be read.
            val duration = if (message is PlanMessage.WeekAccepted) SnackbarDuration.Long else SnackbarDuration.Short
            snackbarHostState.showSnackbar(text, withDismissAction = true, duration = duration)
            onMessageShown()
        }
    }
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_plan), modifier = Modifier.semantics { heading() }) },
                actions = {
                    TextButton(onClick = onPlanWeek) {
                        Icon(painterResource(R.drawable.ic_calendar_month), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.plan_week_action), modifier = Modifier.padding(start = 8.dp))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            PlanUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            is PlanUiState.Week -> WeekList(state, onSlotClick, onToggleEarlier, contentModifier)
        }
    }
    week?.detail?.let {
        SlotDetailSheet(it, week.picker, week.today, actions, week.seasoningPicker, week.tooLate, week.slotPortionsPrompt)
    }
}

/**
 * This week then next week (#372 AC1). This week opens on today: its past days sit behind the
 * Earlier this week row, shown read only when it's expanded (AC2). Meals planned beyond next week
 * follow under Later (AC4).
 */
@Composable
private fun WeekList(
    state: PlanUiState.Week,
    onSlotClick: (SlotRef) -> Unit,
    onToggleEarlier: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.weeks.forEach { week ->
            item(key = "week-${week.index}", contentType = "week") {
                SectionHeader(weekLabel(week))
            }
            if (week.index == 0 && state.earlier.isNotEmpty()) {
                item(key = "earlier", contentType = "earlier") {
                    EarlierRow(state.earlier, state.earlierExpanded, onToggleEarlier)
                }
                if (state.earlierExpanded) {
                    state.earlier.forEach { day ->
                        item(key = day.date.toEpochDay(), contentType = "day") {
                            DayCard(day, state.today, onSlotClick = null)
                        }
                    }
                }
            }
            week.days.forEach { day ->
                item(key = day.date.toEpochDay(), contentType = "day") {
                    DayCard(day, state.today, onSlotClick)
                }
            }
        }
        if (state.later.isNotEmpty()) {
            item(key = "later", contentType = "week") {
                SectionHeader(stringResource(R.string.plan_later))
            }
            state.later.forEach { day ->
                item(key = day.date.toEpochDay(), contentType = "day") {
                    DayCard(day, state.today, onSlotClick, mealsOnly = true)
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** The row this week's past days collapse behind: how many meals they held, and expand or collapse. */
@Composable
private fun EarlierRow(days: List<DayUi>, expanded: Boolean, onToggle: () -> Unit) {
    val meals = days.sumOf { day -> listOf(day.lunch, day.dinner).count { it is SlotUi.Cook || it is SlotUi.Leftovers } }
    val stateText = stringResource(if (expanded) R.string.plan_earlier_hide else R.string.plan_earlier_show)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClickLabel = stateText, onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.plan_earlier_this_week), style = MaterialTheme.typography.titleSmall)
                Text(
                    if (meals == 0) {
                        stringResource(R.string.plan_earlier_none)
                    } else {
                        pluralStringResource(R.plurals.plan_earlier_meals, meals, meals)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * A day's card; [onSlotClick] null for a past day, read only. [mealsOnly] lists only its meals and
 * leftovers, as Later does.
 */
@Composable
private fun DayCard(day: DayUi, today: LocalDate, onSlotClick: ((SlotRef) -> Unit)?, mealsOnly: Boolean = false) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Text(
            text = dayLabel(day.date, today),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).semantics { heading() },
        )
        day.prep.forEach { PrepLine(it, today) }
        val slots = listOf(day.lunch, day.dinner).filter { !mealsOnly || it is SlotUi.Cook || it is SlotUi.Leftovers }
        Column(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
            slots.forEachIndexed { i, slot ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                SlotRow(slot, today, onSlotClick)
            }
        }
    }
}

@Composable
private fun PrepLine(prep: PrepUi, today: LocalDate) {
    val text = when (prep) {
        is PrepUi.Thaw -> stringResource(R.string.plan_prep_thaw, listText(prep.ingredients), slotRefLabel(prep.slot, today))
        is PrepUi.Marinate -> stringResource(
            if (prep.tooLate) R.string.plan_prep_marinate_too_late else R.string.plan_prep_marinate,
            prep.recipe,
            prep.marinade,
            slotRefLabel(prep.slot, today),
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            shape = RoundedCornerShape(4.dp),
        ) {
            Text(
                stringResource(R.string.plan_prep_label),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun SlotRow(slot: SlotUi, today: LocalDate, onSlotClick: ((SlotRef) -> Unit)?) {
    val accent = when (slot) {
        is SlotUi.Cook -> slot.accent
        is SlotUi.Leftovers -> slot.accent
        else -> null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .heightIn(min = 56.dp)
            .then(if (onSlotClick != null) Modifier.clickable { onSlotClick(slot.ref) } else Modifier)
            .padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .padding(vertical = 6.dp)
                .width(4.dp)
                .fillMaxHeight()
                .background(accent?.let { accentColor(it) } ?: Color.Transparent, RoundedCornerShape(2.dp)),
        )
        Text(
            text = stringResource(if (slot.ref.mealType == MealType.LUNCH) R.string.meal_type_lunch else R.string.meal_type_dinner),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp).width(64.dp),
        )
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            when (slot) {
                is SlotUi.Cook -> CookContent(slot, today)
                is SlotUi.Leftovers -> LeftoversContent(slot, today)
                is SlotUi.Skip -> Text(
                    stringResource(R.string.plan_skipped),
                    style = MaterialTheme.typography.bodyLarge,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                is SlotUi.Empty -> Text(
                    stringResource(R.string.plan_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun CookContent(slot: SlotUi.Cook, today: LocalDate) {
    Text(dishesText(slot.dishes), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    val portions = buildList {
        val cooks = if (slot.cooked) R.plurals.plan_cooked_portions else R.plurals.plan_cooks_portions
        add(pluralStringResource(cooks, slot.portions, slot.portions))
        slot.eatsHere?.let { add(pluralStringResource(R.plurals.plan_eats_here, it, it)) }
    }
    Text(portions.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (slot.leftoverSlots.isNotEmpty()) {
        val slots = slot.leftoverSlots.map { slotRefLabel(it, today) }
        Text(
            stringResource(R.string.plan_leftovers_to, slots.joinToString(stringResource(R.string.plan_list_separator))),
            style = MaterialTheme.typography.bodyMedium,
            color = slot.accent?.let { accentColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (slot.unassigned > 0) {
        Text(
            pluralStringResource(R.plurals.plan_unassigned, slot.unassigned, slot.unassigned),
            style = MaterialTheme.typography.bodyMedium,
            // Not an accent colour: it would read as a link to another session.
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LeftoversContent(slot: SlotUi.Leftovers, today: LocalDate) {
    Text(
        stringResource(R.string.plan_leftovers),
        style = MaterialTheme.typography.labelMedium,
        color = slot.accent?.let { accentColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(dishesText(slot.dishes), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    val from = when (val session = slot.from) {
        is SessionRef.Slot -> stringResource(R.string.plan_leftovers_from, slotRefLabel(session.slot, today))
        is SessionRef.CookedOn -> stringResource(R.string.plan_leftovers_cooked_on, shortDate(session.date))
        SessionRef.Unknown -> stringResource(R.string.plan_leftovers_from_unknown)
    }
    val details = listOfNotNull(from, slot.portions?.let { pluralStringResource(R.plurals.plan_portions, it, it) })
    Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Accent colours for linked sessions, in turn; bright enough on light and dark surfaces. */
@Composable
private fun accentColor(index: Int): Color {
    val palette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.tertiary,
        Color(0xFF26A69A),
        Color(0xFFF9A825),
        Color(0xFF7CB342),
    )
    return palette[index % palette.size]
}

@Composable
internal fun dishesText(dishes: List<String>): String = when (dishes.size) {
    0 -> ""
    1 -> dishes.single()
    else -> stringResource(R.string.plan_dishes_with, dishes.first(), listText(dishes.drop(1)))
}

/** "a", "a and b", "a, b and c". */
@Composable
internal fun listText(items: List<String>): String = when (items.size) {
    0 -> ""
    1 -> items.single()
    else -> stringResource(
        R.string.plan_dishes_and,
        items.dropLast(1).joinToString(stringResource(R.string.plan_list_separator)),
        items.last(),
    )
}

@Composable
private fun weekLabel(week: WeekUi): String =
    stringResource(if (week.index == 0) R.string.plan_week_this else R.string.plan_week_next)

@Composable
internal fun dayLabel(date: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(today, date)) {
    0L -> stringResource(R.string.plan_day_today)
    1L -> stringResource(R.string.plan_day_tomorrow)
    else -> shortDate(date)
}

/** A slot as a phrase: "tonight", "tomorrow’s lunch", "Fri dinner", "22 Dec lunch". */
@Composable
internal fun slotRefLabel(ref: SlotRef, today: LocalDate): String {
    val lunch = ref.mealType == MealType.LUNCH
    return when (val days = ChronoUnit.DAYS.between(today, ref.date)) {
        0L -> stringResource(if (lunch) R.string.plan_ref_today_lunch else R.string.plan_ref_today_dinner)
        1L -> stringResource(if (lunch) R.string.plan_ref_tomorrow_lunch else R.string.plan_ref_tomorrow_dinner)
        -1L -> stringResource(if (lunch) R.string.plan_ref_yesterday_lunch else R.string.plan_ref_yesterday_dinner)
        else -> {
            val day = if (days in -6L..6L) pattern(ref.date, "EEE") else dayMonth(ref.date)
            stringResource(if (lunch) R.string.plan_ref_lunch else R.string.plan_ref_dinner, day)
        }
    }
}

@Composable
internal fun shortDate(date: LocalDate): String = pattern(date, "EEE d MMM")

@Composable
private fun dayMonth(date: LocalDate): String = pattern(date, "d MMM")

@Composable
private fun pattern(date: LocalDate, pattern: String): String {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale, pattern) { DateTimeFormatter.ofPattern(pattern, locale) }
    return date.format(format)
}

@PreviewLightDark
@Composable
private fun PlanScreenPreview() {
    val today = LocalDate.of(2026, 12, 8)
    fun ref(days: Long, type: MealType) = SlotRef(today.plusDays(days), type)
    val days = (0L until 7L).map { d ->
        DayUi(
            date = today.plusDays(d),
            prep = if (d == 0L) listOf(PrepUi.Thaw(listOf("Chicken thighs"), ref(1, MealType.DINNER))) else emptyList(),
            lunch = when (d) {
                1L -> SlotUi.Leftovers(ref(d, MealType.LUNCH), 1, listOf("Chili"), SessionRef.Slot(ref(0, MealType.DINNER)), null, 0)
                else -> SlotUi.Empty(ref(d, MealType.LUNCH))
            },
            dinner = when (d) {
                0L -> SlotUi.Cook(ref(0, MealType.DINNER), 1, listOf("Chili", "Rice"), 6, null, false, listOf(ref(1, MealType.LUNCH)), 2, 0)
                1L -> SlotUi.Cook(ref(1, MealType.DINNER), 2, listOf("Roast chicken"), 4, 2, false, emptyList(), 0, null)
                2L -> SlotUi.Skip(ref(2, MealType.DINNER))
                else -> SlotUi.Empty(ref(d, MealType.DINNER))
            },
        )
    }
    SousTheme {
        PlanScreen(
            state = PlanUiState.Week(
                today,
                listOf(WeekUi(0, today, days)),
                later = listOf(DayUi(today.plusDays(30), emptyList(), SlotUi.Empty(ref(30, MealType.LUNCH)), SlotUi.Cook(ref(30, MealType.DINNER), 3, listOf("Lasagne"), 4, null, false, emptyList(), 0, null))),
            ),
            onSlotClick = {},
            onToggleEarlier = {},
        )
    }
}
