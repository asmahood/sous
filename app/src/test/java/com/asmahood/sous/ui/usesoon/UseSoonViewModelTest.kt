package com.asmahood.sous.ui.usesoon

import com.asmahood.sous.data.inventory.Refreeze
import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.MoveResult
import com.asmahood.sous.data.inventory.SetUseByResult
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.inventory.UseSoonItem
import com.asmahood.sous.data.inventory.UseSoonList
import com.asmahood.sous.data.inventory.UseSoonQuantity
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.kitchen.AdjustAction
import com.asmahood.sous.ui.kitchen.AdjustDone
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository.Adjust
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository.Companion.ACTION_ID
import com.asmahood.sous.ui.kitchen.Quantity
import com.asmahood.sous.ui.kitchen.UndoProblem
import com.asmahood.sous.ui.kitchen.UseByDisplay
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class UseSoonViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val today = LocalDate.of(2026, 12, 8)
    private val days = MutableStateFlow(today)
    private val fakeInventory = FakeInventoryRepository()
    private val savedState = SavedStateHandle()
    private val subject by lazy { UseSoonViewModel(savedState, fakeInventory, DayTicker { days }) }

    private val received = mutableListOf<UseSoonMessage>()

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = subject.also { settle() }

    /** The fake and the messages, likewise: what they recorded after the work queued so far. */
    private val inventory get() = settle().let { fakeInventory }
    private val messages: List<UseSoonMessage> get() = settle().let { received }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        val messageCollector = launch { subject.messages.collect { received += it } }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
            messageCollector.cancel()
        }
    }

    private val state get() = viewModel.uiState.value as UseSoonUiState.Loaded

    private fun item(
        id: Long,
        name: String,
        useBy: LocalDate,
        quantity: UseSoonQuantity = UseSoonQuantity.Amount(500.0, BaseUnit.GRAM, null),
        location: Location = Location.FRIDGE,
        kind: InventoryKind = InventoryKind.INGREDIENT,
    ) = UseSoonItem(
        itemId = id,
        kind = kind,
        ingredientId = if (kind == InventoryKind.INGREDIENT) id else null,
        mealId = null,
        name = name,
        location = location,
        quantity = quantity,
        useBy = useBy,
        useByUserSet = false,
        openedAt = null,
    )

    private val chicken = item(1, "Chicken", today)
    private val chili = item(2, "Chili", today.plusDays(1), UseSoonQuantity.Portions(2.0), kind = InventoryKind.LEFTOVER)
    private val cream = item(3, "Cream", today.plusDays(2), UseSoonQuantity.AtLevel(Level.LOW))
    private val peas = item(4, "Peas", today.plusDays(1), location = Location.FREEZER)
    private val spinach = item(5, "Spinach", today.minusDays(2))
    private val marinade = item(6, "Garlic herb marinade", today.plusDays(1), UseSoonQuantity.AtLevel(Level.FULL), kind = InventoryKind.PREPARED)

    private suspend fun emit(useSoon: List<UseSoonItem> = emptyList(), past: List<UseSoonItem> = emptyList(), on: LocalDate = today) =
        inventory.useSoon(on).emit(UseSoonList(useSoon, past))

    private fun done(): UseSoonDone = (messages.last() as UseSoonMessage.Done).done

    // Listing

    @Test
    fun `loading until the list emits`() = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { subject.uiState.collect {} }
        try {
            assertEquals(UseSoonUiState.Loading, viewModel.uiState.value)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `lists both sections in the repository's order, leftovers included`() = runWithState {
        emit(useSoon = listOf(chicken, chili, cream), past = listOf(spinach))

        assertEquals(listOf("Chicken", "Chili", "Cream"), state.nextFewDays.map { it.name })
        assertEquals(listOf("Spinach"), state.pastUseBy.map { it.name })
        assertFalse(state.isEmpty)
        assertEquals(listOf(today), inventory.useSoonDays)
    }

    @Test
    fun `rows say how much, where and the use-by`() = runWithState {
        emit(useSoon = listOf(chicken, chili, cream), past = listOf(spinach))

        val (c, l, cr) = state.nextFewDays
        assertEquals(Quantity.Amount("500 g"), c.quantity)
        assertEquals(UseByDisplay(UseByStatus.USE_SOON, UseByLabel.of(today, today)!!), c.useBy)
        assertFalse(c.isLeftover)
        assertTrue(l.isLeftover)
        assertEquals("2", l.portions)
        assertNull(l.quantity)
        assertEquals(Quantity.AtLevel(Level.LOW), cr.quantity)
        assertTrue(cr.isLevel)
        assertEquals(chicken.ingredientId, c.ingredientId)
        assertNull(l.ingredientId)
        assertEquals(UseByStatus.EXPIRED, state.pastUseBy.single().useBy.status)
    }

    @Test
    fun `a prepared item is a made-ahead row with its level and no Recipes`() = runWithState {
        emit(useSoon = listOf(marinade, cream))

        val (m, cr) = state.nextFewDays
        assertTrue(m.isPrepared)
        assertFalse(m.isLevel)
        assertFalse(m.isLeftover)
        assertEquals(Quantity.AtLevel(Level.FULL), m.quantity)
        assertNull(m.ingredientId)
        assertTrue(m.canFreeze)
        assertFalse(cr.isPrepared)
        assertTrue(cr.isLevel)
    }

    @Test
    fun `used and thrown out a prepared item is used up, not set to Out`() = runWithState {
        emit(useSoon = listOf(marinade))

        viewModel.onUsed(6)
        assertEquals(UseSoonDone.Adjusted(AdjustDone(AdjustAction.UsedAll, "Garlic herb marinade", lowOnStock = false, actionId = ACTION_ID)), done())

        viewModel.onThrowOut(6)
        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)
        viewModel.onThrowOutConfirm()

        assertEquals(listOf<Adjust>(Adjust.UseAll(6), Adjust.ThrowOut(6, DiscardReason.SPOILED, null, null)), inventory.adjusts)
        assertEquals(
            UseSoonDone.Adjusted(AdjustDone(AdjustAction.ThrewOut(null, DiscardReason.SPOILED, level = false), "Garlic herb marinade", false, ACTION_ID)),
            done(),
        )
    }

    @Test
    fun `empty when nothing needs using soon`() = runWithState {
        emit()

        assertTrue(state.isEmpty)
    }

    @Test
    fun `a new day asks for that day's list`() = runWithState {
        emit(useSoon = listOf(chicken))
        days.value = today.plusDays(1)
        emit(past = listOf(chicken), on = today.plusDays(1))

        assertEquals(listOf(today, today.plusDays(1)), inventory.useSoonDays)
        assertEquals(today.plusDays(1), state.today)
        assertEquals(listOf("Chicken"), state.pastUseBy.map { it.name })
    }

    // Used

    @Test
    fun `used uses all of it and offers the undo`() = runWithState {
        emit(useSoon = listOf(chicken, chili, cream))

        viewModel.onUsed(2)

        assertEquals(listOf<Adjust>(Adjust.UseAll(2)), inventory.adjusts)
        assertEquals(UseSoonDone.Adjusted(AdjustDone(AdjustAction.UsedAll, "Chili", lowOnStock = false, actionId = ACTION_ID)), done())
    }

    @Test
    fun `used says when the ingredient is now low`() = runWithState {
        emit(useSoon = listOf(chicken))
        inventory.onAdjust = { AdjustResult.Updated(it.itemId, removed = true, lowOnStock = true, actionId = ACTION_ID) }

        viewModel.onUsed(1)

        assertTrue(((done() as UseSoonDone.Adjusted).done).lowOnStock)
    }

    @Test
    fun `an item gone before the change says so`() = runWithState {
        emit(useSoon = listOf(chicken))
        inventory.onAdjust = { AdjustResult.ItemNotFound }

        viewModel.onUsed(1)

        assertEquals(UseSoonMessage.ItemGone, messages.single())
    }

    @Test
    fun `a failed save says so and allows another try`() = runWithState {
        emit(useSoon = listOf(chicken))
        inventory.onAdjust = { throw SQLiteException("disk full") }

        viewModel.onUsed(1)

        assertEquals(UseSoonMessage.SaveFailed, messages.single())
        assertFalse(state.busy)
    }

    // Eat

    @Test
    fun `eat eats one portion of a leftover and offers the undo`() = runWithState {
        emit(useSoon = listOf(chicken, chili), past = listOf(spinach))

        viewModel.onEat(2)

        assertEquals(listOf<Adjust>(Adjust.EatPortions(2, 1.0)), inventory.adjusts)
        assertEquals(UseSoonDone.Adjusted(AdjustDone(AdjustAction.Ate("1", 1.0), "Chili", lowOnStock = false, actionId = ACTION_ID)), done())
    }

    @Test
    fun `eat with only half a portion left eats the half`() = runWithState {
        emit(useSoon = listOf(chili.copy(quantity = UseSoonQuantity.Portions(0.5))))

        viewModel.onEat(2)

        assertEquals(listOf<Adjust>(Adjust.EatPortions(2, 0.5)), inventory.adjusts)
        assertEquals(UseSoonDone.Adjusted(AdjustDone(AdjustAction.Ate("½", 0.5), "Chili", lowOnStock = false, actionId = ACTION_ID)), done())
    }

    @Test
    fun `eat works on a leftover past its use-by`() = runWithState {
        emit(past = listOf(chili.copy(useBy = today.minusDays(1))))

        viewModel.onEat(2)

        assertEquals(listOf<Adjust>(Adjust.EatPortions(2, 1.0)), inventory.adjusts)
    }

    @Test
    fun `an ingredient item isn't eaten`() = runWithState {
        emit(useSoon = listOf(chicken))

        viewModel.onEat(1)

        assertTrue(inventory.adjusts.isEmpty())
        assertTrue(messages.isEmpty())
    }

    @Test
    fun `eating a leftover gone before the change says so`() = runWithState {
        emit(useSoon = listOf(chili))
        inventory.onAdjust = { AdjustResult.ItemNotFound }

        viewModel.onEat(2)

        assertEquals(UseSoonMessage.ItemGone, messages.single())
    }

    // Thrown out

    @Test
    fun `thrown out asks for a reason, none picked for an item due soon`() = runWithState {
        emit(useSoon = listOf(chicken))

        viewModel.onThrowOut(1)
        assertEquals(ThrowOutRequest(state.nextFewDays.single(), reason = null), state.throwOut)

        viewModel.onThrowOutConfirm()
        assertTrue(inventory.adjusts.isEmpty())

        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)
        viewModel.onThrowOutConfirm()

        assertEquals(listOf<Adjust>(Adjust.ThrowOut(1, DiscardReason.SPOILED, null, null)), inventory.adjusts)
        assertNull(state.throwOut)
        assertEquals(
            UseSoonDone.Adjusted(AdjustDone(AdjustAction.ThrewOut(null, DiscardReason.SPOILED), "Chicken", lowOnStock = false, actionId = ACTION_ID)),
            done(),
        )
    }

    @Test
    fun `thrown out picks Expired for an item past its use-by`() = runWithState {
        emit(past = listOf(spinach))

        viewModel.onThrowOut(5)
        viewModel.onThrowOutConfirm()

        assertEquals(listOf<Adjust>(Adjust.ThrowOut(5, DiscardReason.EXPIRED, null, null)), inventory.adjusts)
    }

    @Test
    fun `throwing out a level item says it was set to Out`() = runWithState {
        emit(useSoon = listOf(cream))

        viewModel.onThrowOut(3)
        viewModel.onThrowOutReasonChange(DiscardReason.OTHER)
        viewModel.onThrowOutConfirm()

        assertEquals(AdjustAction.ThrewOut(null, DiscardReason.OTHER, level = true), (done() as UseSoonDone.Adjusted).done.action)
    }

    @Test
    fun `cancelling throw out saves nothing`() = runWithState {
        emit(useSoon = listOf(chicken))

        viewModel.onThrowOut(1)
        viewModel.onThrowOutDismiss()

        assertNull(state.throwOut)
        assertTrue(inventory.adjusts.isEmpty())
    }

    @Test
    fun `the dialog closes when its item leaves the list`() = runWithState {
        emit(useSoon = listOf(chicken))
        viewModel.onThrowOut(1)

        emit()

        assertNull(state.throwOut)
    }

    // Move to freezer

    @Test
    fun `freeze moves all of it to the freezer and offers the undo`() = runWithState {
        emit(useSoon = listOf(chicken))
        inventory.onMove = { MoveResult.Moved(it.itemId, today.plusMonths(3), wasPastUseBy = false, actionId = ACTION_ID) }

        viewModel.onFreeze(1)

        assertEquals(listOf(FakeInventoryRepository.Move(1, Location.FREEZER, null, null, null)), inventory.moves)
        assertEquals(
            UseSoonDone.Adjusted(AdjustDone(AdjustAction.Moved(null, Location.FREEZER, today.plusMonths(3)), "Chicken", lowOnStock = false, actionId = ACTION_ID)),
            done(),
        )
    }

    @Test
    fun `items already in the freezer can't be frozen`() = runWithState {
        emit(useSoon = listOf(peas))

        assertFalse(state.nextFewDays.single().canFreeze)
        viewModel.onFreeze(4)

        assertTrue(inventory.moves.isEmpty())
    }

    @Test
    fun `thawed raw meat isn't offered the freezer, other thawed items are`() = runWithState {
        emit(useSoon = listOf(chicken.copy(refreeze = Refreeze.NOT_ADVISED), chili.copy(refreeze = Refreeze.THAWED_EARLIER)))

        val (meat, leftover) = state.nextFewDays
        assertFalse(meat.canFreeze)
        assertEquals(Refreeze.NOT_ADVISED, meat.refreeze)
        assertTrue(leftover.canFreeze)
        assertEquals(Refreeze.THAWED_EARLIER, leftover.refreeze)
        viewModel.onFreeze(1)
        assertTrue(inventory.moves.isEmpty())
    }

    @Test
    fun `with no freezer shelf life it asks for a use-by and moves with it`() = runWithState {
        emit(useSoon = listOf(chili))
        inventory.onMove = {
            if (it.useBy == null) MoveResult.NeedsUseBy(Location.FREEZER) else MoveResult.Moved(it.itemId, it.useBy, false, ACTION_ID)
        }

        viewModel.onFreeze(2)

        assertEquals(UseByRequest(state.nextFewDays.single(), UseByPurpose.FREEZE, today), state.useByPicker)
        assertTrue(messages.isEmpty())

        viewModel.onUseByPicked(today.plusDays(60))

        assertNull(state.useByPicker)
        assertEquals(today.plusDays(60), inventory.moves.last().useBy)
        assertEquals(AdjustAction.Moved(null, Location.FREEZER, today.plusDays(60)), (done() as UseSoonDone.Adjusted).done.action)
    }

    @Test
    fun `an item past its use-by is warned before it goes into the freezer`() = runWithState {
        // Listed as due soon, but the day has moved on since.
        emit(useSoon = listOf(spinach))

        viewModel.onFreeze(5)

        assertEquals(state.nextFewDays.single(), state.freezerWarning)
        assertTrue(inventory.moves.isEmpty())

        viewModel.onFreezerWarningContinue()

        assertNull(state.freezerWarning)
        assertEquals(1, inventory.moves.size)
    }

    @Test
    fun `cancelling the freezer warning moves nothing`() = runWithState {
        emit(useSoon = listOf(spinach))

        viewModel.onFreeze(5)
        viewModel.onFreezerWarningCancel()

        assertNull(state.freezerWarning)
        assertTrue(inventory.moves.isEmpty())
    }

    // Still good

    @Test
    fun `still good asks for a date two days out and sets it`() = runWithState {
        emit(past = listOf(spinach))

        viewModel.onStillGood(5)

        assertEquals(UseByRequest(state.pastUseBy.single(), UseByPurpose.STILL_GOOD, today.plusDays(2)), state.useByPicker)

        viewModel.onUseByPicked(today.plusDays(3))

        assertEquals(listOf(5L to today.plusDays(3)), inventory.useBys)
        assertNull(state.useByPicker)
        assertEquals(UseSoonDone.StillGood("Spinach", today.plusDays(3), ACTION_ID), done())
    }

    @Test
    fun `still good with the date it already has offers nothing`() = runWithState {
        emit(past = listOf(spinach))
        inventory.onSetUseBy = { _, _ -> SetUseByResult.Updated(actionId = null) }

        viewModel.onStillGood(5)
        viewModel.onUseByPicked(today.plusDays(2))

        assertTrue(messages.isEmpty())
    }

    @Test
    fun `dismissing the picker saves nothing`() = runWithState {
        emit(past = listOf(spinach))

        viewModel.onStillGood(5)
        viewModel.onUseByDismiss()

        assertNull(state.useByPicker)
        assertTrue(inventory.useBys.isEmpty())
    }

    @Test
    fun `dialogs survive a restart`() = runWithState {
        emit(past = listOf(spinach))
        viewModel.onStillGood(5)

        val restored = UseSoonViewModel(savedState, inventory, DayTicker { days })
        val collector = launch { restored.uiState.collect {} }
        try {
            settle()
            assertEquals(UseByPurpose.STILL_GOOD, (restored.uiState.value as UseSoonUiState.Loaded).useByPicker?.purpose)
        } finally {
            collector.cancel()
        }
    }

    // Undo

    @Test
    fun `an offered change can be undone`() = runWithState {
        emit(useSoon = listOf(chicken))
        val action = UndoableAction("Used all chicken", ACTION_ID)

        viewModel.onUndoable(action)
        assertEquals(action, viewModel.undoAction)

        viewModel.onUndo(ACTION_ID)

        assertEquals(listOf(ACTION_ID), inventory.undos)
        assertNull(viewModel.undoAction)
        assertTrue(messages.isEmpty())
    }

    @Test
    fun `an undo that can't be done says why`() = runWithState {
        emit(useSoon = listOf(chicken))
        inventory.onUndo = { UndoResult.Superseded }
        viewModel.onUndoable(UndoableAction("Used all chicken", ACTION_ID))

        viewModel.onUndo(ACTION_ID)

        assertEquals(UseSoonMessage.UndoFailed(UndoProblem.SUPERSEDED), messages.single())
    }

    @Test
    fun `the offered undo survives a restart until dismissed`() = runWithState {
        emit(useSoon = listOf(chicken))
        val action = UndoableAction("Used all chicken", ACTION_ID)
        viewModel.onUndoable(action)

        assertEquals(action, UseSoonViewModel(savedState, inventory, DayTicker { days }).undoAction)

        viewModel.onUndoDismissed()
        assertNull(UseSoonViewModel(savedState, inventory, DayTicker { days }).undoAction)
    }
}
