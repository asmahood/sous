package com.asmahood.sous.ui.digest

import com.asmahood.sous.data.inventory.Refreeze
import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.MoveResult
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.components.UndoableAction
import com.asmahood.sous.ui.kitchen.AdjustAction
import com.asmahood.sous.ui.kitchen.AdjustDone
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository.Companion.ACTION_ID
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository.Move
import com.asmahood.sous.ui.kitchen.UndoProblem
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import com.asmahood.sous.notifications.digest.MarinadeStart
import com.asmahood.sous.notifications.digest.MealDay
import com.asmahood.sous.notifications.digest.marinadeDigestKitchen
import java.time.LocalTime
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
class DigestViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val kitchenState = FakeKitchenStateRepository()
    private val fakeInventory = FakeInventoryRepository()
    private val savedState = SavedStateHandle()
    private val subject by lazy { DigestViewModel(savedState, kitchenState, fakeInventory) }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = settle().let { subject }

    /** The inventory fake, likewise: what it recorded after the work queued so far. */
    private val inventory get() = settle().let { fakeInventory }

    private val received = mutableListOf<DigestMessage>()

    /** The messages so far, once the work queued so far has run. */
    private val messages get() = settle().let { received }

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    private val k = DigestKitchen()
    private val today = k.today
    private val tomorrow = k.tomorrow

    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collectors = listOf(
            launch { subject.uiState.collect {} },
            launch { subject.messages.collect { received += it } },
        )
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collectors.forEach { it.cancel() }
        }
    }

    private val state get() = viewModel.uiState.value as DigestUiState.Loaded

    private fun show() {
        kitchenState.state.value = k.state()
    }

    private fun done(): AdjustDone = (messages.last() as DigestMessage.Done).done

    private fun moved(itemId: Long = 99, useBy: java.time.LocalDate? = today.plusDays(2)) =
        MoveResult.Moved(itemId, useBy, wasPastUseBy = false, actionId = ACTION_ID)

    // A use-soon fridge batch of spinach (item 1) and a frozen one of peas (item 2), and a frozen
    // salmon batch (item 3) tomorrow's dinner needs half of.
    private fun useSoonAndThawKitchen() {
        val spinach = k.ingredient(10, "Spinach")
        val peas = k.ingredient(11, "Peas")
        val salmon = k.ingredient(12, "Salmon")
        k.stock(1, spinach, 200.0, Location.FRIDGE, useBy = today.plusDays(1))
        k.stock(2, peas, 300.0, Location.FREEZER, useBy = today)
        k.stock(3, salmon, 1000.0, Location.FREEZER, useBy = today.plusDays(60))
        k.meal(1, recipeId = 1, name = "Teriyaki salmon", date = tomorrow, lines = mapOf(salmon to 500.0))
    }

    // ---- Listing ---------------------------------------------------------------------------------

    @Test
    fun `loading until the kitchen state is ready`() = runWithState {
        assertEquals(DigestUiState.Loading, viewModel.uiState.value)
    }

    @Test
    fun `empty when there's nothing to report`() = runWithState {
        show()

        assertTrue(state.isEmpty)
        assertEquals(today, state.today)
    }

    @Test
    fun `tonight is the planned dinner, seasonings left out, opening the main dish with the meal`() = runWithState {
        k.meal(7, recipeId = 4, name = "Tray bake chicken", date = today, sides = listOf("Rice"), seasonings = listOf("Smoky rub"))
        show()

        assertEquals(DigestTonightRow(mealId = 7, dishes = listOf("Tray bake chicken", "Rice"), leftovers = false, recipeId = 4), state.tonight)
        assertFalse(state.isEmpty)
    }

    @Test
    fun `a marinade to start is a row opening its recipe, after the rest`() = runWithState {
        kitchenState.state.value = marinadeDigestKitchen()

        assertEquals(
            listOf(
                DigestMarinadeRow(
                    recipeId = 8,
                    mealId = 7,
                    name = "Teriyaki marinade",
                    start = MarinadeStart(MarinadeStart.Day.TONIGHT, LocalTime.of(21, 0)),
                    notBefore = null,
                    minHours = "21",
                    maxHours = null,
                    mealDay = MealDay.Tomorrow,
                    mealType = MealType.DINNER,
                    dish = "Salmon",
                ),
            ),
            state.marinades,
        )
        assertFalse(state.isEmpty)
    }

    @Test
    fun `a marinade with a maximum says not before while that's still ahead`() = runWithState {
        kitchenState.state.value = marinadeDigestKitchen(minHours = 20.5, maxHours = 26.0)
        val row = state.marinades.single()
        assertEquals(LocalTime.of(21, 30), row.start.at)
        assertEquals("20.5", row.minHours)
        assertEquals("26", row.maxHours)
        // Dinner tomorrow at 6 pm, 26 h before: 4 pm today, after the kitchen's noon.
        assertEquals(LocalTime.of(16, 0), row.notBefore)

        kitchenState.state.value = marinadeDigestKitchen(minHours = 21.0, maxHours = 32.0)
        assertNull(state.marinades.single().notBefore)
    }

    @Test
    fun `a leftovers night is tonight as leftovers`() = runWithState {
        k.meal(3, recipeId = 5, name = "Chili", cooked = true)
        k.meal(3, recipeId = 5, name = "Chili", date = today, kind = SlotKind.LEFTOVERS)
        show()

        assertEquals(DigestTonightRow(mealId = 3, dishes = listOf("Chili"), leftovers = true, recipeId = 5), state.tonight)
    }

    @Test
    fun `use soon lists the digest's items in its order, with Recipes only for ingredients and Freeze only outside the freezer`() = runWithState {
        useSoonAndThawKitchen()
        k.item(InventoryItem(id = 4, kind = InventoryKind.LEFTOVER, name = "Chili", location = Location.FRIDGE, amount = 2.0, useBy = today.plusDays(2), addedAt = k.now))
        show()

        assertEquals(listOf("Peas", "Spinach", "Chili"), state.useSoon.map { it.name })
        val (peas, spinach, chili) = state.useSoon
        assertEquals(11L, peas.ingredientId)
        assertFalse(peas.canFreeze)
        assertTrue(spinach.canFreeze)
        assertEquals(UseByDisplay(UseByStatus.USE_SOON, UseByLabel.of(today.plusDays(1), today)!!), spinach.useBy)
        assertTrue(chili.isLeftover)
        assertNull(chili.ingredientId)
    }

    @Test
    fun `a thaw row says how much tomorrow's meal needs and moves just that`() = runWithState {
        useSoonAndThawKitchen()
        show()

        val row = state.thaw.single()
        assertEquals(3L, row.itemId)
        assertEquals("Salmon", row.name)
        assertEquals("500 g", row.amount)
        assertEquals(listOf(DigestThawMeal(MealType.DINNER, "Teriyaki salmon")), row.forMeals)
        assertEquals(500.0, row.moveAmount!!, 1e-9)
        assertEquals("g", row.moveUnit)
    }

    @Test
    fun `a thaw item the meal needs all of moves whole`() = runWithState {
        val salmon = k.ingredient(12, "Salmon")
        k.stock(3, salmon, 400.0, Location.FREEZER, useBy = today.plusDays(60))
        k.meal(1, recipeId = 1, name = "Teriyaki salmon", date = tomorrow, lines = mapOf(salmon to 500.0))
        show()

        val row = state.thaw.single()
        assertEquals("400 g", row.amount)
        assertNull(row.moveAmount)
        assertNull(row.moveUnit)
    }

    @Test
    fun `two meals needing one freezer item share a row with the amounts added up`() = runWithState {
        val salmon = k.ingredient(12, "Salmon")
        k.stock(3, salmon, 1000.0, Location.FREEZER, useBy = today.plusDays(60))
        k.meal(1, recipeId = 1, name = "Salmon salad", date = tomorrow, mealType = MealType.LUNCH, lines = mapOf(salmon to 200.0))
        k.meal(2, recipeId = 2, name = "Teriyaki salmon", date = tomorrow, lines = mapOf(salmon to 300.0))
        show()

        val row = state.thaw.single()
        assertEquals("500 g", row.amount)
        assertEquals(500.0, row.moveAmount!!, 1e-9)
        assertEquals(listOf(DigestThawMeal(MealType.LUNCH, "Salmon salad"), DigestThawMeal(MealType.DINNER, "Teriyaki salmon")), row.forMeals)
    }

    @Test
    fun `counted thaw items move as a plain count and their amount names the item`() = runWithState {
        val eggs = k.ingredient(13, "Egg", baseUnit = BaseUnit.EACH, eachUnitName = "egg")
        k.stock(3, eggs, 6.0, Location.FREEZER, useBy = today.plusDays(60))
        k.meal(1, recipeId = 1, name = "Omelette", date = tomorrow, lines = mapOf(eggs to 2.0))
        show()

        val row = state.thaw.single()
        assertEquals("2 eggs", row.amount)
        assertNull(row.moveUnit)
        assertEquals(2.0, row.moveAmount!!, 1e-9)
        assertTrue(row.amountNamesItem)
    }

    @Test
    fun `frozen leftovers tomorrow's leftovers slot needs move as portions`() = runWithState {
        k.meal(5, recipeId = 5, name = "Chili", cooked = true)
        k.item(InventoryItem(id = 8, kind = InventoryKind.LEFTOVER, mealId = 5, name = "Chili", location = Location.FREEZER, amount = 4.0, useBy = today.plusDays(60), addedAt = k.now))
        k.meal(5, recipeId = 5, name = "Chili", date = tomorrow, mealType = MealType.LUNCH, kind = SlotKind.LEFTOVERS)
        show()

        val row = state.thaw.single()
        assertEquals("2", row.portions)
        assertNull(row.amount)
        assertTrue(row.isLeftover)
        assertEquals(2.0, row.moveAmount!!, 1e-9)
        assertNull(row.moveUnit)
    }

    /** Tomorrow's salmon with its teriyaki marinade, whose only made-ahead batch (item 30) is frozen. */
    private fun frozenMarinadeState() = marinadeDigestKitchen().let { base ->
        val batch = InventoryItem(
            id = 30, kind = InventoryKind.PREPARED, recipeId = 8, name = "Teriyaki marinade",
            location = Location.FREEZER, level = Level.FULL, useBy = today.plusDays(60), addedAt = base.snapshot.now,
        )
        val snapshot = base.snapshot.copy(inventory = base.snapshot.inventory + batch)
        base.copy(snapshot = snapshot, simulation = PlanSimulator.simulate(snapshot))
    }

    @Test
    fun `a frozen made-ahead marinade is a whole-item thaw row with its badge`() = runWithState {
        kitchenState.state.value = frozenMarinadeState()

        val row = state.thaw.single()
        assertEquals(30L, row.itemId)
        assertEquals("Teriyaki marinade", row.name)
        assertNull(row.amount)
        assertNull(row.portions)
        assertNull(row.moveAmount)
        assertTrue(row.isPrepared)
        assertFalse(row.isLeftover)
        assertEquals(listOf(DigestThawMeal(MealType.DINNER, "Salmon")), row.forMeals)
    }

    @Test
    fun `Thawed on a made-ahead batch moves all of it`() = runWithState {
        kitchenState.state.value = frozenMarinadeState()
        inventory.onMove = { moved(30) }

        viewModel.onThawed(30)

        assertEquals(Move(30, Location.FRIDGE, null, null, null), inventory.moves.single())
        assertEquals(AdjustAction.Moved(null, Location.FRIDGE, today.plusDays(2)), done().action)
    }

    @Test
    fun `the screen follows the kitchen as it changes`() = runWithState {
        useSoonAndThawKitchen()
        show()
        assertEquals(1, state.thaw.size)

        k.snapshot = k.snapshot.copy(inventory = k.snapshot.inventory.filterNot { it.id == 3L })
        show()

        assertTrue(state.thaw.isEmpty())
    }

    // ---- Move to freezer ---------------------------------------------------------------------------

    @Test
    fun `Move to freezer moves all of it and offers the move for undo`() = runWithState {
        useSoonAndThawKitchen()
        show()
        inventory.onMove = { moved(1, today.plusDays(90)) }

        viewModel.onFreeze(1)

        assertEquals(listOf(Move(1, Location.FREEZER, null, null, null)), inventory.moves)
        assertEquals(AdjustDone(AdjustAction.Moved(null, Location.FREEZER, today.plusDays(90)), "Spinach", lowOnStock = false, ACTION_ID), done())
        // Hidden until the kitchen state catches up, so it can't be moved twice.
        assertEquals(listOf("Peas"), state.useSoon.map { it.name })
    }

    @Test
    fun `an item already in the freezer isn't moved there`() = runWithState {
        useSoonAndThawKitchen()
        show()

        viewModel.onFreeze(2)

        assertTrue(inventory.moves.isEmpty())
    }

    @Test
    fun `thawed raw meat isn't offered the freezer, other thawed items show a note`() = runWithState {
        useSoonAndThawKitchen()
        show()
        inventory.refreeze.value = mapOf(1L to Refreeze.NOT_ADVISED)

        val spinach = state.useSoon.single { it.itemId == 1L }
        assertEquals(Refreeze.NOT_ADVISED, spinach.refreeze)
        assertFalse(spinach.canFreeze)
        viewModel.onFreeze(1)
        assertTrue(inventory.moves.isEmpty())

        inventory.refreeze.value = mapOf(1L to Refreeze.THAWED_EARLIER)
        assertEquals(Refreeze.THAWED_EARLIER, state.useSoon.single { it.itemId == 1L }.refreeze)
        assertTrue(state.useSoon.single { it.itemId == 1L }.canFreeze)
    }

    @Test
    fun `with no freezer shelf life it asks for a use-by, then moves with it`() = runWithState {
        useSoonAndThawKitchen()
        show()
        inventory.onMove = { if (it.useBy == null) MoveResult.NeedsUseBy(Location.FREEZER) else moved(1, it.useBy) }

        viewModel.onFreeze(1)
        assertEquals(DigestUseByRequest(1, Location.FREEZER, today), state.useByPicker)

        viewModel.onUseByPicked(today.plusDays(30))

        assertNull(state.useByPicker)
        assertEquals(Move(1, Location.FREEZER, null, null, today.plusDays(30)), inventory.moves.last())
        assertEquals(AdjustAction.Moved(null, Location.FREEZER, today.plusDays(30)), done().action)
    }

    @Test
    fun `dismissing the picker moves nothing`() = runWithState {
        useSoonAndThawKitchen()
        show()
        inventory.onMove = { MoveResult.NeedsUseBy(Location.FREEZER) }

        viewModel.onFreeze(1)
        viewModel.onUseByDismiss()

        assertNull(state.useByPicker)
        assertEquals(1, inventory.moves.size)
    }

    // ---- Thawed ------------------------------------------------------------------------------------

    @Test
    fun `Thawed moves what the meal needs to the fridge and offers it for undo`() = runWithState {
        useSoonAndThawKitchen()
        show()
        inventory.onMove = { moved(20, today.plusDays(2)) }

        viewModel.onThawed(3)

        assertEquals(listOf(Move(3, Location.FRIDGE, 500.0, "g", null)), inventory.moves)
        assertEquals(AdjustDone(AdjustAction.Moved("500 g", Location.FRIDGE, today.plusDays(2)), "Salmon", lowOnStock = false, ACTION_ID), done())
        assertTrue(state.thaw.isEmpty())
    }

    @Test
    fun `Thawed on a whole item moves all of it`() = runWithState {
        val salmon = k.ingredient(12, "Salmon")
        k.stock(3, salmon, 400.0, Location.FREEZER, useBy = today.plusDays(60))
        k.meal(1, recipeId = 1, name = "Teriyaki salmon", date = tomorrow, lines = mapOf(salmon to 500.0))
        show()
        inventory.onMove = { moved(3) }

        viewModel.onThawed(3)

        assertEquals(Move(3, Location.FRIDGE, null, null, null), inventory.moves.single())
        assertEquals(AdjustAction.Moved(null, Location.FRIDGE, today.plusDays(2)), done().action)
    }

    @Test
    fun `Thawed on leftovers moves the portions needed`() = runWithState {
        k.meal(5, recipeId = 5, name = "Chili", cooked = true)
        k.item(InventoryItem(id = 8, kind = InventoryKind.LEFTOVER, mealId = 5, name = "Chili", location = Location.FREEZER, amount = 4.0, useBy = today.plusDays(60), addedAt = k.now))
        k.meal(5, recipeId = 5, name = "Chili", date = tomorrow, mealType = MealType.LUNCH, kind = SlotKind.LEFTOVERS)
        show()
        inventory.onMove = { moved(21) }

        viewModel.onThawed(8)

        assertEquals(Move(8, Location.FRIDGE, 2.0, null, null), inventory.moves.single())
        assertEquals(AdjustAction.Moved("2", Location.FRIDGE, today.plusDays(2), portions = 2.0), done().action)
    }

    @Test
    fun `Thawed with no fridge shelf life asks for a use-by`() = runWithState {
        useSoonAndThawKitchen()
        show()
        inventory.onMove = { if (it.useBy == null) MoveResult.NeedsUseBy(Location.FRIDGE) else moved(20, it.useBy) }

        viewModel.onThawed(3)
        assertEquals(DigestUseByRequest(3, Location.FRIDGE, today), state.useByPicker)
        viewModel.onUseByPicked(today.plusDays(2))

        assertEquals(Move(3, Location.FRIDGE, 500.0, "g", today.plusDays(2)), inventory.moves.last())
    }

    // ---- Problems ----------------------------------------------------------------------------------

    @Test
    fun `an item deleted meanwhile says so`() = runWithState {
        useSoonAndThawKitchen()
        show()
        inventory.onMove = { MoveResult.ItemNotFound }

        viewModel.onThawed(3)

        assertEquals(DigestMessage.ItemGone, messages.last())
    }

    @Test
    fun `a failed save says so and frees the actions`() = runWithState {
        useSoonAndThawKitchen()
        show()
        inventory.onMove = { throw SQLiteException("disk") }

        viewModel.onFreeze(1)

        assertEquals(DigestMessage.SaveFailed, messages.last())
        assertFalse(state.busy)
        assertEquals(listOf("Peas", "Spinach"), state.useSoon.map { it.name })
    }

    // ---- Undo --------------------------------------------------------------------------------------

    @Test
    fun `undo undoes the move and stops offering it`() = runWithState {
        useSoonAndThawKitchen()
        show()
        inventory.onMove = { moved(1) }
        viewModel.onFreeze(1)
        viewModel.onUndoable(UndoableAction("Moved spinach to the freezer", ACTION_ID))
        assertEquals(ACTION_ID, viewModel.undoAction?.actionId)

        viewModel.onUndo(ACTION_ID)

        assertEquals(listOf(ACTION_ID), inventory.undos)
        assertNull(viewModel.undoAction)
        // Shown again straight away: the undo puts it back.
        assertEquals(listOf("Peas", "Spinach"), state.useSoon.map { it.name })
    }

    @Test
    fun `an undo that can't be done says why`() = runWithState {
        inventory.onUndo = { UndoResult.Superseded }

        viewModel.onUndo(ACTION_ID)

        assertEquals(DigestMessage.UndoFailed(UndoProblem.SUPERSEDED), messages.last())
    }

    @Test
    fun `the offered undo survives a restart`() {
        savedState[DigestViewModel.KEY_UNDO_MESSAGE] = "Moved spinach to the freezer"
        savedState[DigestViewModel.KEY_UNDO_ACTION_ID] = ACTION_ID

        assertEquals(UndoableAction("Moved spinach to the freezer", ACTION_ID), viewModel.undoAction)
    }
}
