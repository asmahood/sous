package com.asmahood.sous.ui.week

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.kitchen.SeasoningChoices
import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SLOT_REF_ORDER
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.AcceptResult
import com.asmahood.sous.data.week.DraftEditResult
import com.asmahood.sous.data.week.DraftLeftoversResult
import com.asmahood.sous.data.week.PlanMyWeekRepository
import com.asmahood.sous.data.week.WeekDraft
import com.asmahood.sous.data.week.seasoningsIn
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.ui.plan.TooLateUi
import com.asmahood.sous.ui.plan.WeekAccepted
import com.asmahood.sous.ui.recipes.seasoningPickerView
import com.asmahood.sous.ui.today.startedNowWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What a draft action did, once each. */
sealed interface PlanWeekDraftEvent {
    /** The draft is written into the plan: return to the plan with [accepted]. */
    data class Accepted(val accepted: WeekAccepted) : PlanWeekDraftEvent

    /** The session changed meanwhile, so nothing was done. */
    data object SessionChanged : PlanWeekDraftEvent

    /** An edit or Regenerate failed; the draft is unchanged. */
    data object Failed : PlanWeekDraftEvent

    /** Accepting failed; the draft is kept. */
    data object AcceptFailed : PlanWeekDraftEvent

    /** Saving where the leftovers go was refused for [refusal]; the draft is as it was. */
    data class LeftoversRefused(val refusal: DraftLeftoversResult) : PlanWeekDraftEvent
}

/**
 * The Plan my week draft (#37 AC2, AC6, AC7, AC9): the shared draft by day, with what the plan
 * already holds on its days. I can swap, lock or remove a session, add or take off its sides,
 * change where its leftovers go, and Regenerate the unlocked ones, one action at a time; Accept
 * writes the draft into the plan and [discard] drops it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlanWeekDraftViewModel @Inject constructor(
    private val planMyWeek: PlanMyWeekRepository,
    plan: PlanRepository,
    dayTicker: DayTicker,
    private val kitchenState: KitchenStateRepository,
) : ViewModel() {

    private val busy = MutableStateFlow(false)
    private val edited = MutableStateFlow(false)

    /** The Add side sheet, while it's open. */
    private val sides = MutableStateFlow<SidesInput?>(null)

    /** The leftover slots view, while it's open. */
    private val leftoverEdit = MutableStateFlow<LeftoversInput?>(null)

    /** The dish whose seasoning picker is open (#389), while it is. */
    private val seasoningPickerFor = MutableStateFlow<SeasoningPickerFor?>(null)

    /** Set as the draft is accepted or discarded: its clearing then isn't shown as [PlanWeekDraftUiState.Gone]. */
    private val closing = MutableStateFlow(false)
    private val _events = Channel<PlanWeekDraftEvent>(Channel.BUFFERED)

    /** The actions' outcomes, once each. */
    val events: Flow<PlanWeekDraftEvent> = _events.receiveAsFlow()

    /** The draft to show: the last one while closing, so the screen doesn't blink as it leaves. */
    private val shown: Flow<Shown> = combine(planMyWeek.draft, closing) { draft, closing -> draft to closing }
        .runningFold<Pair<WeekDraft?, Boolean>, Shown>(Shown.Loading) { previous, (draft, closing) ->
            when {
                draft != null -> Shown.Draft(draft)
                closing && previous is Shown.Draft -> previous
                else -> Shown.Gone
            }
        }

    val uiState: StateFlow<PlanWeekDraftUiState> =
        combine(shown, dayTicker.days()) { shown, today -> shown to today }
            .flatMapLatest { (shown, today) ->
                when (shown) {
                    Shown.Loading -> flowOf(PlanWeekDraftUiState.Loading)
                    Shown.Gone -> flowOf(PlanWeekDraftUiState.Gone)
                    is Shown.Draft -> {
                        val draft = shown.draft
                        val from = draft.dates.minOrNull() ?: today
                        val to = draft.dates.maxOrNull() ?: today
                        combine(
                            plan.observeSlots(from, to),
                            sides,
                            leftoverEdit,
                            kitchenState.state,
                            pickerOptions(draft),
                        ) { entries, sides, leftovers, kitchen, picker ->
                            buildDraftReady(draft, entries, today)
                                .withSeasonings(draft, kitchen, picker)
                                .withOverlays(draft, today, sides, leftovers)
                        }
                    }
                }
            }
            .combine(combine(busy, edited) { busy, edited -> busy to edited }) { state, (busy, edited) ->
                if (state is PlanWeekDraftUiState.Ready) state.copy(busy = busy, edited = edited) else state
            }
            .stateIn(viewModelScope, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), PlanWeekDraftUiState.Loading)

    /** Swaps the main of the session on [date] for its alternative [recipeId]. */
    fun swap(date: LocalDate, recipeId: Long) = edit { planMyWeek.swap(date, recipeId) }

    /** Locks or unlocks the session on [date]: Regenerate keeps a locked one. */
    fun setLocked(date: LocalDate, locked: Boolean) = edit { planMyWeek.setLocked(date, locked) }

    /** Removes the session on [date]: its dinner and leftover slots become gaps. */
    fun remove(date: LocalDate) = edit { planMyWeek.remove(date) }

    /** Takes side [recipeId] off the session on [date]. */
    fun removeSide(date: LocalDate, recipeId: Long) = edit { planMyWeek.removeSide(date, recipeId) }

    // ---- Add a side ----

    /** Opens the Add side sheet for the session on [date] and loads its suggestions. */
    fun openSides(date: LocalDate) {
        if (busy.value) return
        val input = SidesInput(date)
        sides.value = input
        viewModelScope.launch {
            try {
                val options = planMyWeek.sideSuggestions(date).map {
                    SideOptionUi(it.recipe.id, it.recipe.name, it.scored.match.bucket, it.scored.match.missingCount, it.sharesCuisine)
                }
                sides.update { if (it === input) it.copy(loading = false, options = options) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sides.compareAndSet(input, null)
                _events.send(PlanWeekDraftEvent.Failed)
            }
        }
    }

    /** Ticks or unticks suggested side [recipeId]. */
    fun toggleSide(recipeId: Long) = sides.update { input ->
        if (input == null || input.loading || input.options.none { it.recipeId == recipeId }) {
            input
        } else {
            input.copy(picked = if (recipeId in input.picked) input.picked - recipeId else input.picked + recipeId)
        }
    }

    fun dismissSides() {
        sides.value = null
    }

    /** Adds the ticked sides, best first, and closes the sheet; stops at the first one refused. */
    fun addSides() {
        val input = sides.value ?: return
        val picked = input.options.filter { it.recipeId in input.picked }.map { it.recipeId }
        if (input.loading || picked.isEmpty() || busy.value) return
        sides.value = null
        edit {
            var result: DraftEditResult = DraftEditResult.NoDraft
            for (recipeId in picked) {
                result = planMyWeek.addSide(input.date, recipeId)
                if (result !is DraftEditResult.Updated) break
                edited.value = true
            }
            result
        }
    }

    // ---- Leftovers ----

    /** Opens where the leftovers of the session on [date] go, ticked as they are now. */
    fun openLeftovers(date: LocalDate) {
        if (busy.value) return
        val session = planMyWeek.draft.value?.session(date) ?: return
        leftoverEdit.value = LeftoversInput(date, session.leftovers.mapTo(HashSet()) { SlotRef(it.date, it.mealType) })
    }

    /** Ticks or unticks [ref]; a row that can't be toggled is ignored. */
    fun toggleLeftover(ref: SlotRef) {
        val row = (uiState.value as? PlanWeekDraftUiState.Ready)?.leftoverPick?.rows?.firstOrNull { it.ref == ref } ?: return
        if (!row.enabled) return
        leftoverEdit.update { input ->
            input?.copy(ticked = if (row.checked) input.ticked - ref else input.ticked + ref)
        }
    }

    fun dismissLeftovers() {
        leftoverEdit.value = null
    }

    /**
     * Saves the ticked slots: takes the session's leftovers out of the unticked ones, then assigns
     * the newly ticked ones. If that's refused, the slots taken out are put back as they were and
     * [PlanWeekDraftEvent.LeftoversRefused] is sent, keeping the view open.
     */
    fun saveLeftovers() {
        val pick = (uiState.value as? PlanWeekDraftUiState.Ready)?.leftoverPick ?: return
        val session = planMyWeek.draft.value?.session(pick.date) ?: return
        if (!pick.canSave || !busy.compareAndSet(expect = false, update = true)) return
        val ticked = pick.ticked
        val removed = session.leftovers.filter { SlotRef(it.date, it.mealType) !in ticked }
        val added = ticked - pick.current
        viewModelScope.launch {
            val unassigned = mutableListOf<LeftoverAssignment>()
            try {
                for (slot in removed) {
                    val ref = SlotRef(slot.date, slot.mealType)
                    when (planMyWeek.unassignLeftovers(ref)) {
                        is DraftEditResult.Updated -> unassigned += LeftoverAssignment(ref, slot.portions)
                        DraftEditResult.NoDraft -> return@launch
                        else -> {
                            restore(pick.date, unassigned)
                            _events.send(PlanWeekDraftEvent.SessionChanged)
                            return@launch
                        }
                    }
                }
                if (added.isNotEmpty()) {
                    val assignments = added.sortedWith(SLOT_REF_ORDER).map { LeftoverAssignment(it) }
                    when (val result = planMyWeek.assignLeftovers(pick.date, assignments)) {
                        is DraftLeftoversResult.Assigned -> Unit
                        DraftLeftoversResult.NoDraft -> return@launch
                        is DraftLeftoversResult.NoSession -> {
                            leftoverEdit.value = null
                            _events.send(PlanWeekDraftEvent.SessionChanged)
                            return@launch
                        }
                        else -> {
                            restore(pick.date, unassigned)
                            _events.send(PlanWeekDraftEvent.LeftoversRefused(result))
                            return@launch
                        }
                    }
                }
                leftoverEdit.value = null
                edited.value = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (unassigned.isNotEmpty()) edited.value = true
                _events.send(PlanWeekDraftEvent.Failed)
            } finally {
                busy.value = false
            }
        }
    }

    /** Puts back [slots] taken out of the session on [date]'s leftovers by a save that was refused. */
    private suspend fun restore(date: LocalDate, slots: List<LeftoverAssignment>) {
        if (slots.isEmpty()) return
        if (planMyWeek.assignLeftovers(date, slots) !is DraftLeftoversResult.Assigned) edited.value = true
    }

    /** Re-plans the unlocked sessions. */
    fun regenerate() = edit { planMyWeek.regenerate() }

    // ---- Seasonings (#389) ----

    /** Opens the seasoning picker for the session on [date]'s main or side [baseId]. */
    fun openSeasoningPicker(date: LocalDate, baseId: Long) {
        if (busy.value) return
        seasoningPickerFor.value = SeasoningPickerFor(date, baseId)
    }

    fun dismissSeasoningPicker() {
        seasoningPickerFor.value = null
    }

    /** The picker's choice for its dish: [seasoningId], or None this time when null. */
    fun chooseSeasoning(seasoningId: Long?) {
        val open = seasoningPickerFor.value ?: return
        seasoningPickerFor.value = null
        edit { planMyWeek.setSeasoning(open.date, open.baseId, seasoningId) }
    }

    /** What the open picker offers its dish at the session's portions; null while it's closed or the session is gone. */
    private fun pickerOptions(draft: WeekDraft): Flow<PickerOptions?> = seasoningPickerFor.flatMapLatest { open ->
        val session = open?.let { draft.session(it.date) }
        if (open == null || session == null) {
            flowOf(null)
        } else {
            kitchenState.observeSeasoningChoices(open.baseId, session.portions).map { PickerOptions(open, it) }
        }
    }.onStart { emit(null) }

    /** Each session's seasonings as they'd be accepted, and the open picker. */
    private fun PlanWeekDraftUiState.Ready.withSeasonings(draft: WeekDraft, kitchen: KitchenState?, picker: PickerOptions?): PlanWeekDraftUiState.Ready {
        // Until the kitchen state is first computed, the sessions show without their seasonings.
        if (kitchen == null) return this
        val snapshot = kitchen.snapshot
        val seasonings = draft.sessions.associate { session ->
            val picks = session.seasoningsIn(kitchen)
            session.date to picks.mapNotNull { (baseId, id) ->
                val base = snapshot.recipe(baseId) ?: return@mapNotNull null
                val kind = SeasoningRules.normalise(base.type, base.seasoning).takeIf { it != Seasoning.NONE } ?: return@mapNotNull null
                SeasoningUi(kind, id, id?.let { snapshot.recipe(it)?.name }, baseId, noneChosen = id == null && session.seasonings.containsKey(baseId))
            }
        }
        val days = days.map { day ->
            val cook = day.dinner as? DraftSlotUi.Cook ?: return@map day
            day.copy(dinner = DraftSlotUi.Cook(cook.session.copy(seasonings = seasonings[cook.session.date].orEmpty())))
        }
        val pickerView = picker?.let { p ->
            val session = draft.session(p.open.date) ?: return@let null
            val ui = seasonings[p.open.date]?.firstOrNull { it.baseId == p.open.baseId } ?: return@let null
            val base = snapshot.recipe(ui.baseId)
            seasoningPickerView(
                baseId = ui.baseId,
                kind = ui.kind,
                protein = base?.mainProtein?.takeIf { it != Protein.NONE } ?: Protein.VEGETABLES.takeIf { base?.type == RecipeType.SIDE },
                portions = session.portions,
                mealId = null,
                choices = p.choices,
                selected = ui.selectedId,
                noneChosen = ui.noneChosen,
            )
        }
        return copy(days = days, seasoningPicker = pickerView)
    }

    /**
     * Writes the draft into the plan and sends [PlanWeekDraftEvent.Accepted]; on failure sends
     * [PlanWeekDraftEvent.AcceptFailed] and keeps the draft. Ignored while another action runs.
     */
    fun accept() {
        if (!busy.compareAndSet(expect = false, update = true)) return
        closing.value = true
        viewModelScope.launch {
            try {
                when (val result = planMyWeek.accept()) {
                    is AcceptResult.Accepted -> _events.send(
                        PlanWeekDraftEvent.Accepted(
                            WeekAccepted(
                                sessions = result.mealIds.size,
                                skipped = result.skippedSessions,
                                keptSlots = result.keptSlots,
                                tooLate = result.tooLate.map { TooLateUi(it.marinade, it.marinateMinHours, it.slot) },
                            ),
                        ),
                    )
                    // The draft is gone: show it.
                    AcceptResult.NoDraft -> closing.value = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                closing.value = false
                _events.send(PlanWeekDraftEvent.AcceptFailed)
            } finally {
                busy.value = false
            }
        }
    }

    /** Drops the draft, as I leave without accepting it. */
    fun discard() {
        closing.value = true
        planMyWeek.discard()
    }

    private fun edit(block: suspend () -> DraftEditResult) {
        if (!busy.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                when (block()) {
                    is DraftEditResult.Updated -> edited.value = true
                    // The draft is gone; the state shows it.
                    DraftEditResult.NoDraft -> Unit
                    is DraftEditResult.NoSession,
                    is DraftEditResult.NotAnOption,
                    is DraftEditResult.NotASide,
                    is DraftEditResult.NoLeftovers,
                    -> _events.send(PlanWeekDraftEvent.SessionChanged)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(PlanWeekDraftEvent.Failed)
            } finally {
                busy.value = false
            }
        }
    }

    /** The Add side sheet's input: the session's [date], its suggestions once loaded, the [picked] ones. */
    private data class SidesInput(
        val date: LocalDate,
        val loading: Boolean = true,
        val options: List<SideOptionUi> = emptyList(),
        val picked: Set<Long> = emptySet(),
    )

    /** The seasoning picker is open for the session on [date]'s main or side [baseId]. */
    private data class SeasoningPickerFor(val date: LocalDate, val baseId: Long)

    private data class PickerOptions(val open: SeasoningPickerFor, val choices: SeasoningChoices)

    /** The leftover slots view's input: the session's [date] and the [ticked] slots. */
    private data class LeftoversInput(val date: LocalDate, val ticked: Set<SlotRef>)

    /** The open sheets on top of the draft; one whose session is gone isn't shown. */
    private fun PlanWeekDraftUiState.Ready.withOverlays(
        draft: WeekDraft,
        today: LocalDate,
        sides: SidesInput?,
        leftovers: LeftoversInput?,
    ) = copy(
        sidePicker = sides?.let { input ->
            session(input.date)?.let { SidePickerUi(input.date, it.name, input.loading, input.options, input.picked) }
        },
        leftoverPick = leftovers?.let { input ->
            draft.session(input.date)?.let { buildDraftLeftoverPick(draft, it, today, input.ticked) }
        },
    )

    private sealed interface Shown {
        data object Loading : Shown

        data object Gone : Shown

        data class Draft(val draft: WeekDraft) : Shown
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
