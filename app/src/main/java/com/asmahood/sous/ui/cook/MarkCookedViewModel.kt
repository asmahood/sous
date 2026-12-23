package com.asmahood.sous.ui.cook

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.cook.CookRepository
import com.asmahood.sous.data.cook.CookUndoStore
import com.asmahood.sous.data.cook.sessionKey
import com.asmahood.sous.notifications.reminder.CookReminderScheduler
import com.asmahood.sous.notifications.timer.CookTimerTarget
import java.io.IOException
import com.asmahood.sous.data.cook.Leftovers
import com.asmahood.sous.data.cook.MarkCooked as MarkCookedRequest
import com.asmahood.sous.data.cook.MarkCookedResult
import com.asmahood.sous.data.cook.PendingCookUndo
import com.asmahood.sous.data.cook.TrialSeasoning
import com.asmahood.sous.data.cook.TrialSeasoningStore
import com.asmahood.sous.data.cook.defaultCookMealType
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.kitchen.SeasoningChoices
import com.asmahood.sous.data.note.CookNoteRepository
import com.asmahood.sous.data.note.NoteResult
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SetSeasoningResult
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.cook.CookDeductionPlanner
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.cook.CookEdits
import com.asmahood.sous.engine.cook.DeductionPlan
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.ui.navigation.MarkCooked as MarkCookedRoute
import com.asmahood.sous.ui.navigation.sideSeasoningsOf
import com.asmahood.sous.ui.recipes.RecipeDetailViewModel
import com.asmahood.sous.ui.recipes.SeasoningOverrides
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import com.asmahood.sous.ui.recipes.seasoningPickerView
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the user set on the review screen. Amount edits and used optional lines are keyed by recipe line id. */
internal data class CookChoices(
    val cooked: Int,
    val eaten: Int,
    val leftovers: Int,
    val toFreezer: Int,
    /** Today's slot to fill; null for a made-ahead rub or marinade, and for a planned meal (its own slot). */
    val mealType: MealType?,
    val amounts: Map<Long, Double> = emptyMap(),
    val usedOptional: Set<Long> = emptySet(),
    /** Levels set for staples, by ingredient id: [Level.LOW] or [Level.OUT]. */
    val stapleLevels: Map<Long, Level> = emptyMap(),
    /** Substitutes chosen per recipe line, over the meal's saved choices: null is the original. */
    val substitutions: Map<Long, Long?> = emptyMap(),
    /**
     * Levels set for made-ahead batches, by batch id: [Level.LOW], [Level.OUT], or null to leave
     * it as it is. A batch not in it takes its default (Out for a marinade, unchanged for a rub).
     */
    val madeAheadLevels: Map<Long, Level?> = emptyMap(),
) {
    val edits: CookEdits get() = CookEdits(amounts, usedOptional, substitutions)
}

/** Dialogs and the line being edited: screen state that isn't a cook choice. */
private data class Transient(
    val editing: Long? = null,
    /** The line whose substitute sheet is open. */
    val switching: Long? = null,
    val dialog: CookDialog? = null,
    val saving: Boolean = false,
    /** Saved: the screen is closing, so the kitchen changes the save made are not shown. */
    val done: Boolean = false,
)

/**
 * The Mark as cooked review (#41 AC2–AC5, #42 AC1, AC3): portions cooked, eaten and left over
 * (split between fridge and freezer), each exact ingredient's amount to deduct and the batches it
 * comes from, optional ingredients to tick as used, and staples to set Low or Out.
 *
 * Every change plans the deduction again with [CookDeductionPlanner], as does every kitchen
 * change. Confirm saves through [CookRepository.markCooked] and leaves the cook in [CookUndoStore]
 * for the shell's Undo snackbar.
 *
 * A line a substitute covers says so and deducts the substitute; it can switch to another substitute
 * in stock or back to the original (#30 AC3), and a line on the original by choice can switch to a
 * substitute in stock. The review starts with the meal's saved choices, or for a recipe off the plan
 * those made on its recipe view ([MarkCookedRoute.substitutes]). A recipe off the plan is cooked with
 * the rub or marinade chosen on its view ([MarkCookedRoute.seasoningId]), when it still is one, and
 * with any sides it was cooked with ([MarkCookedRoute.sideRecipeIds]) and their own seasonings, glazes or
 * dressings ([MarkCookedRoute.sideSeasoningIds]). A stale plan is planned again from the current kitchen for the
 * user to check; a taken slot offers the other meal type.
 *
 * Each seasoned dish shows its rub, marinade, sauce and so on (#389), and Change opens the picker:
 * off the plan the choice is kept here ([SeasoningOverrides]) and cooked with; for a planned meal it
 * is saved to the meal ([PlanRepository.setSeasoning]).
 *
 * Once the meal is cooked, its cook session (#395) ends, so no reminder to start a dish of it fires
 * after: whichever screen opened the review.
 *
 * An optional note for next time (#45 AC1, AC2) is saved once the cook is, to the recipe cooked
 * (a planned meal's main, else its first side) and linked to the cooked meal. The cook stands if
 * the note can't be saved; the shell's snackbar says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MarkCookedViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val kitchen: KitchenStateRepository,
    private val cookRepository: CookRepository,
    private val undoStore: CookUndoStore,
    @DefaultDispatcher private val dispatcher: CoroutineDispatcher,
    private val notes: CookNoteRepository,
    private val plans: PlanRepository,
    private val trials: TrialSeasoningStore,
    private val reminders: CookReminderScheduler,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<MarkCookedRoute>()

    /**
     * The note for next time as typed. Compose state rather than part of [uiState], so the field
     * follows each keystroke at once; kept in the [SavedStateHandle] too.
     */
    var note: String by mutableStateOf(savedStateHandle.get<String>(NOTE_KEY).orEmpty())
        private set

    fun onNoteChange(text: String) {
        note = text
        savedStateHandle[NOTE_KEY] = text
    }

    private val choices = MutableStateFlow<CookChoices?>(null)

    /** Seasonings chosen here off the plan (#389), by base recipe id; null for None this time. */
    private val overrides: StateFlow<LongArray?> = savedStateHandle.getStateFlow(SEASONINGS_KEY, null)

    /** The dish (base recipe id) whose seasoning picker is open, while it is. */
    private val seasoningPickerFor = MutableStateFlow<Long?>(null)

    /** What the open picker offers, at the portions cooked and in the planned meal's context. */
    private val pickerOptions: Flow<Pair<Long, SeasoningChoices>?> =
        combine(seasoningPickerFor, choices) { base, c -> base?.let { b -> c?.let { b to it.cooked } } }
            .distinctUntilChanged()
            .flatMapLatest { open ->
                if (open == null) flowOf(null) else kitchen.observeSeasoningChoices(open.first, open.second, route.mealId).map { open.first to it }
            }
            .onStart { emit(null) }
    private val transient = MutableStateFlow(Transient())

    /** Slots found taken while on the screen, so a second refusal doesn't offer the first again. */
    private val triedSlots = mutableSetOf<MealType>()

    private val _events = Channel<MarkCookedEvent>(Channel.BUFFERED)

    /** Close, replanned and failure notices. */
    val events: Flow<MarkCookedEvent> = _events.receiveAsFlow()

    /** The last state shown, kept once saved so the screen doesn't flicker while closing. */
    private var lastShown: MarkCookedUiState = MarkCookedUiState.Loading

    val uiState: StateFlow<MarkCookedUiState> = combine(
        kitchen.state.filterNotNull(),
        choices,
        transient,
        overrides,
        pickerOptions,
    ) { state, choices, transient, _, picker ->
        if (transient.done) return@combine lastShown
        val shown = when {
            target(state) == null -> MarkCookedUiState.Gone
            choices == null -> MarkCookedUiState.Loading
            else -> loaded(state, choices, transient, picker)
        }
        shown.also { lastShown = it }
    }
        .flowOn(dispatcher)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), MarkCookedUiState.Loading)

    init {
        viewModelScope.launch {
            val state = kitchen.state.filterNotNull().first()
            choices.value = target(state)?.let { defaults(state, it) }
        }
    }

    // ---- Portions ----

    fun onCookedChange(cooked: Int) = updateChoices { c ->
        val portions = cooked.coerceIn(1, MAX_PORTIONS)
        val eaten = c.eaten.coerceAtMost(portions)
        c.copy(cooked = portions, eaten = eaten).withLeftovers(portions - eaten)
    }

    fun onEatenChange(eaten: Int) = updateChoices { c ->
        val portions = eaten.coerceIn(0, c.cooked)
        c.copy(eaten = portions).withLeftovers(c.cooked - portions)
    }

    /** Corrects the leftovers directly (people ate more, or less, than planned). */
    fun onLeftoversChange(leftovers: Int) = updateChoices { c -> c.withLeftovers(leftovers.coerceIn(0, c.cooked)) }

    fun onToFreezerChange(toFreezer: Int) = updateChoices { c -> c.copy(toFreezer = toFreezer.coerceIn(0, c.leftovers)) }

    // ---- Amounts ----

    fun onEditAmount(lineId: Long) = transient.update { it.copy(editing = lineId) }

    fun onDismissEdit() = transient.update { it.copy(editing = null) }

    /** Sets line [lineId]'s amount, in its ingredient's base unit; the recipe's own amount clears the edit. */
    fun onAmountChange(lineId: Long, amount: Double) {
        if (!amount.isFinite() || amount < 0) return
        val recipeAmount = recipeAmountOf(lineId)
        updateChoices { c ->
            val amounts = if (recipeAmount != null && abs(recipeAmount - amount) < AMOUNT_EPSILON) {
                c.amounts - lineId
            } else {
                c.amounts + (lineId to amount)
            }
            c.copy(amounts = amounts)
        }
        onDismissEdit()
    }

    fun onResetAmount(lineId: Long) {
        updateChoices { c -> c.copy(amounts = c.amounts - lineId) }
        onDismissEdit()
    }

    fun onOptionalUsedChange(lineId: Long, used: Boolean) = updateChoices { c ->
        c.copy(usedOptional = if (used) c.usedOptional + lineId else c.usedOptional - lineId)
    }

    /** Sets staple [ingredientId] to [level] (Low or Out), or back to unchanged when null. */
    fun onStapleLevelChange(ingredientId: Long, level: Level?) = updateChoices { c ->
        require(level != Level.FULL) { "staples can only be set Low or Out" }
        c.copy(stapleLevels = if (level == null) c.stapleLevels - ingredientId else c.stapleLevels + (ingredientId to level))
    }

    /** Sets made-ahead batch [batchId] to [level] (Low or Out), or leaves it as it is when null. */
    fun onMadeAheadLevelChange(batchId: Long, level: Level?) = updateChoices { c ->
        require(level != Level.FULL) { "a made-ahead batch can only be set Low or Out" }
        c.copy(madeAheadLevels = c.madeAheadLevels + (batchId to level))
    }

    // ---- Substitutes ----

    fun onOpenSwitch(lineId: Long) = transient.update { it.copy(switching = lineId) }

    fun onDismissSwitch() = transient.update { it.copy(switching = null) }

    /**
     * Line [lineId] uses substitution [substitutionId], or the original when null. Its amount edit
     * is dropped: it was for the previous choice.
     */
    fun onSwitchSubstitute(lineId: Long, substitutionId: Long?) = updateChoices { c ->
        c.copy(substitutions = c.substitutions + (lineId to substitutionId), amounts = c.amounts - lineId)
    }

    // ---- Seasonings (#389) ----

    /** Opens the seasoning picker for dish [baseId] (the main or a side). */
    fun onOpenSeasoningPicker(baseId: Long) {
        if (transient.value.saving || transient.value.done) return
        seasoningPickerFor.value = baseId
    }

    fun onDismissSeasoningPicker() {
        seasoningPickerFor.value = null
    }

    /**
     * The picker's choice for its dish: [seasoningId], or None this time when null. Off the plan it
     * is kept here and cooked with; for a planned meal it is saved to the meal.
     */
    fun onChooseSeasoning(seasoningId: Long?) {
        val baseId = seasoningPickerFor.value ?: return
        seasoningPickerFor.value = null
        val mealId = route.mealId
        if (mealId == null) {
            savedStateHandle[SEASONINGS_KEY] = SeasoningOverrides.encode(chosenSeasonings() + (baseId to seasoningId))
            return
        }
        val state = kitchen.state.value ?: return
        val dishes = state.snapshot.dishesOf(mealId)
        val dish = dishes.firstOrNull { it.recipeId == baseId && (it.role == DishRole.MAIN || it.role == DishRole.SIDE) } ?: return
        viewModelScope.launch {
            val result = try {
                plans.setSeasoning(mealId, seasoningId, forDishId = dish.id.takeIf { dish.role == DishRole.SIDE })
            } catch (_: SQLiteException) {
                null
            }
            if (result !is SetSeasoningResult.Set) _events.send(MarkCookedEvent.SaveFailed)
        }
    }

    private fun chosenSeasonings(): Map<Long, Long?> = SeasoningOverrides.decode(savedStateHandle.get<LongArray>(SEASONINGS_KEY))

    /**
     * Each seasoned dish of [target] (the main, then each side) with its seasoning now, and the
     * picker while it's open.
     */
    private fun seasonings(state: KitchenState, target: CookTarget, picker: Pair<Long, SeasoningChoices>?, portions: Int): Pair<List<SeasoningUi>, SeasoningPickerView?> {
        val snapshot = state.snapshot
        val chosen = chosenSeasonings()
        val rows = target.seasoned.mapNotNull { (baseId, seasoningId) ->
            val base = snapshot.recipe(baseId) ?: return@mapNotNull null
            val kind = SeasoningRules.normalise(base.type, base.seasoning).takeIf { it != Seasoning.NONE } ?: return@mapNotNull null
            SeasoningUi(kind, seasoningId, seasoningId?.let { snapshot.recipe(it)?.name }, baseId, noneChosen = seasoningId == null && chosen.containsKey(baseId))
        }
        val view = picker?.let { (baseId, choices) ->
            val row = rows.firstOrNull { it.baseId == baseId } ?: return@let null
            val base = snapshot.recipe(baseId)
            seasoningPickerView(
                baseId = baseId,
                kind = row.kind,
                protein = base?.mainProtein?.takeIf { it != Protein.NONE } ?: Protein.VEGETABLES.takeIf { base?.type == RecipeType.SIDE },
                portions = portions,
                mealId = target.mealId,
                choices = choices,
                selected = row.selectedId,
                noneChosen = row.noneChosen,
            )
        }
        return rows to view
    }

    /** The trial seasonings [target] cooks with (#389), each with the dish it went on, to keep or discard. */
    private fun trialsOf(state: KitchenState, target: CookTarget): List<TrialSeasoning> {
        val snapshot = state.snapshot
        return target.seasoned.mapNotNull { (baseId, seasoningId) ->
            val seasoning = seasoningId?.let { snapshot.recipe(it) }?.takeIf { it.libraryStatus == LibraryStatus.TRIAL } ?: return@mapNotNull null
            TrialSeasoning(seasoning.id, seasoning.name, snapshot.recipe(baseId)?.name.orEmpty())
        }.distinctBy { it.id }
    }

    // ---- Saving ----

    fun onConfirm() {
        val current = transient.value
        if (current.saving || current.done) return
        val choices = choices.value ?: return
        val state = kitchen.state.value ?: return
        val target = target(state) ?: return
        transient.update { it.copy(saving = true, dialog = null) }
        viewModelScope.launch {
            val result = try {
                val plan = withContext(dispatcher) { plan(state, target, choices) }
                cookRepository.markCooked(request(plan, target, choices))
            } catch (_: SQLiteException) {
                transient.update { it.copy(saving = false) }
                _events.send(MarkCookedEvent.SaveFailed)
                return@launch
            }
            onResult(result, target)
        }
    }

    /** Ends the cook session (#395) of what was cooked: its reminders go. A failure leaves them to expire. */
    private suspend fun endCookSession() {
        val key = CookTimerTarget(recipeId = route.recipeId, mealId = route.mealId, sideRecipeIds = route.sideRecipeIds).sessionKey()
        try {
            reminders.clear(key)
        } catch (e: IOException) {
            // The cook stands; the session expires after 12 hours.
        }
    }

    /** Fills [CookDialog.SlotTaken]'s other meal type and saves again. */
    fun onUseOtherSlot() {
        val dialog = transient.value.dialog as? CookDialog.SlotTaken ?: return
        triedSlots += dialog.taken
        updateChoices { it.copy(mealType = dialog.other) }
        transient.update { it.copy(dialog = null) }
        onConfirm()
    }

    fun onDismissDialog() {
        val dialog = transient.value.dialog
        transient.update { it.copy(dialog = null) }
        if (dialog == CookDialog.AlreadyCooked || dialog == CookDialog.MealNotFound) {
            transient.update { it.copy(done = true) }
            _events.trySend(MarkCookedEvent.Done)
        }
    }

    private suspend fun onResult(result: MarkCookedResult, target: CookTarget) {
        when (result) {
            is MarkCookedResult.Cooked -> {
                endCookSession()
                val noteFailed = !saveNote(target, result.mealId)
                undoStore.offer(PendingCookUndo(target.title, result, noteFailed, made = target.made))
                kitchen.state.value?.let { trials.offer(trialsOf(it, target)) }
                transient.update { it.copy(saving = false, done = true) }
                _events.send(MarkCookedEvent.Done)
            }
            MarkCookedResult.Stale -> {
                // The kitchen state follows the database: the plan shown is redone from it.
                transient.update { it.copy(saving = false) }
                _events.send(MarkCookedEvent.Replanned)
            }
            is MarkCookedResult.SlotTaken -> {
                val other = if (result.mealType == MealType.LUNCH) MealType.DINNER else MealType.LUNCH
                triedSlots += result.mealType
                val dialog = if (other in triedSlots) CookDialog.NoFreeSlot else CookDialog.SlotTaken(result.mealType, other)
                transient.update { it.copy(saving = false, dialog = dialog) }
            }
            MarkCookedResult.AlreadyCooked -> transient.update { it.copy(saving = false, dialog = CookDialog.AlreadyCooked) }
            MarkCookedResult.MealNotFound -> transient.update { it.copy(saving = false, dialog = CookDialog.MealNotFound) }
        }
    }

    /** Saves the note for next time, if any, linked to cooked meal [mealId]; false if it couldn't be. */
    private suspend fun saveNote(target: CookTarget, mealId: Long): Boolean {
        val text = note.trim()
        if (text.isEmpty()) return true
        return try {
            // A recipe deleted meanwhile takes no note: that's a note lost too.
            notes.add(target.noteRecipeId, text, mealId) is NoteResult.Saved
        } catch (e: SQLiteException) {
            Log.w(TAG, "Couldn't save the note for meal $mealId", e)
            false
        }
    }

    private fun request(plan: DeductionPlan, target: CookTarget, choices: CookChoices): MarkCookedRequest {
        val stapleLevels = plan.staples.flatMap { staple ->
            val level = choices.stapleLevels[staple.ingredient.id] ?: return@flatMap emptyList()
            staple.batches.filter { it.level != level }.map { it.id to level }
        }.toMap() + madeAheadViews(plan, choices.madeAheadLevels)
            .mapNotNull { batch -> batch.chosen?.takeIf { it != batch.current }?.let { batch.batchId to it } }
        val leftovers = if (target.leftoversAllowed) Leftovers(choices.leftovers, choices.toFreezer) else Leftovers.NONE
        return MarkCookedRequest(
            plan = plan,
            portions = choices.cooked,
            mealType = choices.mealType,
            stapleLevels = stapleLevels,
            leftovers = leftovers,
            sideSeasonings = target.sideSeasonings,
        )
    }

    // ---- Building the state ----

    /** What's being cooked: the route's recipe, or its planned meal's dishes. */
    private data class CookTarget(
        val title: String,
        val recipeIds: List<Long>,
        val mealId: Long?,
        /** Portions the route didn't set: the recipe's servings or the meal's portions. */
        val portions: Int,
        /** A planned meal's slot type. */
        val mealType: MealType?,
        /** Some dish is a main or side, so the cook can leave leftovers and fills a slot. */
        val leftoversAllowed: Boolean,
        /** The recipe the note for next time goes to, and its name. */
        val noteRecipeId: Long,
        val noteRecipeName: String,
        /** Off-plan: each side cooked with its own seasoning, glaze or dressing, as (side, seasoning) recipe ids (#364). */
        val sideSeasonings: List<Pair<Long, Long>> = emptyList(),
        /**
         * Days a snack's or dessert's servings not eaten keep in the fridge (#368): it is made on its
         * own, takes no slot, and the rest go to the kitchen. Null for anything else.
         */
        val madeKeepDays: Int? = null,
        /** Each seasoned main or side, by recipe id, with its seasoning's (null: none), main first (#389). */
        val seasoned: List<Pair<Long, Long?>> = emptyList(),
    ) {
        val made: Boolean get() = madeKeepDays != null
    }

    /** Null when the recipe or meal is gone, or the meal is already cooked. */
    private fun target(state: KitchenState): CookTarget? {
        val snapshot = state.snapshot
        val mealId = route.mealId
        if (mealId != null) {
            val meal = snapshot.meals.firstOrNull { it.id == mealId }?.takeIf { it.status == MealStatus.PLANNED } ?: return null
            val dishes = snapshot.dishesOf(mealId)
            val recipes = dishes.mapNotNull { dish -> dish.recipeId?.let { snapshot.recipe(it) } }
            if (recipes.isEmpty()) return null
            // The dish the rating card asks about: the main, else the first side, else the first dish.
            val preferred = listOf(DishRole.MAIN, DishRole.SIDE).firstNotNullOfOrNull { role ->
                dishes.filter { it.role == role }.firstNotNullOfOrNull { dish -> dish.recipeId?.let { snapshot.recipe(it) } }
            }
            val noteRecipe = preferred ?: recipes.first()
            val seasoned = dishes.filter { it.role == DishRole.MAIN || it.role == DishRole.SIDE }.mapNotNull { dish ->
                val base = dish.recipeId?.let { snapshot.recipe(it) }?.takeIf { it.seasoning != Seasoning.NONE } ?: return@mapNotNull null
                base.id to dishes.firstOrNull { it.role == DishRole.SEASONING && snapshot.baseOf(it)?.id == dish.id }?.recipeId
            }
            return CookTarget(
                title = dishes.joinToString(" & ") { it.recipeName },
                recipeIds = recipes.map { it.id },
                mealId = mealId,
                portions = meal.portions,
                mealType = snapshot.cookSlotOf(mealId)?.mealType,
                leftoversAllowed = recipes.any { it.type in MEAL_TYPES },
                noteRecipeId = noteRecipe.id,
                noteRecipeName = noteRecipe.name,
                seasoned = seasoned,
            )
        }
        val recipe = route.recipeId?.let { snapshot.recipe(it) } ?: return null
        if (RecipeTypes.isOffPlan(recipe.type)) {
            // A snack or dessert is made on its own (#368): no sides or seasoning, no slot.
            return CookTarget(
                title = recipe.name,
                recipeIds = listOf(recipe.id),
                mealId = null,
                portions = recipe.servings,
                mealType = null,
                leftoversAllowed = true,
                noteRecipeId = recipe.id,
                noteRecipeName = recipe.name,
                madeKeepDays = recipe.leftoversKeepDays ?: RecipeDefaults.leftoversKeepDays(recipe.type),
            )
        }
        // Sides are mains or sides only: a gone one, or a rub or marinade given as one, is dropped.
        val sides = route.sideRecipeIds.distinct()
            .filter { it != recipe.id }
            .mapNotNull { snapshot.recipe(it) }
            .filter { it.type in MEAL_TYPES }
        val meal = listOf(recipe) + sides
        // A seasoning chosen here (#389) wins over the one the route came with.
        val overridden = chosenSeasonings()
        val mainSeasoningId = if (overridden.containsKey(recipe.id)) overridden[recipe.id] else route.seasoningId
        val seasoning = mainSeasoningId
            ?.let { snapshot.recipe(it) }
            ?.takeIf { it.id != recipe.id && it.type in SEASONING_TYPES && meal.any { dish -> dish.type in MEAL_TYPES } }
        // Each side's own seasoning, glaze or dressing (#364), when it still is one.
        val chosen = sideSeasoningsOf(route.sideRecipeIds, route.sideSeasoningIds)
        val sideSeasonings = sides.mapNotNull { side ->
            val id = if (overridden.containsKey(side.id)) overridden[side.id] else chosen[side.id]
            id?.let { snapshot.recipe(it) }?.takeIf { it.type in SEASONING_TYPES }?.let { side to it }
        }
        val seasoned = meal.filter { it.seasoning != Seasoning.NONE && it.type in MEAL_TYPES }.map { base ->
            base.id to if (base.id == recipe.id) seasoning?.id else sideSeasonings.firstOrNull { it.first.id == base.id }?.second?.id
        }
        val dishes = meal + listOfNotNull(seasoning) + sideSeasonings.map { it.second }
        return CookTarget(
            title = dishes.distinctBy { it.id }.joinToString(" & ") { it.name },
            recipeIds = dishes.map { it.id },
            mealId = null,
            portions = recipe.servings,
            mealType = null,
            leftoversAllowed = meal.any { it.type in MEAL_TYPES },
            noteRecipeId = recipe.id,
            noteRecipeName = recipe.name,
            sideSeasonings = sideSeasonings.map { (side, seasoning) -> side.id to seasoning.id },
            seasoned = seasoned,
        )
    }

    private fun defaults(state: KitchenState, target: CookTarget): CookChoices {
        val snapshot = state.snapshot
        val cooked = (route.portions ?: target.portions).coerceIn(1, MAX_PORTIONS)
        val mealType = when {
            !target.leftoversAllowed -> null
            target.made -> null
            target.mealId != null -> null
            else -> defaultCookMealType(snapshot.currentTime, snapshot.settings.dinnerTime)
        }
        val eatenSlot = mealType ?: target.mealType
        val eaten = when {
            !target.leftoversAllowed -> cooked
            // A snack or dessert: one eaten now, the rest go to the kitchen (#368 AC4).
            target.made -> 1
            eatenSlot == null -> cooked
            target.mealId != null -> snapshot.settings.defaultPortions(eatenSlot)
            else -> snapshot.portionsFor(snapshot.today, eatenSlot)
        }.coerceIn(0, cooked)
        return CookChoices(
            cooked = cooked,
            eaten = eaten,
            leftovers = if (target.leftoversAllowed) cooked - eaten else 0,
            toFreezer = 0,
            mealType = mealType,
            substitutions = if (target.mealId == null) RecipeDetailViewModel.decodeChosen(route.substitutes) else emptyMap(),
        )
    }

    private fun plan(state: KitchenState, target: CookTarget, choices: CookChoices): DeductionPlan =
        CookDeductionPlanner.plan(
            kitchen = state.snapshot,
            dishes = target.recipeIds.map { CookDish(it, choices.cooked) },
            mealId = target.mealId,
            simulation = state.simulation,
            edits = choices.edits,
        )

    private fun loaded(
        state: KitchenState,
        choices: CookChoices,
        transient: Transient,
        picker: Pair<Long, SeasoningChoices>?,
    ): MarkCookedUiState.Loaded {
        val target = checkNotNull(target(state))
        val plan = plan(state, target, choices)
        val views = CookPlanViews(state.snapshot, plan)
        val (seasonings, seasoningPicker) = seasonings(state, target, picker, choices.cooked)
        return MarkCookedUiState.Loaded(
            seasonings = seasonings,
            seasoningPicker = seasoningPicker,
            title = target.title,
            mealType = choices.mealType ?: target.mealType.takeIf { target.leftoversAllowed },
            planned = target.mealId != null,
            portions = PortionsView(
                cooked = choices.cooked,
                eaten = choices.eaten,
                leftovers = choices.leftovers,
                toFreezer = choices.toFreezer,
                showLeftovers = target.leftoversAllowed,
            ),
            madeKeepDays = target.madeKeepDays,
            lines = views.required,
            optional = views.optional,
            staples = views.staples(choices.stapleLevels),
            madeAhead = views.madeAhead(choices.madeAheadLevels),
            notDeducted = views.notDeducted,
            substitutes = cookSubstitutes(
                snapshot = state.snapshot,
                simulation = state.simulation,
                // A dish a made-ahead batch covers deducts nothing, so it has no substitutes to switch.
                dishes = plan.dishes - plan.madeAhead.map { it.dish }.toSet(),
                mealId = target.mealId,
                chosen = choices.substitutions,
            ),
            switching = transient.switching,
            editing = transient.editing?.let { views.editing(it) },
            dialog = transient.dialog,
            saving = transient.saving,
            noteRecipe = target.noteRecipeName,
        )
    }

    private fun recipeAmountOf(lineId: Long): Double? {
        val state = kitchen.state.value ?: return null
        val choices = choices.value ?: return null
        val target = target(state) ?: return null
        val plan = plan(state, target, choices)
        return (plan.lines + plan.optionalLines).firstOrNull { it.recipeLineId == lineId }?.recipeAmount
    }

    private fun updateChoices(update: (CookChoices) -> CookChoices) {
        if (transient.value.saving || transient.value.done) return
        choices.update { it?.let(update) }
    }

    private fun CookChoices.withLeftovers(leftovers: Int) = copy(leftovers = leftovers, toFreezer = toFreezer.coerceAtMost(leftovers))

    companion object {
        const val MAX_PORTIONS = 99
        private const val NOTE_KEY = "note"
        private const val SEASONINGS_KEY = "seasonings"
        private const val TAG = "MarkCooked"
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val AMOUNT_EPSILON = 1e-6
        private val MEAL_TYPES = RecipeTypes.PLANNABLE
        private val SEASONING_TYPES = SeasoningRules.SEASONING_TYPES
    }
}
