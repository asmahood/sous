package com.asmahood.sous.ui.cook

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.gemini.GeminiAccount
import com.asmahood.sous.data.cook.CookSessionRecord
import com.asmahood.sous.data.cook.CookSessionStore
import com.asmahood.sous.data.cook.sessionKey
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.kitchen.SeasoningChoices
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.recipe.RecipeExtras
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.cook.CookSessionDish
import com.asmahood.sous.engine.cook.CookSessionPlanner
import com.asmahood.sous.engine.cook.CookStep
import com.asmahood.sous.engine.cook.StartTimes
import com.asmahood.sous.engine.cook.StartTimesDish
import com.asmahood.sous.engine.cook.StepDuration
import com.asmahood.sous.engine.match.MadeAhead
import com.asmahood.sous.engine.match.MatchedDish
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.CookNote
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.notifications.reminder.CookReminderScheduler
import com.asmahood.sous.notifications.reminder.CookReminderSpec
import com.asmahood.sous.notifications.timer.CookTimerScheduler
import com.asmahood.sous.notifications.timer.CookTimerStore
import com.asmahood.sous.notifications.timer.CookTimerTarget
import com.asmahood.sous.ui.navigation.CookMode
import com.asmahood.sous.ui.navigation.MarkCooked
import com.asmahood.sous.ui.navigation.sideSeasoningsOf
import com.asmahood.sous.ui.navigation.toTimerTarget
import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.ui.recipes.DetailLine
import com.asmahood.sous.ui.recipes.NoteView
import com.asmahood.sous.ui.recipes.RecipeDetailViewModel
import com.asmahood.sous.ui.recipes.SeasoningOverrides
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import com.asmahood.sous.ui.recipes.seasoningPickerView
import com.asmahood.sous.ui.recipes.toView
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Cook mode (#47 AC2, AC5, AC6, AC7): what's being cooked, one tab per dish. Each tab has the
 * dish's ingredient checklist, scaled and with the substitutes in use, then its steps in
 * [CookSessionPlanner]'s order (a main's rub or marinade first, or the made-ahead batch to use),
 * and the dish's latest cook note.
 *
 * A planned meal ([CookMode.mealId]) cooks its dishes at its portions with its saved substitutes.
 * A recipe off the plan cooks at [CookMode.portions] (its servings when null), with the substitutes,
 * rub or marinade and sides from the route, filtered as the Mark cooked review filters them. A
 * gone recipe, or a planned meal gone or already cooked, is [CookModeUiState.Gone].
 *
 * Before starting, each seasoned dish's checklist shows its rub, marinade, sauce and so on with
 * Change (#389): for a planned meal the choice is saved to the meal ([PlanRepository.setSeasoning]);
 * off the plan it is kept here ([SeasoningOverrides]) and carried to the Mark cooked review.
 *
 * Ticked lines, the tab in view and each tab's page are kept in the [SavedStateHandle].
 * [markCookedRoute] is where finishing goes.
 *
 * A duration in a step starts a timer (#47 AC4) through [CookTimerScheduler], carrying this cook
 * mode's route, with the seasonings chosen here (#402), so its notification opens it again.
 * [timers] are the running ones, every cook's.
 *
 * A meal of several dishes is a cook session (#395) in [CookSessionStore], which outlives the
 * screen: its eat time (the route's, else a planned meal's slot time, else now), minutes entered
 * here and the reminders at each later start ([CookReminderScheduler]). Reopening the meal, or a
 * reminder's tap, restores it; a route with another eat time starts a new one. The Start times
 * strip ([CookModeUiState.Loaded.startTimes]) shows [StartTimes]' plan of it. Stop cooking and Done
 * end it.
 *
 * Plan it with AI (#396, [planWithAi]) asks [AiCookPlan] once per tap; a plan is kept in the
 * session and shown, with its reminders, in place of the simple start times until Back to simple
 * start times. No plan keeps the simple ones and says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CookModeViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val kitchen: KitchenStateRepository,
    private val recipes: RecipeRepository,
    private val timerScheduler: CookTimerScheduler,
    private val timerStore: CookTimerStore,
    /** The time the timers count down by; the screen's countdown reads it too. */
    val clock: Clock,
    @DefaultDispatcher private val dispatcher: CoroutineDispatcher,
    private val plans: PlanRepository,
    private val sessions: CookSessionStore,
    private val reminders: CookReminderScheduler,
    /** Ends the session when the screen is closing, so the end isn't cancelled with it. */
    @ApplicationScope private val appScope: CoroutineScope,
    private val aiCookPlan: AiCookPlan,
    private val gemini: GeminiAccount,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<CookMode>()

    /** Where this cook's session is kept (#395). */
    private val sessionKey = route.toTimerTarget().sessionKey()

    /** This cook's session, when it's the one this route started (the same eat time). */
    private val session: Flow<CookSessionRecord?> =
        sessions.session(sessionKey).map { it?.takeIf { s -> s.routeEatAt == route.eatAt } }.distinctUntilChanged()

    /** One session write at a time, in order. */
    private val sessionMutex = Mutex()

    /** True once Stop cooking or Done ended the session: it isn't started again. */
    @Volatile
    private var ended = false

    /**
     * True once this screen has started or restored its session. It's only started once: one
     * cleared or replaced elsewhere since (the meal cooked, or cooked again with another eat time)
     * isn't started again.
     */
    private var opened = false

    /** Seasonings chosen here off the plan (#389), by base recipe id; null for None this time. */
    private val overrides: Flow<Map<Long, Long?>> =
        savedStateHandle.getStateFlow<LongArray?>(SEASONINGS_KEY, null).map { SeasoningOverrides.decode(it) }

    /** The dish (base recipe id) whose seasoning picker is open, while it is. */
    private val seasoningPickerFor = MutableStateFlow<Long?>(null)

    private val selection: Flow<Selection> = combine(
        savedStateHandle.getStateFlow<LongArray?>(TICKED_KEY, null),
        savedStateHandle.getStateFlow(TAB_KEY, 0),
        savedStateHandle.getStateFlow<LongArray?>(PAGES_KEY, null),
    ) { ticked, tab, pages ->
        Selection(ticked?.toSet().orEmpty(), tab, decodePages(pages))
    }

    val uiState: StateFlow<CookModeUiState> = combine(kitchen.state.filterNotNull(), overrides) { state, chosen -> target(state.snapshot, chosen) }
        .distinctUntilChanged()
        .flatMapLatest { target -> if (target == null) flowOf(CookModeUiState.Gone) else loaded(target) }
        .flowOn(dispatcher)
        .onEach { state -> if (state is CookModeUiState.Loaded && state.tabs.size > 1) viewModelScope.launch { syncSession(state) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), CookModeUiState.Loading)

    /**
     * The running timers, soonest to end first. One drops when its end passes on [clock], even
     * before its alarm (which may be late) clears it from the store.
     */
    val timers: StateFlow<List<CookTimerView>> = timerStore.timers
        .flatMapLatest { stored ->
            flow {
                var running = stored
                while (true) {
                    val now = clock.instant()
                    running = running.filter { it.endsAt.isAfter(now) }
                    emit(running.map { CookTimerView(it.id, it.label, it.endsAt) })
                    val next = running.minOfOrNull { it.endsAt } ?: break
                    delay(Duration.between(now, next).toMillis().coerceAtLeast(1))
                }
            }
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    /** Plan it with AI's own state (#396): asking, failed, the notice up. Not saved: a call ends with the screen. */
    private val aiAsk = MutableStateFlow(PlanWithAiView())

    private var aiJob: Job? = null

    /** Plan it with AI in the strip (#396): whether it shows, and the call's state. */
    val planWithAi: StateFlow<PlanWithAiView> = combine(aiCookPlan.availability(), aiAsk) { availability, ask ->
        ask.copy(shown = availability == AiAvailability.Available || availability == AiAvailability.NeedsConsent)
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), PlanWithAiView())

    private val _exactPrompt = MutableStateFlow(false)

    /**
     * True while "let timers go off on time" should show: a timer was started, exact alarms are
     * off and the prompt was never answered.
     */
    val exactPrompt: StateFlow<Boolean> = _exactPrompt.asStateFlow()

    /**
     * Starts a timer for [duration] in step [step] (an index into its steps) of tab [tab], labelled
     * "dish · the duration as written". Does nothing if the duration isn't that step's.
     */
    fun onStartTimer(tab: Int, step: Int, duration: StepDuration) {
        val loaded = uiState.value as? CookModeUiState.Loaded ?: return
        val cookTab = loaded.tabs.getOrNull(tab) ?: return
        val text = cookTab.steps.getOrNull(step) as? CookStep.Text ?: return
        if (duration !in text.durations || duration.seconds <= 0) return
        val dish = cookTab.seasonings[text.recipeId]?.name?.takeIf { text.recipeId != cookTab.recipeId } ?: cookTab.name
        val label = "$dish · ${text.text.substring(duration.range)}"
        viewModelScope.launch {
            timerScheduler.start(label, duration.seconds, currentTarget())
            if (!timerScheduler.canScheduleExact() && !timerStore.exactPromptAnswered.first()) _exactPrompt.value = true
        }
    }

    /** Cancels the running timer [id]. */
    fun onCancelTimer(id: Int) {
        viewModelScope.launch { timerScheduler.cancel(id) }
    }

    /**
     * Notifications were just allowed: timers started before that get their countdown notification
     * now (the scheduler sets every running timer again).
     */
    fun onNotificationsAllowed() {
        viewModelScope.launch { timerScheduler.reschedule() }
    }

    /** The exact-alarm prompt was answered (Allow or Not now): it isn't asked again. */
    fun onExactPromptAnswered() {
        _exactPrompt.value = false
        viewModelScope.launch { timerStore.setExactPromptAnswered() }
    }

    /** Ticks line [lineId] off the checklist, or back on. */
    fun onTickedChange(lineId: Long, ticked: Boolean) {
        val current = savedStateHandle.get<LongArray>(TICKED_KEY)?.toSet().orEmpty()
        savedStateHandle[TICKED_KEY] = (if (ticked) current + lineId else current - lineId).toLongArray()
    }

    /** Shows tab [index]; it keeps the page it was on. */
    fun onTabChange(index: Int) {
        savedStateHandle[TAB_KEY] = index.coerceAtLeast(0)
    }

    /** The tab in view moved to [page]: 0 is the checklist, n is step n. */
    fun onPageChange(page: Int) {
        val loaded = uiState.value as? CookModeUiState.Loaded ?: return
        val tab = loaded.tabs[loaded.tab]
        val pages = decodePages(savedStateHandle.get<LongArray>(PAGES_KEY)) + (tab.recipeId to page.coerceIn(0, tab.pageCount - 1))
        savedStateHandle[PAGES_KEY] = pages.flatMap { (recipeId, p) -> listOf(recipeId, p.toLong()) }.toLongArray()
    }

    /**
     * The Mark cooked review to finish on, with the route's own recipe, meal, portions and choices,
     * and the seasonings chosen here (#389).
     */
    fun markCookedRoute(): MarkCooked {
        // Done ends the cook session (#395): its reminders go.
        endSession()
        val (seasoningId, sideSeasoningIds) = chosenSeasonings()
        return MarkCooked(
            recipeId = route.recipeId,
            portions = route.portions,
            mealId = route.mealId,
            substitutes = route.substitutes,
            seasoningId = seasoningId,
            sideRecipeIds = route.sideRecipeIds,
            sideSeasoningIds = sideSeasoningIds,
        )
    }

    /**
     * The main's and the sides' seasonings (as the routes carry them), with those chosen here
     * (#389) in place of the route's.
     */
    private fun chosenSeasonings(): Pair<Long?, List<Long>> {
        val chosen = SeasoningOverrides.decode(savedStateHandle.get<LongArray>(SEASONINGS_KEY))
        val sides = sideSeasoningsOf(route.sideRecipeIds, route.sideSeasoningIds)
        val sideSeasoningIds = if (route.sideRecipeIds.any { it in chosen }) {
            route.sideRecipeIds.map { side -> (if (chosen.containsKey(side)) chosen[side] else sides[side]) ?: 0L }
        } else {
            route.sideSeasoningIds
        }
        val recipeId = route.recipeId
        val seasoningId = if (recipeId != null && chosen.containsKey(recipeId)) chosen[recipeId] else route.seasoningId
        return seasoningId to sideSeasoningIds
    }

    /**
     * The cook mode a timer or reminder reopens: this route with the seasonings chosen here, so the
     * sides' come back too (#402).
     */
    private fun currentTarget(): CookTimerTarget {
        val (seasoningId, sideSeasoningIds) = chosenSeasonings()
        return route.toTimerTarget().copy(seasoningId = seasoningId, sideSeasoningIds = sideSeasoningIds)
    }

    // ---- The cook session (#395) ----

    /**
     * The eat time is now [time]: today's, or tomorrow's when that is more than 12 hours ago. The
     * starts are planned again from now.
     */
    fun onEatAtChange(time: LocalTime) {
        val now = clock.instant()
        val today = LocalDate.now(clock).atTime(time).atZone(clock.zone).toInstant()
        val eatAt = if (today.isBefore(now.minus(Duration.ofHours(12)))) today.plus(Duration.ofDays(1)) else today
        updateSession { session ->
            session.copy(
                eatAtMillis = eatAt.toEpochMilli(),
                plannedAtMillis = now.toEpochMilli(),
                aiPlan = session.aiPlan?.copy(plannedAtMillis = now.toEpochMilli()),
            )
        }
    }

    /**
     * Plan it with AI (#396): one call. With Gemini's data notice not yet accepted, the notice
     * shows first and nothing is sent. Does nothing while a call runs.
     */
    fun onPlanWithAi() {
        if (aiJob?.isActive == true || ended) return
        aiJob = viewModelScope.launch {
            if (aiCookPlan.availability().first() == AiAvailability.NeedsConsent) {
                aiAsk.update { it.copy(notice = true, failed = false) }
            } else {
                askAi()
            }
        }
    }

    /** Turn on in Gemini's notice: accepts it (remembered, as in Settings > AI) and asks. */
    fun onAiNoticeAccept() {
        aiAsk.update { it.copy(notice = false) }
        if (aiJob?.isActive == true || ended) return
        aiJob = viewModelScope.launch {
            gemini.setAccepted(true)
            askAi()
        }
    }

    /** Not now in Gemini's notice: nothing is sent. */
    fun onAiNoticeDismiss() {
        aiAsk.update { it.copy(notice = false) }
    }

    /** Back to simple start times (#396): the AI plan and its reminders go; the simple ones come back. */
    fun onBackToSimpleTimes() {
        aiAsk.update { it.copy(failed = false) }
        updateSession { it.copy(aiPlan = null) }
    }

    private suspend fun askAi() {
        val loaded = uiState.value as? CookModeUiState.Loaded
        val startTimes = loaded?.startTimes
        val snapshot = kitchen.state.value?.snapshot
        if (loaded == null || startTimes == null || snapshot == null) return
        aiAsk.update { it.copy(asking = true, failed = false) }
        try {
            when (val outcome = aiCookPlan.plan(loaded.tabs, startTimes, snapshot)) {
                is AiCookPlan.Outcome.Planned -> updateSession { it.copy(aiPlan = outcome.plan) }
                AiCookPlan.Outcome.NeedsConsent -> aiAsk.update { it.copy(notice = true) }
                AiCookPlan.Outcome.Failed -> aiAsk.update { it.copy(failed = true) }
            }
        } finally {
            aiAsk.update { it.copy(asking = false) }
        }
    }

    /**
     * Dish [recipeId] (a tab's) takes [minutes] for this meal; null goes back to the recipe's
     * time. The other starts are planned again.
     */
    fun onDishMinutesChange(recipeId: Long, minutes: Int?) {
        if (minutes != null && minutes !in 0..MAX_DISH_MINUTES) return
        updateSession { session ->
            session.copy(minutes = if (minutes == null) session.minutes - recipeId else session.minutes + (recipeId to minutes))
        }
    }

    /** Stop cooking: the session and its reminders end; the screen closes. */
    fun onStopCooking() {
        endSession()
    }

    private fun endSession() {
        ended = true
        appScope.launch { sessionMutex.withLock { reminders.clear(sessionKey) } }
    }

    private fun updateSession(transform: (CookSessionRecord) -> CookSessionRecord) {
        if (ended) return
        viewModelScope.launch {
            sessionMutex.withLock {
                sessions.update(sessionKey) { session -> session?.takeIf { it.routeEatAt == route.eatAt }?.let(transform) ?: session }
            }
        }
    }

    /**
     * Keeps the session in step with [loaded] (a meal of several dishes): starts it (replacing one
     * for another eat time), keeps its target's seasonings current, shows the tab a reminder's tap
     * asked for and sets the reminders at the strip's starts.
     */
    private suspend fun syncSession(loaded: CookModeUiState.Loaded) = sessionMutex.withLock {
        if (ended) return@withLock
        val now = clock.instant()
        val target = currentTarget()
        val stored = sessions.session(sessionKey).first()
        val ours = stored?.takeIf { it.routeEatAt == route.eatAt }
        if (opened && ours == null) return@withLock
        opened = true
        if (ours == null) {
            if (stored != null) reminders.clear(sessionKey)
            val eatAt = defaultEatAt(now)
            sessions.update(sessionKey) {
                CookSessionRecord(sessionKey, target, now.toEpochMilli(), routeEatAt = route.eatAt, eatAtMillis = eatAt.toEpochMilli())
            }
            // Stored, it comes back as a new state with the strip, which sets the reminders.
            return@withLock
        }
        val openTab = ours.openTab
        if (ours.target != target || openTab != null) {
            sessions.update(sessionKey) { it?.copy(target = target, openTab = null) }
        }
        if (openTab != null) {
            loaded.tabs.indexOfFirst { it.recipeId == openTab }.takeIf { it >= 0 }?.let { onTabChange(it) }
        }
        val startTimes = loaded.startTimes ?: return@withLock
        val specs = startTimes.ai?.let { ai ->
            // An AI plan's lines at the same moment are one reminder, opening the first one's dish (#396).
            ai.lines.groupBy { it.at }.map { (at, group) ->
                val recipeId = group.firstNotNullOfOrNull { line -> line.tab?.let { loaded.tabs[it].recipeId } }
                CookReminderSpec(at = at, recipeId = recipeId, text = group.joinToString(AI_LINE_SEPARATOR) { it.text })
            }
        } ?: startTimes.groups().map { group ->
            CookReminderSpec(at = group.first().startAt, recipeId = group.first().recipeId, dishes = group.map { it.name })
        }
        reminders.replace(sessionKey, specs)
        if (specs.any { it.at.isAfter(now) } && !reminders.canScheduleExact() && !timerStore.exactPromptAnswered.first()) {
            _exactPrompt.value = true
        }
    }

    /**
     * When a new session eats: the route's eat time; for a planned meal, its slot's meal time
     * (dinner time or noon, #392 AC7); else now.
     */
    private fun defaultEatAt(now: Instant): Instant {
        route.eatAt?.let { return Instant.ofEpochMilli(it) }
        val mealId = route.mealId ?: return now
        val snapshot = kitchen.state.value?.snapshot ?: return now
        val slot = snapshot.cookSlotOf(mealId) ?: return now
        return slot.date.atTime(MarinadeTiming.mealTime(snapshot.settings, slot.mealType)).atZone(snapshot.zone).toInstant()
    }

    // ---- Seasonings (#389) ----

    /** Opens the seasoning picker for dish [baseId] (a main or side). */
    fun onOpenSeasoningPicker(baseId: Long) {
        seasoningPickerFor.value = baseId
    }

    fun onDismissSeasoningPicker() {
        seasoningPickerFor.value = null
    }

    /**
     * The picker's choice for its dish: [seasoningId], or None this time when null. For a planned
     * meal it's saved to the meal; off the plan it's kept here and cooked with.
     */
    fun onChooseSeasoning(seasoningId: Long?) {
        val baseId = seasoningPickerFor.value ?: return
        seasoningPickerFor.value = null
        val mealId = route.mealId
        if (mealId == null) {
            val chosen = SeasoningOverrides.decode(savedStateHandle.get<LongArray>(SEASONINGS_KEY))
            savedStateHandle[SEASONINGS_KEY] = SeasoningOverrides.encode(chosen + (baseId to seasoningId))
            return
        }
        val snapshot = kitchen.state.value?.snapshot ?: return
        val dish = snapshot.dishesOf(mealId).firstOrNull { it.recipeId == baseId && (it.role == DishRole.MAIN || it.role == DishRole.SIDE) } ?: return
        viewModelScope.launch {
            try {
                plans.setSeasoning(mealId, seasoningId, forDishId = dish.id.takeIf { dish.role == DishRole.SIDE })
            } catch (_: SQLiteException) {
                // The meal keeps its seasoning; the checklist shows it.
            }
        }
    }

    // ---- Building the state ----

    private data class Selection(val ticked: Set<Long>, val tab: Int, val pages: Map<Long, Int>)

    /** [forRecipeId]: for a seasoning that goes with a side, that side's recipe id (#364); else null. */
    private data class Dish(val recipeId: Long, val name: String, val role: DishRole, val forRecipeId: Long? = null)

    /** What's being cooked; distinct only when the dishes, portions or choices change. */
    private data class Target(
        val title: String,
        val dishes: List<Dish>,
        val portions: Int,
        val mealId: Long?,
        val chosen: Map<Long, Long?>,
        /** Off the plan, the dishes cooked with None this time picked here (#389). */
        val noneChosen: Set<Long> = emptySet(),
    ) {
        val main: Dish? get() = dishes.firstOrNull { it.role == DishRole.MAIN }

        /** The rub or marinade matched with the main; null without a main or one. */
        val mainSeasoning: Dish? get() = main?.let { dishes.firstOrNull { it.role == DishRole.SEASONING && it.forRecipeId == null } }

        /** The dishes matched on their own: every one but [mainSeasoning]. */
        val matched: List<Dish> get() = dishes - setOfNotNull(mainSeasoning)

        /** The tab a dish's lines go on: a seasoning's go on its side's, else on the main's when there is one. */
        fun tabOf(dish: Dish): Long = if (dish.role == DishRole.SEASONING) {
            dish.forRecipeId ?: main?.recipeId ?: dish.recipeId
        } else {
            dish.recipeId
        }
    }

    /** Null when the recipe or meal is gone, or the meal is already cooked. */
    private fun target(snapshot: KitchenSnapshot, overridden: Map<Long, Long?>): Target? {
        val mealId = route.mealId
        if (mealId != null) {
            val meal = snapshot.meals.firstOrNull { it.id == mealId }?.takeIf { it.status == MealStatus.PLANNED } ?: return null
            val dishes = snapshot.dishesOf(mealId).mapNotNull { dish ->
                val forSide = snapshot.baseOf(dish)?.takeIf { dish.role == DishRole.SEASONING && it.role == DishRole.SIDE }
                dish.recipeId?.let { snapshot.recipe(it) }?.let { Dish(it.id, it.name, dish.role, forSide?.recipeId) }
            }.distinctBy { it.recipeId }
            if (dishes.isEmpty()) return null
            return Target(
                title = dishes.joinToString(" & ") { it.name },
                dishes = dishes,
                portions = meal.portions.coerceIn(1, MAX_PORTIONS),
                mealId = mealId,
                chosen = emptyMap(),
            )
        }
        val recipe = route.recipeId?.let { snapshot.recipe(it) } ?: return null
        val sides = route.sideRecipeIds.distinct()
            .filter { it != recipe.id }
            .mapNotNull { snapshot.recipe(it) }
            .filter { it.type in MEAL_TYPES }
        val hasMeal = recipe.type in MEAL_TYPES || sides.isNotEmpty()
        // A seasoning chosen here (#389) wins over the one the route came with.
        val seasoning = (if (overridden.containsKey(recipe.id)) overridden[recipe.id] else route.seasoningId)
            ?.let { snapshot.recipe(it) }
            ?.takeIf { it.id != recipe.id && it.type in SEASONING_TYPES && hasMeal }
        // Each side's own seasoning, glaze or dressing (#364), when it still is one.
        val chosen = sideSeasoningsOf(route.sideRecipeIds, route.sideSeasoningIds)
        val sideSeasonings = sides.mapNotNull { side ->
            (if (overridden.containsKey(side.id)) overridden[side.id] else chosen[side.id])?.let { snapshot.recipe(it) }
                ?.takeIf { it.type in SEASONING_TYPES }
                ?.let { Dish(it.id, it.name, DishRole.SEASONING, forRecipeId = side.id) }
        }
        val first = Dish(recipe.id, recipe.name, if (recipe.type in MEAL_TYPES) DishRole.MAIN else DishRole.SEASONING)
        // One tab per recipe, as for a planned meal: a rub on the main and a side shows once.
        val dishes = (
            listOf(first) +
                sides.map { Dish(it.id, it.name, DishRole.SIDE) } +
                listOfNotNull(seasoning?.let { Dish(it.id, it.name, DishRole.SEASONING) }) +
                sideSeasonings
            ).distinctBy { it.recipeId }
        return Target(
            title = dishes.joinToString(" & ") { it.name },
            dishes = dishes,
            portions = (route.portions ?: recipe.servings).coerceIn(1, MAX_PORTIONS),
            mealId = null,
            chosen = RecipeDetailViewModel.decodeChosen(route.substitutes),
            noneChosen = overridden.filterValues { it == null }.keys,
        )
    }

    private fun loaded(target: Target): Flow<CookModeUiState> {
        val matches = combine(target.matched.map { dish -> matchOf(target, dish) }) { it.toList() }
        val extras = combine(target.dishes.map { recipes.observeRecipeExtras(it.recipeId) }) { it.toList() }
        val picker = seasoningPickerFor.flatMapLatest { baseId ->
            if (baseId == null) flowOf(null) else kitchen.observeSeasoningChoices(baseId, target.portions, target.mealId).map { baseId to it }
        }.onStart { emit(null) }
        val pickerAndSession = combine(picker, session) { p, s -> p to s }
        return combine(kitchen.state.filterNotNull(), matches, extras, selection, pickerAndSession) { state, m, e, s, (p, session) ->
            val built = build(state.snapshot, target, target.matched.zip(m).toMap(), target.dishes.zip(e).toMap(), s)
            if (built is CookModeUiState.Loaded) {
                built.copy(
                    seasoningPicker = pickerView(state.snapshot, target, built, p),
                    startTimes = session?.takeIf { built.tabs.size > 1 }?.let { startTimesView(state.snapshot, built.tabs, it) },
                )
            } else {
                built
            }
        }
    }

    /** The open picker for its tab's dish, from [choices]; null while it's closed. */
    private fun pickerView(snapshot: KitchenSnapshot, target: Target, loaded: CookModeUiState.Loaded, choices: Pair<Long, SeasoningChoices>?): SeasoningPickerView? {
        val (baseId, offered) = choices ?: return null
        val row = loaded.tabs.firstNotNullOfOrNull { tab -> tab.seasoning?.takeIf { it.baseId == baseId } } ?: return null
        val base = snapshot.recipe(baseId)
        return seasoningPickerView(
            baseId = baseId,
            kind = row.kind,
            protein = base?.mainProtein?.takeIf { it != Protein.NONE } ?: Protein.VEGETABLES.takeIf { base?.type == RecipeType.SIDE },
            portions = target.portions,
            mealId = target.mealId,
            choices = offered,
            selected = row.selectedId,
            noneChosen = row.noneChosen,
        )
    }

    /**
     * Tab dish [dish]'s seasoning row (#389) when it's a seasoned main or side: the seasoning dish
     * that goes with it, or none.
     */
    private fun seasoningRow(snapshot: KitchenSnapshot, target: Target, dish: Dish): SeasoningUi? {
        if (dish.role != DishRole.MAIN && dish.role != DishRole.SIDE) return null
        val base = snapshot.recipe(dish.recipeId) ?: return null
        val kind = SeasoningRules.normalise(base.type, base.seasoning).takeIf { it != Seasoning.NONE } ?: return null
        val seasoning = target.dishes.firstOrNull { it.role == DishRole.SEASONING && it.forRecipeId == dish.recipeId }
            ?: target.mainSeasoning.takeIf { dish == target.main }
        return SeasoningUi(kind, seasoning?.recipeId, seasoning?.name, base.id, noneChosen = seasoning == null && base.id in target.noneChosen)
    }

    private fun matchOf(target: Target, dish: Dish): Flow<RecipeMatch?> = kitchen.observeMatch(
        recipeId = dish.recipeId,
        portions = target.portions,
        forMealId = target.mealId,
        chosen = target.chosen,
        seasoningId = target.mainSeasoning?.recipeId?.takeIf { dish == target.main },
    )

    private fun build(
        snapshot: KitchenSnapshot,
        target: Target,
        matches: Map<Dish, RecipeMatch?>,
        extras: Map<Dish, RecipeExtras?>,
        selection: Selection,
    ): CookModeUiState {
        // A dish deleted meanwhile drops out; without its main, or anything, the cook is gone.
        val main = target.main
        if (main != null && (matches[main] == null || extras[main] == null)) return CookModeUiState.Gone
        val seasoning = target.mainSeasoning?.takeIf { extras[it] != null }
        val dishes = target.dishes.filter { extras[it] != null && (it == seasoning || matches[it] != null) }
        if (dishes.isEmpty()) return CookModeUiState.Gone
        val mainMatch = main?.let { matches[it] }
        val madeAhead = dishes.filter { it.role == DishRole.SEASONING && MadeAhead.batchFor(snapshot, it.recipeId, snapshot.today) != null }
        val session = CookSessionPlanner.plan(
            dishes = dishes.map { CookSessionDish(it.recipeId, it.name, it.role, extras.getValue(it)!!.steps, it.forRecipeId) },
            madeAheadSeasoningIds = madeAhead.map { it.recipeId }.toSet(),
            marinadeWontFit = mainMatch?.caveats?.filterIsInstance<TonightCaveat.MarinadeWontFit>()?.firstOrNull(),
        )
        val linesByTab = dishes.filter { it in matches }.groupBy { target.tabOf(it) }
            .mapValues { (_, onTab) -> onTab.flatMap { lines(matches.getValue(it)!!, snapshot) } }
        val seasonings = dishes.associate { dish ->
            val base = (dish.forRecipeId ?: main?.recipeId)?.let { snapshot.recipe(it) }
            dish.recipeId to CookSeasoning(dish.name, seasoningKind(snapshot.recipe(dish.recipeId)?.type, base?.type))
        }
        val tabs = session.tabs.map { tab ->
            val notes = dishes.first { it.recipeId == tab.recipeId }.let { extras.getValue(it)!!.notes }
            val pageCount = tab.steps.size + 1
            CookModeTab(
                recipeId = tab.recipeId,
                name = tab.name,
                role = tab.role,
                lines = linesByTab[tab.recipeId].orEmpty(),
                steps = tab.steps,
                seasonings = tab.steps.map { it.recipeId }.filter { it != tab.recipeId }.distinct().associateWith { seasonings.getValue(it) },
                latestNote = notes.firstOrNull()?.toView(snapshot),
                page = (selection.pages[tab.recipeId] ?: 0).coerceIn(0, pageCount - 1),
                seasoning = target.dishes.firstOrNull { it.recipeId == tab.recipeId }?.let { seasoningRow(snapshot, target, it) },
            )
        }
        return CookModeUiState.Loaded(
            title = target.title,
            portions = target.portions,
            tabs = tabs,
            tab = selection.tab.coerceIn(0, tabs.size - 1),
            ticked = selection.ticked,
        )
    }

    /**
     * The Start times strip (#395) for [tabs] (several), planned from [session]'s eat time at its
     * planning time. A tab's minutes are its dish's prep + cook minutes plus those of its rub, glaze
     * and so on (unless made ahead), or the minutes entered here; a main or side made ahead counts
     * as reheated.
     */
    private fun startTimesView(snapshot: KitchenSnapshot, tabs: List<CookModeTab>, session: CookSessionRecord): StartTimesView {
        val recipeMinutes = tabs.associate { tab -> tab.recipeId to recipeMinutesOf(snapshot, tab) }
        val madeAhead = tabs.filter { (it.role == DishRole.MAIN || it.role == DishRole.SIDE) && MadeAhead.batchFor(snapshot, it.recipeId, snapshot.today) != null }
            .map { it.recipeId }.toSet()
        val plan = StartTimes.plan(
            dishes = tabs.map { tab ->
                val entered = session.minutes[tab.recipeId]
                StartTimesDish(tab.recipeId, entered ?: recipeMinutes[tab.recipeId], madeAhead = entered == null && tab.recipeId in madeAhead)
            },
            eatAt = session.eatAt,
            now = session.plannedAt,
        )
        val unknown = plan.unknown.toSet()
        val ai = session.aiPlan?.timed(session.eatAt)?.let { timed ->
            AiPlanView(
                readyAt = timed.readyAt,
                shifted = timed.shifted,
                lines = timed.lines.map { (at, line) ->
                    val index = line.recipeId?.let { id -> tabs.indexOfFirst { it.recipeId == id } }?.takeIf { it >= 0 }
                    AiPlanLineView(at, line.text, index, index?.let { tabs[it].name })
                },
            )
        }
        return StartTimesView(
            eatAt = session.eatAt,
            readyAt = plan.readyAt,
            shifted = plan.shifted,
            dishes = plan.starts.map { start ->
                val index = tabs.indexOfFirst { it.recipeId == start.dishId }
                StartTimeRow(
                    recipeId = start.dishId,
                    tab = index,
                    name = tabs[index].name,
                    startAt = start.startAt,
                    minutes = start.minutes,
                    recipeMinutes = recipeMinutes[start.dishId],
                    edited = start.dishId in session.minutes,
                    unknown = start.dishId in unknown,
                    madeAhead = session.minutes[start.dishId] == null && start.dishId in madeAhead,
                )
            },
            ai = ai,
        )
    }

    /**
     * [tab]'s dish's prep + cook minutes, plus its seasonings' (those not made ahead, with times);
     * null when the dish itself has none.
     */
    private fun recipeMinutesOf(snapshot: KitchenSnapshot, tab: CookModeTab): Int? {
        val own = snapshot.recipe(tab.recipeId)?.let { StartTimesDish.totalMinutes(it.prepMinutes, it.cookMinutes) } ?: return null
        val seasonings = tab.steps.filter { it.recipeId != tab.recipeId && it !is CookStep.UseMadeAhead }.map { it.recipeId }.distinct()
        return own + seasonings.sumOf { id -> snapshot.recipe(id)?.let { StartTimesDish.totalMinutes(it.prepMinutes, it.cookMinutes) } ?: 0 }
    }

    /** [match]'s lines as the recipe view shows them; a rub or marinade's at its own scale. */
    private fun lines(match: RecipeMatch, snapshot: KitchenSnapshot): List<DetailLine> = match.lines.map { line ->
        val factor = if (line.dish == MatchedDish.SEASONING) match.seasoning?.factor ?: 1.0 else match.recipe.factor
        line.toView(factor, snapshot)
    }

    /** Worded and dated as the recipe view's notes. */
    private fun CookNote.toView(snapshot: KitchenSnapshot) = NoteView(
        id = id,
        text = text,
        addedOn = createdAt.atZone(snapshot.zone).toLocalDate(),
        cookedOn = mealId?.let { id -> snapshot.meals.firstOrNull { it.id == id } }?.let { snapshot.mealDate(it) },
        edited = updatedAt.isAfter(createdAt),
    )

    companion object {
        const val MAX_PORTIONS = 99

        /** The most minutes a dish can be given in the Start times strip: a day. */
        const val MAX_DISH_MINUTES = 24 * 60

        /** Between an AI plan's lines that share a reminder (#396). */
        const val AI_LINE_SEPARATOR = " · "

        /** Where the ticked recipe line ids are kept. */
        const val TICKED_KEY = "ticked"

        /** Where the index of the tab in view is kept. */
        const val TAB_KEY = "tab"

        /** Where each tab's page is kept, as pairs of the tab's recipe id and its page. */
        const val PAGES_KEY = "pages"

        /** Where the seasonings chosen off the plan are kept ([SeasoningOverrides]). */
        const val SEASONINGS_KEY = "seasonings"

        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private val MEAL_TYPES = RecipeTypes.PLANNABLE
        private val SEASONING_TYPES = SeasoningRules.SEASONING_TYPES

        private fun decodePages(encoded: LongArray?): Map<Long, Int> =
            encoded?.toList()?.chunked(2)?.filter { it.size == 2 }?.associate { (recipeId, page) -> recipeId to page.toInt() }.orEmpty()
    }
}

/**
 * How a dish of [type] seasons a base of [baseType] (#364): a spice rub is a side's Seasoning and a
 * main's Rub; a marinade, glaze, dressing or sauce is what it says. [Seasoning.NONE] for anything else.
 */
internal fun seasoningKind(type: RecipeType?, baseType: RecipeType?): Seasoning = when (type) {
    RecipeType.SPICE_RUB -> if (baseType == RecipeType.SIDE) Seasoning.SEASONED else Seasoning.RUBBED
    RecipeType.MARINADE -> Seasoning.MARINATED
    RecipeType.GLAZE -> Seasoning.GLAZED
    RecipeType.DRESSING -> Seasoning.DRESSED
    RecipeType.SAUCE -> Seasoning.SAUCED
    RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT, null -> Seasoning.NONE
}
