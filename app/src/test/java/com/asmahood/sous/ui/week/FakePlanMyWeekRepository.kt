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
 * A [PlanMyWeekRepository] for the setup: [defaultSetup] answers [setup] once [setupReady]
 * completes; [build] records its setup and answers [buildResult] once [buildGate] completes.
 * The draft edits aren't used.
 */
class FakePlanMyWeekRepository(var setup: WeekSetup) : PlanMyWeekRepository {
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

    override suspend fun swap(date: LocalDate, recipeId: Long): DraftEditResult = unused()
    override suspend fun setLocked(date: LocalDate, locked: Boolean): DraftEditResult = unused()
    override suspend fun remove(date: LocalDate): DraftEditResult = unused()
    override suspend fun sideSuggestions(date: LocalDate): List<SideSuggestion> = unused()
    override suspend fun addSide(date: LocalDate, recipeId: Long): DraftEditResult = unused()
    override suspend fun removeSide(date: LocalDate, recipeId: Long): DraftEditResult = unused()
    override suspend fun assignLeftovers(date: LocalDate, slots: List<LeftoverAssignment>): DraftLeftoversResult = unused()
    override suspend fun unassignLeftovers(slot: SlotRef): DraftEditResult = unused()
    override suspend fun regenerate(): DraftEditResult = unused()
    override suspend fun accept(): AcceptResult = unused()
    override fun discard() {
        drafts.value = null
    }

    private fun unused(): Nothing = throw UnsupportedOperationException("not used by the setup")
}
