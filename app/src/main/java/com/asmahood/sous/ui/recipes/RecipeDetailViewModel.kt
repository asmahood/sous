package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.grocery.GroceryAdds
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.note.CookNoteRepository
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SetSeasoningResult
import com.asmahood.sous.data.plan.SetSubstitutionResult
import com.asmahood.sous.data.recipe.RecipeExtras
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.match.LineMatch
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.MatchedDish
import com.asmahood.sous.engine.match.PresenceCheck
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.match.SubstitutePart
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.pairing.SeasoningOption
import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.ui.nutrition.toView
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.SubstituteOption
import com.asmahood.sous.engine.snapshot.RecipeCook
import com.asmahood.sous.engine.snapshot.RecipeHistory
import com.asmahood.sous.engine.snapshot.SeasoningPairing
import com.asmahood.sous.engine.substitution.SubstituteChoice
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.GlobalUnit
import com.asmahood.sous.engine.units.Plurals
import com.asmahood.sous.engine.units.ShortfallFormatter
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.ui.history.usedSubstitutes
import com.asmahood.sous.ui.kitchen.formatAmount
import com.asmahood.sous.ui.navigation.RecipeDetail
import com.asmahood.sous.ui.plan.MealAdded
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.suggest.suggestionReasons
import com.asmahood.sous.ui.suggest.toReasonUi
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.trackWait
import com.asmahood.sous.ai.unavailableMessage
import com.asmahood.sous.data.substitution.SubstitutionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.net.URI
import java.net.URISyntaxException
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One recipe, read-only (#8): its basics, cuisines and tags, each ingredient line's stock status,
 * the readiness bucket and tonight caveats, its cook history and notes, and its steps. Everything
 * follows the kitchen state, so statuses change as inventory does without leaving (#8 AC5).
 *
 * The lines are matched at the portions chosen with the portions control (#153), the recipe's own
 * servings until the user changes it. Opened from a planned meal's slot ([RecipeDetail.mealId]), it
 * starts at that meal's portions and is matched in its context: what the meal has reserved counts as
 * available, and its lines don't say it's reserved for the meal itself (#40). Scaling only changes what's shown: the saved recipe and its
 * times never change. The choice is kept in the [SavedStateHandle], so it survives rotation and
 * process death, but opening the recipe again starts back at its own servings. The menu duplicates the recipe (the screen then opens the copy) and deletes it after
 * confirming; once it's gone the state is [RecipeDetailUiState.Gone] and the screen leaves.
 *
 * An Almost recipe's Add missing to list (#33 AC2) puts what each missing or short line still needs,
 * at the chosen portions, on the grocery list as manual items for the recipe; a line's own button
 * (#26 AC4) puts that whole line there. Adding again replaces the recipe's item for the ingredient
 * rather than adding another, and the snackbar offers Undo ([groceryAdd]).
 *
 * A line an in-stock substitute covers says so, with the substitute's amounts and note (#30 AC2),
 * and can switch to another substitute in stock or back to the original (#30 AC3). Opened from a
 * planned meal, the switch is saved to the meal ([PlanRepository.setSubstitution]), so the plan,
 * the grocery list and the cook review follow it; otherwise it is kept here, like the portions, and
 * passed to the match. A line using the original by choice offers the substitute back when one is in
 * stock: that is found by matching once more with those lines picking a substitute.
 *
 * A rubbed or marinated recipe has a seasoning slot (#14 AC3): the rub or marinade matched with it,
 * its lines scaled to the base's portions and in the same bucket and Add missing to list (#14 AC5,
 * #13 AC6), its made-ahead batch standing in for them (#14 AC6), and for a marinade how long to
 * marinate (#15 AC2). Opened from a planned meal it is the meal's SEASONING dish, and the picker's
 * choice is saved to the meal ([PlanRepository.setSeasoning]); otherwise it is the choice made here,
 * kept like the portions, else the one [com.asmahood.sous.engine.pairing.SeasoningPicker.defaultPick]
 * pre-selects. The picker offers only those that suit the base's protein until that is turned off
 * (#14 AC2), ordered by pairing rating then readiness (#14 AC4).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecipeDetailViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val recipes: RecipeRepository,
    private val kitchen: KitchenStateRepository,
    tags: TagRepository,
    private val groceryAdds: GroceryAdds,
    private val plans: PlanRepository,
    private val notes: CookNoteRepository,
    private val substitutions: SubstitutionRepository,
    private val aiSubstitutes: AiSubstitutes,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<RecipeDetail>()
    private val recipeId = route.recipeId

    /** The planned meal the recipe was opened from, whose own reservations count as available. */
    private val mealId = route.mealId

    /** The slot the recipe was suggested for, when opened from a suggestion (#32 AC3). */
    private val suggestedSlot = route.suggestedSlot

    /** The portions to match at; null for the recipe's own servings. */
    private val portions: StateFlow<Int?> = savedStateHandle.getStateFlow(PORTIONS_KEY, null)

    /** The substitutes chosen here, off the plan: recipe line id to substitution id, null for the original. */
    private val chosen: Flow<Map<Long, Long?>> =
        savedStateHandle.getStateFlow<LongArray?>(CHOSEN_KEY, null).map { decodeChosen(it) }.distinctUntilChanged()

    /** The rub or marinade chosen here, off the plan: its id, [NONE_THIS_TIME], or null for the default. */
    private val seasoningChoice: StateFlow<Long?> = savedStateHandle.getStateFlow(SEASONING_KEY, null)

    /** The picker offers only rubs or marinades that suit the base's protein (#14 AC2). */
    private val suitsOnly: StateFlow<Boolean> = savedStateHandle.getStateFlow(SUITS_ONLY_KEY, true)

    /** Whether the seasoning picker is open; its options are matched only meanwhile. */
    private val pickerOpen: StateFlow<Boolean> = savedStateHandle.getStateFlow(PICKER_OPEN_KEY, false)

    private val busy = MutableStateFlow(false)
    private val confirmDelete = MutableStateFlow<ConfirmDelete?>(null)

    private val _events = Channel<RecipeDetailEvent>(Channel.BUFFERED)

    /** Duplicate's copy to open, and failures for a snackbar. */
    val events: Flow<RecipeDetailEvent> = _events.receiveAsFlow()

    /** The latest add to the grocery list and its Undo. */
    val groceryAdd = GroceryAddUndo(groceryAdds, viewModelScope) {
        _events.send(RecipeDetailEvent.Failed(RecipeMenuAction.ADD_TO_LIST))
    }

    /** The match the screen shows now, for adding to the grocery list what it shows. */
    @Volatile
    private var shownMatch: RecipeMatch? = null

    /** Whether the shown match is for a planned meal, whose substitutes are saved to it. */
    @Volatile
    private var shownPlanned: Boolean = false

    /** The snapshot the shown match was read from, for asking AI about one of its lines. */
    @Volatile
    private var shownSnapshot: KitchenSnapshot? = null

    private val _aiSheet = MutableStateFlow<AiSubstituteSheet?>(null)

    /** The Ask for a substitute sheet, while it's open (#50). */
    val aiSheet: StateFlow<AiSubstituteSheet?> = _aiSheet.asStateFlow()

    /** The request running for the sheet; cancelled with it. */
    private var askJob: Job? = null

    /** What the sheet's [AiSubstituteSheet.Suggestions] show, in order. */
    private var suggestions: List<AiSuggestion> = emptyList()

    private val states = kitchen.state.filterNotNull()

    /**
     * The portions shown before the user picks any: the planned meal's when opened from one still
     * planned, else the recipe's servings; null until the kitchen state has the recipe.
     */
    private val defaultPortions: Flow<Int?> = states.map { state ->
        val snapshot = state.snapshot
        snapshot.recipe(recipeId)?.let { recipe ->
            mealId?.let { id -> snapshot.plannedCookMeals().firstOrNull { it.meal.id == id }?.meal?.portions } ?: recipe.servings
        }
    }.distinctUntilChanged()

    /** The portions chosen, else the default; null until the kitchen state has the recipe. */
    private val chosenPortions: Flow<Int?> =
        combine(defaultPortions, portions) { default, chosen -> default?.let { chosen ?: it } }.distinctUntilChanged()

    /** Whether [mealId] is a meal still planned, whose substitute choices are saved to it. */
    private val planned: Flow<Boolean> =
        states.map { state -> mealId != null && state.snapshot.plannedCookMeals().any { it.meal.id == mealId } }.distinctUntilChanged()

    /**
     * Where the seasoning comes from: not at all (the recipe isn't rubbed or marinated), the planned
     * meal's SEASONING dish, or this view.
     */
    private val seasoningSource: Flow<SeasoningSource> =
        states.map { state ->
            val snapshot = state.snapshot
            val kind = snapshot.recipe(recipeId)?.seasoning ?: Seasoning.NONE
            when {
                kind == Seasoning.NONE -> SeasoningSource.NotSeasoned
                mealId != null && snapshot.plannedCookMeals().any { it.meal.id == mealId } -> SeasoningSource.Planned(
                    snapshot.dishesOf(mealId)
                        .firstOrNull { it.role == DishRole.SEASONING && it.recipeId != null && snapshot.baseOf(it)?.recipeId == recipeId }
                        ?.recipeId
                        ?.takeIf { snapshot.recipe(it)?.type == kind.seasoningType },
                )
                else -> SeasoningSource.Here(kind.seasoningType)
            }
        }.distinctUntilChanged()

    /**
     * The rub or marinade to match at [portions]: the planned meal's, else the one chosen here if it
     * still exists, else the default pick; null for none.
     */
    private fun seasoningAt(portions: Int): Flow<Long?> =
        combine(seasoningSource, seasoningChoice, states) { source, choice, state ->
            when (source) {
                SeasoningSource.NotSeasoned -> Pick.Fixed(null)
                is SeasoningSource.Planned -> Pick.Fixed(source.recipeId)
                is SeasoningSource.Here -> when {
                    choice == NONE_THIS_TIME -> Pick.Fixed(null)
                    choice != null && state.snapshot.recipe(choice)?.type == source.type -> Pick.Fixed(choice)
                    else -> Pick.Default
                }
            }
        }.distinctUntilChanged().flatMapLatest { pick ->
            when (pick) {
                is Pick.Fixed -> flowOf(pick.recipeId)
                Pick.Default -> kitchen.observeDefaultSeasoning(recipeId, portions, mealId)
            }
        }

    /** What to match: the portions, the substitutes chosen here unless they're saved to a planned meal, and the seasoning. */
    private val request: Flow<MatchRequest?> =
        combine(chosenPortions, chosen, planned) { p, c, isPlanned -> Triple(p, c, isPlanned) }
            .distinctUntilChanged()
            .flatMapLatest { (p, c, isPlanned) ->
                if (p == null) {
                    flowOf(null)
                } else {
                    seasoningAt(p).map { seasoning -> MatchRequest(p, if (isPlanned) emptyMap() else c, isPlanned, seasoning) }
                }
            }
            .distinctUntilChanged()

    /** The recipe matched as [request] asks, in the planned meal's context if any; null until the kitchen state has the recipe. */
    private val match: Flow<Matched?> =
        request.flatMapLatest { r ->
            if (r == null) {
                flowOf(null)
            } else {
                kitchen.observeMatch(recipeId, r.portions, mealId, r.chosen, r.seasoningId).map { m -> m?.let { Matched(it, r) } }
            }
        }

    /**
     * The match again with each line that uses the original by choice picking a substitute (the
     * first defined for it, else the best in stock), to tell which of them have one in stock; null
     * when no line uses the original by choice.
     */
    private val probe: Flow<RecipeMatch?> =
        combine(match, states) { m, state -> m?.let { probeRequest(it, state.snapshot) } }
            .distinctUntilChanged()
            .flatMapLatest { r -> if (r == null) flowOf(null) else kitchen.observeMatch(recipeId, r.portions, mealId, r.chosen, r.seasoningId) }

    /** The match, the probe and the snapshot it was read from, together. */
    private val shown: Flow<Shown?> =
        combine(match, probe, states) { m, p, state -> m?.let { Shown(it, p, state.snapshot) } }

    private val history: Flow<HistoryAt> =
        states.map {
            val snapshot = it.snapshot
            HistoryAt(
                snapshot.historyOf(recipeId),
                snapshot.cooksOf(recipeId),
                snapshot.pairingsWith(recipeId),
                it.today,
                snapshot.zone,
                snapshot.settings.dinnerPortions,
            )
        }.distinctUntilChanged()

    private val labels: Flow<Pair<List<String>, List<String>>> =
        combine(tags.observeRecipeCuisines(recipeId), tags.observeRecipeTags(recipeId)) { c, t ->
            c.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER) to t.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER)
        }

    /**
     * The picker's options while it's open, at the portions matched and in the planned meal's context:
     * those that suit the base's protein unless [suitsOnly] is off, plus all of them to find the one
     * chosen when the filter hides it. Null while it's closed.
     */
    private val pickerOptions: Flow<PickerOptions?> =
        combine(pickerOpen, suitsOnly, chosenPortions) { open, only, p -> Triple(open, only, p) }
            .distinctUntilChanged()
            .flatMapLatest { (open, only, p) ->
                when {
                    !open || p == null -> flowOf(null)
                    !only -> kitchen.observeSeasoningOptions(recipeId, p, suitsOnly = false, mealId).map { PickerOptions(false, it, it) }
                    else -> combine(
                        kitchen.observeSeasoningOptions(recipeId, p, suitsOnly = true, mealId),
                        kitchen.observeSeasoningOptions(recipeId, p, suitsOnly = false, mealId),
                    ) { suiting, all -> PickerOptions(true, suiting, all) }
                }
            }

    /**
     * Busy, the Delete confirmation, the chosen portions and the picker's options. The portions skip
     * the match, which runs off the main thread, so the control and Cooked it follow a tap at once (#190).
     */
    private val actions: Flow<Actions> = combine(busy, confirmDelete, chosenPortions, pickerOptions, ::Actions)

    /**
     * Every reason the recipe is suggested for [suggestedSlot], scored there as the kitchen changes
     * (#32 AC3); null when it wasn't opened from a suggestion, or can't be scored.
     */
    private val whyThis: Flow<List<ReasonUi>?> =
        suggestedSlot?.let { slot ->
            states.map { state -> suggestionReasons(state, recipeId, slot.date, slot.mealType)?.all?.toReasonUi(state, slot.date) }
                .distinctUntilChanged()
        } ?: flowOf(null)

    val uiState: StateFlow<RecipeDetailUiState> =
        combine(recipes.observeRecipeExtras(recipeId), shown, history, labels, actions) { extras, m, h, (cuisines, tagNames), a ->
            when {
                // The database is the truth for whether it exists; the kitchen state can lag a moment behind.
                extras == null -> RecipeDetailUiState.Gone
                m == null -> RecipeDetailUiState.Loading
                else -> {
                    val view = toView(m, extras, h, cuisines, tagNames)
                    RecipeDetailUiState.Loaded(
                        recipe = view,
                        busy = a.busy,
                        confirmDelete = a.confirmDelete,
                        portions = a.portions ?: m.matched.match.recipe.portions,
                        substitutes = m.matched.request.chosen,
                        seasoningId = m.matched.match.seasoning?.recipe?.id,
                        picker = view.seasoning?.let { slot -> a.picker?.toView(slot, m.matched.match.seasoning?.recipe?.id) },
                    )
                }
            }
        }.combine(whyThis) { state, why -> if (state is RecipeDetailUiState.Loaded) state.copy(whyThis = why) else state }
            .combine(aiSubstitutes.availability()) { state, ai ->
                if (state is RecipeDetailUiState.Loaded) state.copy(aiSubstitutes = ai == AiAvailability.Available) else state
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), RecipeDetailUiState.Loading)

    private val loaded: RecipeDetailUiState.Loaded? get() = uiState.value as? RecipeDetailUiState.Loaded

    init {
        // From an Almost card: open that line's sheet once, if it still qualifies when the recipe loads.
        val askLineId = route.askLineId
        if (askLineId != null && savedStateHandle.get<Boolean>(ASKED_KEY) != true) {
            viewModelScope.launch {
                val state = uiState.first { it !is RecipeDetailUiState.Loading }
                savedStateHandle[ASKED_KEY] = true
                val ready = state is RecipeDetailUiState.Loaded && state.aiSubstitutes &&
                    state.recipe.lines.any { it.lineId == askLineId && it.canAskForSubstitute }
                if (ready) onAskSubstitute(askLineId)
            }
        }
    }

    /**
     * Ask for a substitute on line [lineId] (#50 AC1-AC2): asks AI with the line as shown, and the
     * sheet shows the request running, then the suggestions in stock, none, or what went wrong.
     */
    fun onAskSubstitute(lineId: Long) {
        val match = shownMatch ?: return
        val snapshot = shownSnapshot ?: return
        val line = match.lines.firstOrNull { it.line.source.line.id == lineId } ?: return
        val missing = line.ingredient.name.inSentence()
        askJob?.cancel()
        suggestions = emptyList()
        _aiSheet.value = AiSubstituteSheet.Asking(lineId, missing, model = null)
        askJob = viewModelScope.launch {
            val start = AiWait(aiSubstitutes.answeringModel().first(), cloud = false)
            val result = try {
                val recipe = line.dish.let { if (it == MatchedDish.SEASONING) match.seasoning?.recipe else null } ?: match.recipe.recipe
                trackWait(start, ::showWait) {
                    aiSubstitutes.suggest(snapshot, recipe, line.ingredient, line.line.amount, line.line.unit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            _aiSheet.value = when (result) {
                is AiResult.Success -> {
                    suggestions = result.value
                    if (result.value.isEmpty()) {
                        AiSubstituteSheet.NoneInStock(lineId, missing)
                    } else {
                        AiSubstituteSheet.Suggestions(lineId, missing, result.value.map { it.toView() })
                    }
                }
                is AiResult.Unavailable -> AiSubstituteSheet.Unavailable(lineId, missing, result.availability.unavailableMessage())
                is AiResult.Failed, null -> AiSubstituteSheet.Failed(lineId, missing)
            }
        }
    }

    /** Shows [wait] while the substitute request is still showing as running. */
    private fun showWait(wait: AiWait) {
        _aiSheet.update { (it as? AiSubstituteSheet.Asking)?.copy(model = wait.model ?: it.model, hint = wait.hint) ?: it }
    }

    /** The sheet's Try again: asks once more for the same line. */
    fun onRetryAsk() {
        _aiSheet.value?.let { onAskSubstitute(it.lineId) }
    }

    /** The sheet's Cancel, or the sheet dismissed: stops a running request and closes it. */
    fun onDismissAiSheet() {
        askJob?.cancel()
        askJob = null
        suggestions = emptyList()
        _aiSheet.value = null
    }

    /**
     * Use it this time (#50 AC3): suggestion [index] is kept as a one-off substitution and picked
     * for the line, for this cook only (or the planned meal's), as the substitute sheet's switch does.
     */
    fun onUseSuggestion(index: Int) = applySuggestion(index, oneOff = true)

    /** Save (#50 AC3): suggestion [index] is saved to the substitutions, so matching uses it from now on, and picked for the line. */
    fun onSaveSuggestion(index: Int) = applySuggestion(index, oneOff = false)

    private fun applySuggestion(index: Int, oneOff: Boolean) {
        val sheet = _aiSheet.value as? AiSubstituteSheet.Suggestions ?: return
        val suggestion = suggestions.getOrNull(index) ?: return
        onDismissAiSheet()
        viewModelScope.launch {
            // Picks still shown here keep their one-offs; others no meal uses are cleared out.
            val keep = decodeChosen(savedStateHandle.get<LongArray>(CHOSEN_KEY)).values.filterNotNull().toSet()
            val id = try {
                substitutions.createFromAi(suggestion.toDraft(), oneOff, keep)
            } catch (e: SQLiteException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
            if (id == null) {
                _events.send(RecipeDetailEvent.Failed(RecipeMenuAction.SUBSTITUTE))
                return@launch
            }
            choose(sheet.lineId, SubstituteChoice.Pick(id))
            if (!oneOff) _events.send(RecipeDetailEvent.SubstituteSaved(sheet.missing))
        }
    }

    /**
     * The portions control: match and show the recipe at [value] portions, kept within
     * 1..[MAX_PORTIONS]. The saved recipe doesn't change.
     */
    fun onPortionsChange(value: Int) {
        savedStateHandle[PORTIONS_KEY] = value.coerceIn(1, MAX_PORTIONS)
    }

    /** A trial's Save to library (#388): keeps it in the library, so it's listed and offered like any recipe. */
    fun onSaveToLibrary() {
        if (loaded == null) return
        run(RecipeMenuAction.SAVE_TO_LIBRARY) {
            if (recipes.setLibraryStatus(recipeId, LibraryStatus.LIBRARY)) _events.send(RecipeDetailEvent.SavedToLibrary)
        }
    }

    /** The menu's Duplicate: copies the recipe; the screen then opens the copy. */
    fun onDuplicate() {
        if (loaded == null) return
        run(RecipeMenuAction.DUPLICATE) {
            // Null when it's already gone; the state then turns Gone by itself.
            recipes.duplicateRecipe(recipeId)?.let { _events.send(RecipeDetailEvent.Duplicated(it)) }
        }
    }

    /**
     * Add missing to list: what each missing or short required line still needs, at the portions
     * shown, goes on the grocery list for this recipe (#33 AC2-AC3).
     */
    fun onAddMissingToList() {
        val match = shownMatch ?: return
        val needs = GroceryShortfall.of(match)
        if (needs.isEmpty()) return
        val name = match.recipe.recipe.name
        groceryAdd.add({ GroceryAddMessage.Missing(name, it.count) }) { groceryAdds.addForRecipe(recipeId, name, needs) }
    }

    /** A line's add to list: line [index] as shown, all of it, goes on the grocery list for this recipe (#26 AC4). */
    fun onAddLineToList(index: Int) {
        val match = shownMatch ?: return
        val line = match.lines.getOrNull(index) ?: return
        val need = GroceryShortfall.ofLine(line)
        val name = match.recipe.recipe.name
        groceryAdd.add({ GroceryAddMessage.Added(line.ingredient.name) }) { groceryAdds.addForRecipe(recipeId, name, listOf(need)) }
    }

    /**
     * The substitute sheet's choice for line [lineId]: substitution [substitutionId], or the
     * original when null (#30 AC3).
     */
    fun onSwitchSubstitute(lineId: Long, substitutionId: Long?) {
        choose(lineId, substitutionId?.let { SubstituteChoice.Pick(it) } ?: SubstituteChoice.Original)
    }

    /** A line using the original by choice goes back to the substitute in stock with the earliest use-by. */
    fun onUseSubstitute(lineId: Long) {
        choose(lineId, SubstituteChoice.Auto)
    }

    private fun choose(lineId: Long, choice: SubstituteChoice) {
        val meal = mealId
        if (meal != null && shownPlanned) {
            viewModelScope.launch {
                val result = try {
                    plans.setSubstitution(meal, lineId, choice)
                } catch (e: SQLiteException) {
                    null
                }
                if (result != SetSubstitutionResult.Set) _events.send(RecipeDetailEvent.Failed(RecipeMenuAction.SUBSTITUTE))
            }
            return
        }
        val current = decodeChosen(savedStateHandle.get<LongArray>(CHOSEN_KEY))
        val next = when (choice) {
            SubstituteChoice.Auto -> current - lineId
            SubstituteChoice.Original -> current + (lineId to null)
            is SubstituteChoice.Pick -> current + (lineId to choice.substitutionId)
        }
        savedStateHandle[CHOSEN_KEY] = encodeChosen(next)
    }

    /** The seasoning slot's Change: opens the picker. */
    fun onOpenSeasoningPicker() {
        savedStateHandle[PICKER_OPEN_KEY] = true
    }

    fun onDismissSeasoningPicker() {
        savedStateHandle[PICKER_OPEN_KEY] = false
    }

    /** The picker's "Only rubs that suit chicken" switch (#14 AC2). */
    fun onSuitsOnlyChange(only: Boolean) {
        savedStateHandle[SUITS_ONLY_KEY] = only
    }

    /**
     * The picker's choice: rub or marinade [seasoningId], or "None this time" when null (#14 AC3).
     * Opened from a planned meal it is saved to the meal; otherwise it is kept here.
     */
    fun onChooseSeasoning(seasoningId: Long?) {
        savedStateHandle[PICKER_OPEN_KEY] = false
        val meal = mealId
        if (meal != null && shownPlanned) {
            viewModelScope.launch {
                val result = try {
                    plans.setSeasoning(meal, seasoningId)
                } catch (e: SQLiteException) {
                    null
                }
                if (result is SetSeasoningResult.Set) {
                    if (result.clearedSlots.isNotEmpty() || result.tooLate != null) {
                        _events.send(RecipeDetailEvent.SeasoningSet(result.clearedSlots, result.tooLate?.marinateMinHours))
                    }
                } else {
                    _events.send(RecipeDetailEvent.Failed(RecipeMenuAction.SEASONING))
                }
            }
            return
        }
        savedStateHandle[SEASONING_KEY] = seasoningId ?: NONE_THIS_TIME
    }

    /** Add to plan planned [added] (Add meal returned here): says so in a snackbar. */
    fun onMealAdded(added: MealAdded) {
        viewModelScope.launch { _events.send(RecipeDetailEvent.Planned(added)) }
    }

    /** The menu's Delete: finds the planned days it would change, then asks to confirm. */
    fun onDelete() {
        val name = loaded?.recipe?.name ?: return
        run(RecipeMenuAction.DELETE) {
            confirmDelete.value = ConfirmDelete(name, recipes.upcomingPlannedDays(recipeId))
        }
    }

    fun onConfirmDelete() {
        if (confirmDelete.value == null) return
        confirmDelete.value = null
        // Deleted, or already gone: either way the state turns Gone and the screen leaves.
        run(RecipeMenuAction.DELETE) { recipes.deleteRecipe(recipeId) }
    }

    fun onDismissDialog() {
        confirmDelete.value = null
    }

    /** Adds a cook note with [text], linked to the cook of meal [mealId] if given (#45 AC1, AC2). */
    fun onAddNote(text: String, mealId: Long? = null) = saveNote { notes.add(recipeId, text, mealId) }

    /** Sets note [id]'s text to [text] (#45 AC4). */
    fun onEditNote(id: Long, text: String) = saveNote { notes.update(id, text) }

    /** Deletes note [id] (#45 AC4). */
    fun onDeleteNote(id: Long) = saveNote { notes.delete(id) }

    /**
     * Runs a note change, telling the screen if the database fails. A recipe or note found gone
     * needs nothing more: the recipe view follows the database.
     */
    private fun saveNote(change: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                change()
            } catch (_: SQLiteException) {
                _events.send(RecipeDetailEvent.Failed(RecipeMenuAction.NOTE))
            }
        }
    }

    /** Runs [action] with the menu off, telling the screen if the database fails. */
    private fun run(which: RecipeMenuAction, action: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                action()
            } catch (e: SQLiteException) {
                _events.send(RecipeDetailEvent.Failed(which))
            } finally {
                busy.value = false
            }
        }
    }

    /**
     * Match at [portions] with substitutes [chosen] per line and rub or marinade [seasoningId];
     * [planned] when for a planned meal.
     */
    private data class MatchRequest(
        val portions: Int,
        val chosen: Map<Long, Long?>,
        val planned: Boolean = false,
        val seasoningId: Long? = null,
    )

    private sealed interface SeasoningSource {
        data object NotSeasoned : SeasoningSource

        /** The planned meal's rub or marinade, null for none. */
        data class Planned(val recipeId: Long?) : SeasoningSource

        /** Chosen on this view, among recipes of [type]. */
        data class Here(val type: RecipeType) : SeasoningSource
    }

    private sealed interface Pick {
        data class Fixed(val recipeId: Long?) : Pick

        data object Default : Pick
    }

    /** The picker's options: [suiting] the base's protein when [suitsOnly], and [all] of them. */
    private data class PickerOptions(val suitsOnly: Boolean, val suiting: List<SeasoningOption>, val all: List<SeasoningOption>)

    private data class Actions(
        val busy: Boolean,
        val confirmDelete: ConfirmDelete?,
        val portions: Int?,
        val picker: PickerOptions?,
    )

    /** The picker as shown for [slot], with [selected] (the one matched) always among the options. */
    private fun PickerOptions.toView(slot: SeasoningSlotView, selected: Long?): SeasoningPickerView =
        seasoningPickerView(slot.kind, slot.protein, suitsOnly, suiting, all, selected)

    private data class Matched(val match: RecipeMatch, val request: MatchRequest)

    private data class Shown(val matched: Matched, val probe: RecipeMatch?, val snapshot: KitchenSnapshot)

    /** The recipe lines that use the original by choice: the meal's saved choices, then those made here. */
    private fun originalsChosen(matched: Matched, snapshot: KitchenSnapshot): Set<Long> =
        (mealId?.let { snapshot.substitutionsOf(it) }.orEmpty() + matched.request.chosen).filterValues { it == null }.keys

    /** The probe's request for [matched], or null when no line uses the original by choice. */
    private fun probeRequest(matched: Matched, snapshot: KitchenSnapshot): MatchRequest? {
        val originals = originalsChosen(matched, snapshot)
        val picks = matched.match.lines
            .filter { it.status.countsAsMissing && it.line.source.line.id in originals }
            .mapNotNull { line ->
                snapshot.substitutesFor(line.ingredient.id).firstOrNull()?.let { line.line.source.line.id to it.substitution.id }
            }
        if (picks.isEmpty()) return null
        return MatchRequest(matched.match.recipe.portions, matched.request.chosen + picks, seasoningId = matched.request.seasoningId)
    }

    private data class HistoryAt(
        val history: RecipeHistory,
        val cooks: List<RecipeCook>,
        val pairings: List<SeasoningPairing>,
        val today: LocalDate,
        val zone: ZoneId,
        val householdPortions: Int,
    )

    private fun toView(
        shown: Shown,
        extras: RecipeExtras,
        at: HistoryAt,
        cuisines: List<String>,
        tagNames: List<String>,
    ): RecipeDetailView {
        val match = shown.matched.match
        val originals = originalsChosen(shown.matched, shown.snapshot)
        shownMatch = match
        shownPlanned = shown.matched.request.planned
        shownSnapshot = shown.snapshot
        val recipe = match.recipe.recipe
        val history = at.history
        val cookDates = at.cooks.associate { it.mealId to it.date }
        val noteViews = extras.notes.map { note ->
            NoteView(
                id = note.id,
                text = note.text,
                addedOn = note.createdAt.atZone(at.zone).toLocalDate(),
                cookedOn = note.mealId?.let { cookDates[it] },
                edited = note.updatedAt.isAfter(note.createdAt),
            )
        }
        val notesByCook = extras.notes.zip(noteViews).filter { it.first.mealId != null }.groupBy({ it.first.mealId }, { it.second })
        return RecipeDetailView(
            id = recipe.id,
            name = recipe.name,
            type = recipe.type,
            servings = recipe.servings,
            portions = match.recipe.portions,
            householdPortions = at.householdPortions,
            prepMinutes = recipe.prepMinutes,
            cookMinutes = recipe.cookMinutes,
            photoPath = recipe.photoPath,
            mainProtein = recipe.mainProtein?.takeIf { it != Protein.NONE },
            suits = extras.suits.sorted(),
            cuisines = cuisines,
            tags = tagNames,
            bucket = match.bucket,
            missingCount = match.missingCount,
            caveats = match.caveats.map { it.toView() },
            lastCooked = history.lastCookedOn?.let { LastCooked(it, history.latestRating) },
            cookHistory = CookHistoryView(
                timesCooked = history.timesCooked,
                entries = at.cooks.map {
                    CookEntryView(
                        it.mealId, it.date, it.mealType, it.portions, it.rating, it.pairedWith, usedSubstitutes(it.substitutions),
                        notesByCook[it.mealId].orEmpty(),
                    )
                },
                pairings = at.pairings.map { PairingView(it.baseName, it.timesPaired, it.latestRating) },
            ),
            notes = noteViews,
            lines = match.lines.mapIndexed { index, line ->
                val onOriginal = line.line.source.line.id in originals
                val factor = if (line.dish == MatchedDish.SEASONING) match.seasoning?.factor ?: 1.0 else match.recipe.factor
                line.toView(factor, shown.snapshot, shown.probe?.lines?.getOrNull(index)?.takeIf { onOriginal })
            },
            seasoning = seasoningSlot(match, shown.snapshot),
            steps = extras.steps,
            today = at.today,
            // From the same snapshot as the match, so it follows recipe and nutrition link edits (#66 AC7).
            nutrition = match.seasoning?.recipe.let { seasoning ->
                shown.snapshot.nutritionOf(recipe.id, seasoning?.id)?.toView(seasoning?.name)
            },
            sourceUrl = recipe.sourceUrl?.takeIf(::isWebPage),
            trial = recipe.libraryStatus == LibraryStatus.TRIAL,
        )
    }

    /**
     * The seasoning slot for [match]; null when the recipe isn't seasoned (a main's rub, marinade or
     * sauce, a side's seasoning, glaze, dressing or sauce).
     */
    private fun seasoningSlot(match: RecipeMatch, snapshot: KitchenSnapshot): SeasoningSlotView? {
        val base = match.recipe.recipe
        if (base.seasoning == Seasoning.NONE) return null
        val seasoning = match.seasoning?.recipe
        // The marinating time is the dish's own (#387), shown on a marinated dish whatever its marinade (#388).
        val marinated = base.seasoning == Seasoning.MARINATED
        val marinate = base.takeIf { marinated }
            ?.marinateMinHours
            ?.takeIf { it.isFinite() && it > 0 }
            ?.let { min -> MarinateView(min, base.marinateMaxHours?.takeIf { it.isFinite() && it >= min }) }
        val comesWith = base.defaultSeasoningId
            ?.let { snapshot.recipe(it) }
            ?.takeIf { it.type == SeasoningRules.pairedType(base.seasoning) && it.libraryStatus != LibraryStatus.DISCARDED }
            ?.let { ComesWithView(it.id, it.name) }
        return SeasoningSlotView(
            kind = base.seasoning,
            // A side without a main protein is offered what suits vegetables (#364 AC2).
            protein = base.mainProtein?.takeIf { it != Protein.NONE } ?: Protein.VEGETABLES.takeIf { base.type == RecipeType.SIDE },
            name = seasoning?.name,
            madeAhead = match.madeAhead?.level,
            marinate = marinate,
            comesWith = comesWith,
            marinateNotSet = marinated && marinate == null,
        )
    }

    internal companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** Where the rub or marinade chosen off the plan is kept: its id, or [NONE_THIS_TIME]. */
        const val SEASONING_KEY = "seasoning"

        /** Where the picker's suits-only switch is kept. */
        const val SUITS_ONLY_KEY = "seasoningSuitsOnly"

        /** Where whether the picker is open is kept. */
        const val PICKER_OPEN_KEY = "seasoningPickerOpen"

        /** Room ids start at 1, so 0 stands for "None this time". */
        const val NONE_THIS_TIME = 0L

        /** The most portions the control goes up to. */
        const val MAX_PORTIONS = 99

        /** Where the chosen portions are kept across rotation and process death. */
        const val PORTIONS_KEY = "portions"

        /** Where the substitutes chosen off the plan are kept, as pairs of line id and substitution id (0: the original). */
        const val CHOSEN_KEY = "chosenSubstitutes"

        fun encodeChosen(chosen: Map<Long, Long?>): LongArray =
            chosen.entries.flatMap { (line, substitution) -> listOf(line, substitution ?: ORIGINAL) }.toLongArray()

        fun decodeChosen(encoded: LongArray?): Map<Long, Long?> =
            encoded?.toList()?.chunked(2)?.filter { it.size == 2 }?.associate { (line, substitution) ->
                line to substitution.takeIf { it != ORIGINAL }
            }.orEmpty()

        /** Room ids start at 1, so 0 stands for "use the original". */
        private const val ORIGINAL = 0L

        /** Set once the route's askLineId has been acted on, so it opens the sheet only once. */
        const val ASKED_KEY = "askedForSubstitute"

    }
}

/** The recipes a base seasoned this way is matched with ([SeasoningRules.pairedType]); only read when not NONE. */
private val Seasoning.seasoningType: RecipeType
    get() = SeasoningRules.pairedType(this) ?: RecipeType.SPICE_RUB

private fun TonightCaveat.toView(): CaveatView = when (this) {
    is TonightCaveat.Thaw -> CaveatView.Thaw(ingredients.map { it.name } + listOfNotNull(madeAhead?.name))
    is TonightCaveat.MarinadeWontFit -> CaveatView.MarinadeWontFit(marinateMinHours, hoursUntilDinner)
}

/**
 * The line as shown, with [snapshot] to word its substitutes. [probe] is the same line matched with
 * a substitute picked, when this one uses the original by choice.
 */
internal fun LineMatch.toView(factor: Double, snapshot: KitchenSnapshot? = null, probe: LineMatch? = null): DetailLine {
    val ingredient = ingredient
    val status = status
    val substitute = when {
        status is LineStatus.Substitute -> SubstituteChoices(
            original = ingredient.name.inSentence(),
            originalStatus = status.original.toView(ingredient),
            options = listOf(status.toOptionView()) + status.alternatives.map { it.toOptionView(line, snapshot) },
            originalChosen = false,
        )
        probe != null && probe.status is LineStatus.Substitute && status.countsAsMissing -> {
            val found = probe.status as LineStatus.Substitute
            SubstituteChoices(
                original = ingredient.name.inSentence(),
                originalStatus = status.toView(ingredient),
                options = listOf(found.toOptionView()) + found.alternatives.map { it.toOptionView(line, snapshot) },
                originalChosen = true,
            )
        }
        else -> null
    }
    return DetailLine(
        lineId = line.source.line.id,
        text = detailLineText(line, factor),
        ingredientName = ingredient.name,
        status = status.toView(ingredient),
        optional = optional,
        needsThaw = needsThaw,
        reserved = reserved.map { ReservedView(ingredient.amount(it.amount), it.date, it.mealType) },
        substitute = substitute,
        dish = dish,
        canAskForSubstitute = countsAsMissing && substitute == null,
    )
}

/** The substitute in use, with its parts at the line's amount. */
private fun LineStatus.Substitute.toOptionView(): SubstituteOptionView = SubstituteOptionView(
    substitutionId = option.substitution.id,
    names = parts.joinToString(" + ") { it.ingredient.name.inSentence() },
    amounts = parts.takeIf { list -> list.all { it.writtenAmount != null } }?.joinToString(" + ") { it.amountText() },
    note = note,
)

/** An AI suggestion as the sheet shows it. */
private fun AiSuggestion.toView(): AiSuggestionView = AiSuggestionView(
    amounts = parts.joinToString(" + ") { partAmount(it.amount, it.unit, it.ingredient) },
    original = partAmount(original.amount, original.unit, original.ingredient),
    note = note,
)

private fun SubstitutePart.amountText(): String = partAmount(writtenAmount!!, unit, ingredient)

/**
 * Another substitute in stock for [line], its parts scaled by the line's amount over the
 * substitution's own (as the engine scales them); no amounts when the line has none or a unit won't
 * convert.
 */
private fun SubstituteOption.toOptionView(line: ScaledLine, snapshot: KitchenSnapshot?): SubstituteOptionView {
    val ingredients = parts.map { snapshot?.ingredient(it.ingredientId) }
    val ratio = snapshot?.let { ratio(line, it) }
    return SubstituteOptionView(
        substitutionId = substitution.id,
        names = ingredients.joinToString(" + ") { it?.name?.inSentence().orEmpty() },
        amounts = ratio?.takeIf { ingredients.all { it != null } }?.let { r ->
            parts.zip(ingredients).joinToString(" + ") { (part, ingredient) -> partAmount(part.amount * r, part.unit, ingredient!!) }
        },
        note = substitution.note,
    )
}

private fun SubstituteOption.ratio(line: ScaledLine, snapshot: KitchenSnapshot): Double? {
    val needed = (line.base as? LineAmount.Base)?.amount ?: return null
    val ingredient = line.source.ingredient
    val per = when (val result = UnitConverter.toBase(amount, unit, ingredient, snapshot.unitsOf(ingredient.id))) {
        is ConversionResult.Converted -> result.amount
        is ConversionResult.NeedsConversion -> return null
    }
    return if (per > 0.0) needed / per else null
}

/**
 * "1 cup milk", "2 cans canned tomatoes", "⅓ onion", "2 red onions": [amount] [unit] of
 * [ingredient]. A plain count is in the ingredient's each unit. A unit the name already ends with
 * ("1 onion" of onion, "1 lime" of lime) isn't said twice.
 */
internal fun partAmount(amount: Double, unit: String, ingredient: Ingredient): String {
    val name = ingredient.name.inSentence()
    val plainCount = unit == UnitConverter.PLAIN_COUNT_UNIT
    val word = if (plainCount) ingredient.eachUnitName else unit
    return when {
        word == null || word.isBlank() -> "${UnitFormatter.format(amount, null)} $name"
        name.endsWith(word.trim(), ignoreCase = true) -> "${UnitFormatter.format(amount, null)} ${Plurals.forCount(name, amount)}"
        plainCount -> "${UnitFormatter.format(amount, Plurals.forCount(word, amount))} $name"
        else -> "${UnitFormatter.format(amount, unit)} $name"
    }
}

/** A catalog name as it reads mid-sentence: "Onion" → "onion"; "BBQ sauce" stays. */
internal fun String.inSentence(): String =
    if (length > 1 && this[1].isUpperCase()) this else replaceFirstChar { it.lowercaseChar() }

private fun LineStatus.toView(ingredient: Ingredient): LineStatusView = when (this) {
    is LineStatus.InStock -> LineStatusView.InStock
    is LineStatus.SlightlyShort -> LineStatusView.SlightlyShort(ingredient.have(have), ingredient.need(needed))
    is LineStatus.Short -> LineStatusView.Short(ingredient.have(have), ingredient.need(needed))
    LineStatus.Missing -> LineStatusView.Missing
    is LineStatus.Staple -> LineStatusView.Staple(level)
    LineStatus.AlwaysOnHand -> LineStatusView.AlwaysOnHand
    is LineStatus.Present -> LineStatusView.Present(toTaste = reason == PresenceCheck.TO_TASTE)
    is LineStatus.Substitute -> LineStatusView.Substitute(toOptionView())
    is LineStatus.MadeAhead -> LineStatusView.MadeAhead(level)
}

/**
 * How a recipe line reads at [factor] times the recipe's servings (#6 AC6: the user's own wording).
 * At the recipe's own servings it is the line exactly as typed. Scaled (#153), only the amount and
 * unit change: the scaled amount ("≈ 3 cloves", "1.5 kg", "½ can") followed by the typed ingredient
 * words and note ("garlic, minced"). A count's word, when it names the ingredient, follows the new
 * amount ("2 onions" → "1 onion"),
 * and a unit already in the words ("1 celery stalk") isn't said again (#322). "To taste" lines never
 * scale, so they stay as typed too.
 */
internal fun detailLineText(line: ScaledLine, factor: Double): String {
    val typed = line.source.line.originalText
    val display = line.display
    val shown = line.amount
    if (factor == 1.0 || display == null || shown == null) return typed
    val parsed = IngredientLineParser.parse(typed)
    var shownAmount: String = display
    var ingredient = parsed.ingredient
    val typedAmount = parsed.amountMax ?: parsed.amount
    if (parsed.unit == null && typedAmount != null && ingredient.isNotBlank()) {
        val words = ingredient.split(' ').toMutableList()
        val unit = UnitNames.normalise(line.unit) ?: UnitConverter.PLAIN_COUNT_UNIT
        val counted = when {
            unit == UnitConverter.PLAIN_COUNT_UNIT -> if (counts(words.last(), line.source.ingredient)) words.lastIndex else -1
            GlobalUnit.of(unit) == null -> words.indexOfLast { UnitNames.normalise(it) == unit }
                .also { if (it >= 0) shownAmount = UnitFormatter.format(shown, null) }
            else -> -1
        }
        if (counted >= 0) {
            words[counted] = recounted(words[counted], typedAmount, shown)
            ingredient = words.joinToString(" ")
        }
    }
    val amount = if (line.approximate) "≈ $shownAmount" else shownAmount
    val words = listOfNotNull(ingredient.takeIf { it.isNotBlank() }, parsed.prepNote).joinToString(", ")
    val optional = if (parsed.optional) " ${IngredientLineText.OPTIONAL_MARKER}" else ""
    return "$amount $words$optional".trim()
}

/**
 * Whether the typed [word] is what a plain count of [ingredient] counts, either number: the last word
 * of its name ("onions" of "Onion") or its each unit ("stalks" of celery counted in stalks).
 */
private fun counts(word: String, ingredient: Ingredient): Boolean {
    val singular = Plurals.singular(word)
    return listOfNotNull(ingredient.name.substringAfterLast(' '), ingredient.eachUnitName?.takeIf { it.isNotBlank() })
        .any { singular.equals(Plurals.singular(it), ignoreCase = true) }
}

/**
 * The counted [word], typed with [typed], as it reads with [amount]: "onions" with 1 is "onion".
 * A word the typed amount didn't follow the rules for ("2 garlic") stays as typed.
 */
private fun recounted(word: String, typed: Double, amount: Double): String {
    val singular = Plurals.singular(word)
    return if (Plurals.forCount(singular, typed) == word) Plurals.forCount(singular, amount) else word
}

private fun Ingredient.amount(base: Double): String = formatAmount(base, baseUnit, eachUnitName)

/** What there is of this ingredient, rounded down so it never reads as more ("¾ carton"). */
private fun Ingredient.have(base: Double): String =
    ShortfallFormatter.format(base, baseUnit, eachUnitName, ShortfallFormatter.Rounding.DOWN)

/** What a line needs of this ingredient, rounded up ("1¼ cartons"). */
private fun Ingredient.need(base: Double): String =
    ShortfallFormatter.format(base, baseUnit, eachUnitName, ShortfallFormatter.Rounding.UP)

/** Whether [url] is a web page the From row can open: http or https, with a host. */
internal fun isWebPage(url: String): Boolean = try {
    val uri = URI(url.trim())
    uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrEmpty()
} catch (e: URISyntaxException) {
    false
}

