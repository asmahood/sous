package com.asmahood.sous.ui.week

import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.AcceptResult
import com.asmahood.sous.data.week.DraftEditResult
import com.asmahood.sous.data.week.DraftLeftoversResult
import com.asmahood.sous.data.week.PlanMyWeekRepository
import com.asmahood.sous.data.week.WeekDraft
import com.asmahood.sous.data.week.WeekSetup
import com.asmahood.sous.engine.compose.SideSuggestion
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A [PlanMyWeekRepository] for the setup and the draft: [defaultSetup] answers [setup] once
 * [setupReady] completes; [build] records its setup and answers [buildResult] once [buildGate]
 * completes. Edits (swap, lock, remove, sides, leftovers, Regenerate) and accept are recorded in
 * [calls] and answered once [editGate] completes; [sideSuggestions] answers [suggestions].
 */
class FakePlanMyWeekRepository(var setup: WeekSetup = WeekSetup(emptySet(), emptySet())) : PlanMyWeekRepository {
    val drafts = MutableStateFlow<WeekDraft?>(null)
    val builds = mutableListOf<WeekSetup>()
    var setupReady = CompletableDeferred(Unit)
    var buildGate = CompletableDeferred(Unit)
    var buildResult: () -> WeekDraft = { error("no draft scripted") }

    override val draft: StateFlow<WeekDraft?> = drafts

    override suspend fun defaultSetup(): WeekSetup {
        setupReady.await()
        return setup
    }

    override suspend fun build(setup: WeekSetup): WeekDraft {
        builds += setup
        buildGate.await()
        return buildResult().also { drafts.value = it }
    }

    /** Each draft edit, accept and discard, as its name and arguments. */
    val calls = mutableListOf<List<Any>>()

    /** Edits and accept wait for it, so a test can look at them running. */
    var editGate = CompletableDeferred(Unit)

    /** What an edit answers; by default the draft as it stands. */
    var editResult: () -> DraftEditResult = { drafts.value?.let { DraftEditResult.Updated(it) } ?: DraftEditResult.NoDraft }

    /** What accept answers; an Accepted result clears the draft. */
    var acceptResult: () -> AcceptResult = { AcceptResult.Accepted(emptyMap(), emptyList(), emptyList()) }

    private suspend fun edit(vararg call: Any): DraftEditResult {
        calls += call.toList()
        editGate.await()
        return editResult()
    }

    override suspend fun swap(date: LocalDate, recipeId: Long): DraftEditResult = edit("swap", date, recipeId)
    override suspend fun setLocked(date: LocalDate, locked: Boolean): DraftEditResult = edit("setLocked", date, locked)
    override suspend fun remove(date: LocalDate): DraftEditResult = edit("remove", date)
    /** What [sideSuggestions] answers, once [suggestionsGate] completes. */
    var suggestions: () -> List<SideSuggestion> = { emptyList() }
    var suggestionsGate = CompletableDeferred(Unit)

    /** What [addSide] answers for a side; by default [editResult]. */
    var addSideResult: (recipeId: Long) -> DraftEditResult = { editResult() }

    /** What [assignLeftovers] answers for its slots; by default the draft as it stands. */
    var leftoversResult: (List<LeftoverAssignment>) -> DraftLeftoversResult =
        { drafts.value?.let { DraftLeftoversResult.Assigned(it) } ?: DraftLeftoversResult.NoDraft }

    override suspend fun sideSuggestions(date: LocalDate): List<SideSuggestion> {
        calls += listOf("sideSuggestions", date)
        suggestionsGate.await()
        return suggestions()
    }
    override suspend fun addSide(date: LocalDate, recipeId: Long): DraftEditResult {
        calls += listOf("addSide", date, recipeId)
        editGate.await()
        return addSideResult(recipeId)
    }
    override suspend fun removeSide(date: LocalDate, recipeId: Long): DraftEditResult = edit("removeSide", date, recipeId)
    override suspend fun setSeasoning(date: LocalDate, baseId: Long, seasoningId: Long?): DraftEditResult =
        edit("setSeasoning", date, baseId, seasoningId ?: "none")
    override suspend fun assignLeftovers(date: LocalDate, slots: List<LeftoverAssignment>): DraftLeftoversResult {
        calls += listOf("assignLeftovers", date, slots)
        editGate.await()
        return leftoversResult(slots)
    }
    override suspend fun unassignLeftovers(slot: SlotRef): DraftEditResult = edit("unassignLeftovers", slot)
    override suspend fun regenerate(): DraftEditResult = edit("regenerate")
    override suspend fun accept(): AcceptResult {
        calls += listOf("accept")
        editGate.await()
        return acceptResult().also { if (it is AcceptResult.Accepted) drafts.value = null }
    }
    override fun discard() {
        calls += listOf("discard")
        drafts.value = null
    }

}
