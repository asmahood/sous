package com.asmahood.sous.ui.cook

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.ai.gemini.GeminiNoticeDialog
import com.asmahood.sous.engine.cook.CookStep
import com.asmahood.sous.engine.cook.StepDuration
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.ui.navigation.MarkCooked
import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.ui.recipes.AskAiSeasoning
import com.asmahood.sous.ui.recipes.AskAiSeasoningHost
import com.asmahood.sous.ui.recipes.AskAiSeasoningViewModel
import com.asmahood.sous.ui.recipes.SeasoningChoiceRow
import com.asmahood.sous.ui.recipes.SeasoningPickerSheet
import com.asmahood.sous.ui.recipes.DetailLine
import com.asmahood.sous.ui.recipes.CaveatView
import com.asmahood.sous.ui.recipes.LineStatusView
import com.asmahood.sous.ui.recipes.NoteView
import com.asmahood.sous.ui.recipes.SubstituteOptionView
import com.asmahood.sous.ui.recipes.caveatText
import com.asmahood.sous.ui.recipes.noteDateText
import com.asmahood.sous.ui.recipes.rememberNoteDateFormat
import com.asmahood.sous.ui.recipes.words
import com.asmahood.sous.ui.theme.SousTheme
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Cook mode (#47 AC1, AC2, AC3, AC5, AC6, AC7), full screen with the system bars hidden and the
 * screen kept on: a tab per dish of a composed meal, each with its ingredient checklist, then its
 * steps one page each (a rub or marinade's first, labelled), and the dish's latest cook note. Done
 * on the last step opens the Mark cooked review ([onDone], given the route to open); [onClose]
 * leaves, and runs by itself when the recipe or meal is gone.
 *
 * A time in a step starts a timer (#47 AC4); running timers count down above the steps. The first
 * timer on this screen asks for notifications if they're off, then, once ever, to
 * allow exact alarms when they're off.
 */
@Composable
fun CookModeScreen(
    onClose: () -> Unit,
    onDone: (MarkCooked) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CookModeViewModel = hiltViewModel(),
    askAiViewModel: AskAiSeasoningViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val canAskAi by askAiViewModel.available.collectAsStateWithLifecycle()
    AskAiSeasoningHost(askAiViewModel, onChoose = viewModel::onChooseSeasoning)
    val timers by viewModel.timers.collectAsStateWithLifecycle()
    val exactPrompt by viewModel.exactPrompt.collectAsStateWithLifecycle()
    val planWithAi by viewModel.planWithAi.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Notifications are asked for once per screen; the system stops asking after two denials anyway.
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    var awaitingNotifications by rememberSaveable { mutableStateOf(false) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        awaitingNotifications = false
        if (granted) viewModel.onNotificationsAllowed()
    }
    val askExactAlarms = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    // A meal with a dish to start later sets reminders (#395): they need notifications, asked as for a timer.
    val laterStart = (state as? CookModeUiState.Loaded)?.startTimes?.anyLater(viewModel.clock.instant()) == true
    LaunchedEffect(laterStart) {
        if (!laterStart || askedNotifications) return@LaunchedEffect
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            askedNotifications = true
            awaitingNotifications = true
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val currentOnClose by rememberUpdatedState(onClose)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state is CookModeUiState.Gone) {
        if (state !is CookModeUiState.Gone) return@LaunchedEffect
        lifecycle.withResumed {}
        currentOnClose()
    }
    CookModeScreen(
        state = state,
        actions = CookModeActions(
            onClose = onClose,
            onTickedChange = viewModel::onTickedChange,
            onTabChange = viewModel::onTabChange,
            onPageChange = viewModel::onPageChange,
            onDone = { onDone(viewModel.markCookedRoute()) },
            onStartTimer = { tab, step, duration ->
                viewModel.onStartTimer(tab, step, duration)
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                if (!granted && !askedNotifications) {
                    askedNotifications = true
                    awaitingNotifications = true
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onCancelTimer = viewModel::onCancelTimer,
            onOpenSeasoningPicker = viewModel::onOpenSeasoningPicker,
            onDismissSeasoningPicker = viewModel::onDismissSeasoningPicker,
            onChooseSeasoning = viewModel::onChooseSeasoning,
            onAskAi = if (canAskAi) askAiViewModel::open else null,
            onEatAtChange = viewModel::onEatAtChange,
            onDishMinutesChange = viewModel::onDishMinutesChange,
            onStopCooking = {
                viewModel.onStopCooking()
                onClose()
            },
            onPlanWithAi = viewModel::onPlanWithAi,
            onAiNoticeAccept = viewModel::onAiNoticeAccept,
            onAiNoticeDismiss = viewModel::onAiNoticeDismiss,
            onBackToSimpleTimes = viewModel::onBackToSimpleTimes,
        ),
        planWithAi = planWithAi,
        timers = timers,
        clock = viewModel.clock,
        modifier = modifier,
    )
    // After the notification prompt, so the two don't stack.
    if (exactPrompt && !awaitingNotifications) {
        ExactAlarmDialog(
            onAllow = {
                viewModel.onExactPromptAnswered()
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null))
                try {
                    askExactAlarms.launch(intent)
                } catch (e: ActivityNotFoundException) {
                    // No settings screen to open: timers still go off, maybe late.
                }
            },
            onNotNow = viewModel::onExactPromptAnswered,
        )
    }
}

/** Asks once to allow exact alarms, saying a timer's alert may be late without them. */
@Composable
private fun ExactAlarmDialog(onAllow: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text(stringResource(R.string.cook_mode_exact_title)) },
        text = { Text(stringResource(R.string.cook_mode_exact_text)) },
        confirmButton = { TextButton(onClick = onAllow) { Text(stringResource(R.string.cook_mode_exact_allow)) } },
        dismissButton = { TextButton(onClick = onNotNow) { Text(stringResource(R.string.cook_mode_exact_not_now)) } },
    )
}

internal data class CookModeActions(
    val onClose: () -> Unit = {},
    /** Line [Long] is ticked off the checklist (true) or back on (false). */
    val onTickedChange: (Long, Boolean) -> Unit = { _, _ -> },
    /** Dish tab [Int] was picked. */
    val onTabChange: (Int) -> Unit = {},
    /** The tab in view settled on page [Int]: 0 is the checklist, n is step n. */
    val onPageChange: (Int) -> Unit = {},
    /** Done on the last step: open the Mark cooked review. */
    val onDone: () -> Unit = {},
    /** A duration was tapped: start a timer for it, in tab [Int]'s step [Int] (an index into its steps). */
    val onStartTimer: (Int, Int, StepDuration) -> Unit = { _, _, _ -> },
    /** Cancel the running timer [Int]. */
    val onCancelTimer: (Int) -> Unit = {},
    /** A checklist's seasoning row (#389): opens the picker for its dish (recipe id). */
    val onOpenSeasoningPicker: (Long) -> Unit = {},
    val onDismissSeasoningPicker: () -> Unit = {},
    /** The picker's choice: a seasoning's id, null for None this time. */
    val onChooseSeasoning: (Long?) -> Unit = {},
    /** Ask AI in the seasoning picker (#390); null hides it (no cloud AI set up). */
    val onAskAi: ((AskAiSeasoning) -> Unit)? = null,
    /** The Start times strip's eat time was changed (#395). */
    val onEatAtChange: (LocalTime) -> Unit = {},
    /** Dish [Long] takes [Int] minutes for this meal; null for the recipe's time (#395). */
    val onDishMinutesChange: (Long, Int?) -> Unit = { _, _ -> },
    /** Stop cooking in the overflow (#395): the session and its reminders end, and cook mode closes. */
    val onStopCooking: () -> Unit = {},
    /** Plan it with AI in the strip (#396). */
    val onPlanWithAi: () -> Unit = {},
    /** Turn on in Gemini's data notice, shown before the first plan: accept it and ask. */
    val onAiNoticeAccept: () -> Unit = {},
    /** Not now in Gemini's data notice: nothing is sent. */
    val onAiNoticeDismiss: () -> Unit = {},
    /** Back to simple start times, from an AI plan (#396). */
    val onBackToSimpleTimes: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CookModeScreen(
    state: CookModeUiState,
    actions: CookModeActions,
    modifier: Modifier = Modifier,
    timers: List<CookTimerView> = emptyList(),
    clock: Clock = Clock.systemUTC(),
    planWithAi: PlanWithAiView = PlanWithAiView(),
) {
    KeepScreenOnFullScreen()
    val loaded = state as? CookModeUiState.Loaded
    if (planWithAi.notice) GeminiNoticeDialog(onTurnOn = actions.onAiNoticeAccept, onNotNow = actions.onAiNoticeDismiss)
    loaded?.seasoningPicker?.let {
        SeasoningPickerSheet(it, onChoose = actions.onChooseSeasoning, onDismiss = actions.onDismissSeasoningPicker, onAskAi = actions.onAskAi)
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    if (loaded != null) {
                        Column {
                            Text(
                                loaded.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(
                                pluralStringResource(R.plurals.cook_mode_portions, loaded.portions, loaded.portions),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = actions.onClose) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cook_mode_close))
                    }
                },
                actions = {
                    if (loaded?.startTimes != null) StopCookingMenu(actions.onStopCooking)
                },
            )
        },
    ) { innerPadding ->
        if (loaded == null) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        val tab = loaded.tabs[loaded.tab]
        val startTimes = loaded.startTimes
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            val now = if (startTimes != null) rememberMinuteTicks(clock) else null
            if (startTimes != null && now != null) {
                StartTimesStrip(
                    startTimes,
                    now,
                    clock.zone,
                    actions.onEatAtChange,
                    actions.onDishMinutesChange,
                    planWithAi = planWithAi,
                    onPlanWithAi = actions.onPlanWithAi,
                    onBackToSimpleTimes = actions.onBackToSimpleTimes,
                    onOpenTab = actions.onTabChange,
                )
            }
            if (loaded.tabs.size > 1) {
                // A dish whose start hasn't come yet is Later (#395).
                val later = if (startTimes != null && now != null) startTimes.laterTabs(now) else emptySet()
                DishTabs(loaded.tabs, loaded.tab, actions.onTabChange, later)
            }
            RunningTimersBar(timers, clock, actions.onCancelTimer)
            // A pager of its own per tab: each dish keeps its page.
            key(tab.recipeId) {
                val index = loaded.tab
                CookTabPager(tab, loaded.ticked, actions, { step, duration -> actions.onStartTimer(index, step, duration) }, Modifier.weight(1f))
            }
        }
    }
}

/** The dishes of a composed meal, the main first, to switch between (#47 AC5). */
@Composable
private fun DishTabs(tabs: List<CookModeTab>, selected: Int, onTabChange: (Int) -> Unit, later: Set<Int> = emptySet()) {
    SecondaryScrollableTabRow(selectedTabIndex = selected, edgePadding = 16.dp) {
        tabs.forEachIndexed { index, tab ->
            val isLater = index in later
            Tab(
                selected = index == selected,
                onClick = { onTabChange(index) },
                text = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            tab.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isLater) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = LATER_ALPHA) else Color.Unspecified,
                        )
                        if (isLater) {
                            Text(
                                stringResource(R.string.cook_mode_later),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        }
    }
}

/** How dim a Later tab's dish name is. */
private const val LATER_ALPHA = 0.7f

/** The top bar's overflow, with Stop cooking (#395). */
@Composable
private fun StopCookingMenu(onStopCooking: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.cook_mode_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.cook_mode_stop_cooking)) },
                onClick = {
                    open = false
                    onStopCooking()
                },
            )
        }
    }
}

@Composable
private fun CookTabPager(
    tab: CookModeTab,
    ticked: Set<Long>,
    actions: CookModeActions,
    onStartTimer: (Int, StepDuration) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pagerState = rememberPagerState(initialPage = tab.page) { tab.pageCount }
    val currentOnPageChange by rememberUpdatedState(actions.onPageChange)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.distinctUntilChanged().collect { currentOnPageChange(it) }
    }
    Column(modifier.fillMaxSize()) {
        HorizontalPager(state = pagerState, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
            if (page == 0) {
                Checklist(tab.lines, tab.latestNote, ticked, actions.onTickedChange, tab.seasoning, actions.onOpenSeasoningPicker)
            } else {
                // The note tops the dish's steps as well as its checklist.
                StepPage(number = page, tab = tab, note = tab.latestNote.takeIf { page == 1 }, onStartTimer = { onStartTimer(page - 1, it) })
            }
        }
        PagerButtons(pagerState, actions.onDone)
    }
}

@Composable
private fun Checklist(
    lines: List<DetailLine>,
    note: NoteView?,
    ticked: Set<Long>,
    onTickedChange: (Long, Boolean) -> Unit,
    seasoning: SeasoningUi? = null,
    onOpenSeasoningPicker: (Long) -> Unit = {},
) {
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), modifier = Modifier.fillMaxSize()) {
        item(key = "heading") {
            Column(Modifier.padding(bottom = 8.dp)) {
                Text(
                    stringResource(R.string.cook_mode_ingredients),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    stringResource(R.string.cook_mode_ingredients_hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Change it this time, before starting (#389).
        if (seasoning != null) {
            item(key = "seasoning") {
                SeasoningChoiceRow(
                    kind = seasoning.kind,
                    name = seasoning.selectedName,
                    noneChosen = seasoning.noneChosen,
                    onOpen = { onOpenSeasoningPicker(seasoning.baseId) },
                )
            }
        }
        if (note != null) {
            item(key = "note") { LatestNoteCard(note, Modifier.padding(vertical = 8.dp)) }
        }
        if (lines.isEmpty()) {
            item(key = "empty") {
                Text(stringResource(R.string.cook_mode_no_ingredients), style = LargeBody, modifier = Modifier.padding(vertical = 12.dp))
            }
        }
        items(lines, key = { it.lineId }) { line ->
            ChecklistRow(line, checked = line.lineId in ticked, onCheckedChange = { onTickedChange(line.lineId, it) })
        }
    }
}

@Composable
private fun ChecklistRow(line: DetailLine, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val textColor = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(line.text, style = LargeBody, color = textColor)
            (line.status as? LineStatusView.Substitute)?.option?.let { option ->
                Text(
                    substituteText(option),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                option.note?.let { note ->
                    Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** "Use onion instead · 1 onion", worded as the recipe view words it. */
@Composable
private fun substituteText(option: SubstituteOptionView): String {
    val use = stringResource(R.string.recipe_status_substitute, option.names)
    return option.amounts?.let { "$use · $it" } ?: use
}

/**
 * Step [number] of [tab]: "Rub: Cajun rub", "Glaze: Honey butter glaze" and so on over a seasoning's
 * step, the warning when the marinade won't fit before dinner on its first, and [note] on top.
 */
@Composable
private fun StepPage(number: Int, tab: CookModeTab, note: NoteView?, onStartTimer: (StepDuration) -> Unit) {
    val step = tab.steps[number - 1]
    val seasoning = tab.seasonings[step.recipeId]?.takeIf { step.recipeId != tab.recipeId }
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        note?.let { LatestNoteCard(it) }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            seasoning?.let {
                Text(
                    stringResource(it.kind.words.named, it.name),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            Text(
                stringResource(R.string.cook_mode_step_of, number, tab.steps.size),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() },
            )
        }
        step.marinadeWontFit?.let { MarinadeWarning(it) }
        when (step) {
            is CookStep.Text -> StepText(step, onStartTimer)
            // A rub or marinade cooked on its own is the tab's dish.
            is CookStep.UseMadeAhead ->
                Text(stringResource(R.string.cook_mode_use_made_ahead, seasoning?.name ?: tab.name), style = MaterialTheme.typography.headlineSmall)
            is CookStep.NoSteps -> Text(stringResource(R.string.cook_mode_no_steps), style = MaterialTheme.typography.headlineSmall)
        }
    }
}

/** A step's text with each duration in it a link that starts a timer for it, and a hint under it. */
@Composable
private fun StepText(step: CookStep.Text, onStartTimer: (StepDuration) -> Unit) {
    val currentOnStartTimer by rememberUpdatedState(onStartTimer)
    val linkStyle = TextLinkStyles(
        SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline),
    )
    val text = remember(step, linkStyle) {
        buildAnnotatedString {
            append(step.text)
            step.durations.filter { it.range.first >= 0 && it.range.last < step.text.length }.forEach { duration ->
                addLink(
                    LinkAnnotation.Clickable(tag = "timer:${duration.range.first}", styles = linkStyle) { currentOnStartTimer(duration) },
                    start = duration.range.first,
                    end = duration.range.last + 1,
                )
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = MaterialTheme.typography.headlineSmall)
        if (step.durations.isNotEmpty()) {
            Text(
                stringResource(R.string.cook_mode_timer_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The running timers (#47 AC4), soonest first: each one's label, its countdown, ticking on [clock]
 * each second, and Cancel. Nothing while none are running.
 */
@Composable
private fun RunningTimersBar(timers: List<CookTimerView>, clock: Clock, onCancel: (Int) -> Unit) {
    if (timers.isEmpty()) return
    var now by remember { mutableStateOf(clock.instant()) }
    LaunchedEffect(clock, timers) {
        while (true) {
            now = clock.instant()
            // Wakes when the soonest countdown shows its next second.
            val wait = timers.minOf { timer ->
                Duration.between(now, timer.endsAt).toMillis().mod(1000L).takeIf { it > 0 } ?: 1000L
            }
            delay(wait)
        }
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
            timers.forEach { timer -> TimerRow(timer, now, onCancel) }
        }
    }
}

@Composable
private fun TimerRow(timer: CookTimerView, now: Instant, onCancel: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(R.drawable.ic_timer), contentDescription = null)
        Text(
            timer.label,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            countdownText(Duration.between(now, timer.endsAt)),
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
        )
        IconButton(onClick = { onCancel(timer.id) }) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cook_mode_timer_cancel, timer.label))
        }
    }
}

/** [remaining], rounded up to the second, as "19:58", or "1:05:00" from an hour; "00:00" when it's up. */
internal fun countdownText(remaining: Duration): String {
    val seconds = (remaining.toMillis().coerceAtLeast(0) + 999) / 1000
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%02d:%02d", m, s)
}

/** The marinade's minimum time won't fit before dinner, worded as the recipe view words it. */
@Composable
private fun MarinadeWarning(caveat: TonightCaveat.MarinadeWontFit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(12.dp),
        ) {
            Icon(painterResource(R.drawable.ic_error), contentDescription = null)
            Text(
                caveatText(CaveatView.MarinadeWontFit(caveat.marinateMinHours, caveat.hoursUntilDinner)),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

/** The dish's newest cook note (#47 AC6), worded and dated as the recipe view's notes. */
@Composable
private fun LatestNoteCard(note: NoteView, modifier: Modifier = Modifier) {
    val format = rememberNoteDateFormat()
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.cook_mode_latest_note),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(note.text, style = MaterialTheme.typography.bodyLarge)
            Text(
                noteDateText(note, format),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PagerButtons(pagerState: PagerState, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val page = pagerState.currentPage
    val last = page == pagerState.pageCount - 1
    Surface(tonalElevation = 3.dp) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
        ) {
            if (page > 0) {
                OutlinedButton(
                    onClick = { scope.launch { pagerState.animateScrollToPage(page - 1) } },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.cook_mode_back), style = MaterialTheme.typography.titleMedium)
                }
            }
            Button(
                onClick = { if (last) onDone() else scope.launch { pagerState.animateScrollToPage(page + 1) } },
                modifier = Modifier.weight(1f),
            ) {
                val label = when {
                    last -> R.string.cook_mode_done
                    page == 0 -> R.string.cook_mode_start_steps
                    else -> R.string.cook_mode_next
                }
                Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/**
 * Keeps the screen on and hides the system bars (a swipe from the edge shows them for a moment)
 * while in composition; both are restored when it leaves.
 */
@Composable
private fun KeepScreenOnFullScreen() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        val controller = view.context.findActivity()?.window?.let { WindowCompat.getInsetsController(it, view) }
        val behavior = controller?.systemBarsBehavior
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            view.keepScreenOn = false
            controller?.show(WindowInsetsCompat.Type.systemBars())
            behavior?.let { controller.systemBarsBehavior = it }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Checklist lines, large enough to read at arm's length. */
private val LargeBody
    @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp)

@Preview(showBackground = true)
@Composable
private fun CookModeScreenPreview() {
    SousTheme {
        CookModeScreen(
            state = CookModeUiState.Loaded(
                title = "Garlic chicken & Rice",
                portions = 2,
                tabs = listOf(
                    CookModeTab(
                        recipeId = 1,
                        name = "Garlic chicken",
                        role = DishRole.MAIN,
                        lines = emptyList(),
                        steps = listOf(
                            CookStep.Text(2, "Whisk the lemon and oil.", emptyList(), TonightCaveat.MarinadeWontFit(4.0, 1.5)),
                            CookStep.Text(1, "Roast for 40 minutes.", emptyList()),
                        ),
                        seasonings = mapOf(2L to CookSeasoning("Lemon marinade", Seasoning.MARINATED)),
                        latestNote = NoteView(1, "Less salt next time.", LocalDate.of(2026, 12, 1), cookedOn = LocalDate.of(2026, 11, 30)),
                        page = 1,
                    ),
                    CookModeTab(
                        recipeId = 3,
                        name = "Rice",
                        role = DishRole.SIDE,
                        lines = emptyList(),
                        steps = listOf(CookStep.Text(3, "Simmer 20 minutes.", emptyList())),
                        seasonings = emptyMap(),
                        latestNote = null,
                        page = 0,
                    ),
                ),
                tab = 0,
                ticked = emptySet(),
            ),
            actions = CookModeActions(),
            timers = listOf(CookTimerView(1, "Rice · 20 minutes", Instant.parse("2026-12-12T18:20:00Z"))),
            clock = Clock.fixed(Instant.parse("2026-12-12T18:07:30Z"), ZoneOffset.UTC),
        )
    }
}
