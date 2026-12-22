package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.data.inventory.Refreeze
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.recipes.GroceryAddMessage
import com.asmahood.sous.data.grocery.FakeGroceryAdds
import android.database.sqlite.SQLiteException
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.data.inventory.ItemHistoryEvent
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryEvent
import java.util.Locale
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.InventoryItemDetail
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.inventory.MarkOpenedResult
import com.asmahood.sous.data.inventory.MoveResult
import com.asmahood.sous.data.inventory.SetUseByResult
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository.Adjust
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository.Move
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import com.asmahood.sous.ui.today.FakeKitchenStateRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Robolectric for SavedStateHandle.toRoute and SQLiteException.
@RunWith(SousTestRunner::class)
class ItemDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val now = Instant.parse("2026-12-07T18:00:00Z")
    private val today = LocalDate.of(2026, 12, 7)
    private val fakeInventory = FakeInventoryRepository()
    private val catalog = FakeCatalogRepository()
    private val settings = FakeSettingsRepository()
    private val kitchen = FakeKitchenStateRepository()
    private val fakeGroceryAdds = FakeGroceryAdds()
    private val savedState = SavedStateHandle(mapOf("itemId" to ITEM_ID))
    private val subject by lazy {
        ItemDetailViewModel(savedState, fakeInventory, catalog, settings, Clock.fixed(now, ZoneOffset.UTC), kitchen, fakeGroceryAdds)
    }

    /**
     * The ViewModel, once the work queued so far has run. Its actions read its own state, so each
     * call and each read sees what the last one did, as it would on the main thread.
     */
    private val viewModel get() = settle().let { subject }

    /** The fakes, likewise: what they recorded, and their answers set, after the work queued so far. */
    private val inventory get() = settle().let { fakeInventory }
    private val groceryAdds get() = settle().let { fakeGroceryAdds }

    private val received = mutableListOf<ItemDetailMessage>()

    /** The messages so far, once the work queued so far has run. */
    private val messages: List<ItemDetailMessage> get() = settle().let { received }

    /** The value once the work queued so far has run. */
    private val <T> StateFlow<T>.settled: T get() = settle().let { value }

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

    private val loaded get() = (viewModel.uiState.value as ItemDetailUiState.Loaded).item

    /** Canned tomatoes: counted in cans, 5 days once opened, then kept in the fridge. */
    private val cans = Ingredient(
        id = 1,
        name = "Canned tomatoes",
        categoryId = 1,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.EACH,
        eachUnitName = "can",
        usualLocation = Location.PANTRY,
        pantryDays = 730,
        openedDays = 5,
        openedLocation = Location.FRIDGE,
        shelfLifeSource = ShelfLifeSource.FOODKEEPER,
    )

    private val salsa = cans.copy(id = 2, name = "Salsa", baseUnit = BaseUnit.MILLILITRE, eachUnitName = null, openedDays = 14)
    private val chicken = cans.copy(id = 3, name = "Chicken thigh", baseUnit = BaseUnit.GRAM, eachUnitName = null, openedDays = null, openedLocation = null)
    private val soySauce = cans.copy(id = 4, name = "Soy sauce", trackingMode = TrackingMode.LEVEL, baseUnit = BaseUnit.MILLILITRE, eachUnitName = null, openedDays = 30)
    private val vinegar = soySauce.copy(id = 5, name = "Vinegar", neverExpires = true)

    private fun item(
        id: Long = ITEM_ID,
        ingredient: Ingredient? = cans,
        amount: Double? = 3.0,
        level: Level? = null,
        location: Location = Location.PANTRY,
        useBy: LocalDate? = today.plusDays(700),
        useByUserSet: Boolean = false,
        opened: Boolean = false,
        frozenAt: Instant? = null,
        kind: InventoryKind = InventoryKind.INGREDIENT,
        name: String? = null,
    ) = InventoryItemDetail(
        InventoryItem(
            id = id,
            kind = kind,
            ingredientId = ingredient?.id,
            name = name,
            location = location,
            amount = amount,
            level = level,
            useBy = useBy,
            useByUserSet = useByUserSet,
            addedAt = now.minusSeconds(3 * 86_400),
            openedAt = if (opened) now else null,
            frozenAt = frozenAt,
        ),
        ingredient,
    )

    private fun leftover() = InventoryItemDetail(
        InventoryItem(
            id = ITEM_ID,
            kind = InventoryKind.LEFTOVER,
            mealId = 9,
            name = "Chili",
            location = Location.FRIDGE,
            amount = 1.5,
            useBy = today.plusDays(1),
            addedAt = now,
        ),
        ingredient = null,
    )

    /** A marinade made ahead, in the fridge at [level]; [type] null once its recipe is deleted. */
    private fun prepared(level: Level = Level.FULL, type: RecipeType? = RecipeType.MARINADE) = InventoryItemDetail(
        InventoryItem(
            id = ITEM_ID,
            kind = InventoryKind.PREPARED,
            recipeId = 7,
            name = "Garlic herb marinade",
            location = Location.FRIDGE,
            level = level,
            useBy = today.plusDays(2),
            addedAt = now,
        ),
        ingredient = null,
        preparedType = type,
    )

    /** Emits [detail] as item [id] and lets the screen take it in. */
    private fun show(detail: InventoryItemDetail?, id: Long = ITEM_ID) {
        settle()
        check(fakeInventory.item(id).tryEmit(detail))
        settle()
    }

    /** Runs the work queued so far: what Unconfined Main used to run on the spot. */
    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    @Test
    fun `loading until the item arrives, gone when it doesn't exist`() = runWithState {
        assertEquals(ItemDetailUiState.Loading, viewModel.uiState.value)

        show(null)
        assertEquals(ItemDetailUiState.Gone, viewModel.uiState.value)
    }

    @Test
    fun `an item held for planned meals lists each meal in cooking order with its amount`() = runWithState {
        show(item(ingredient = chicken, amount = 800.0))
        assertTrue(loaded.reserved.isEmpty())

        kitchen.state.value = reservationState(
            now,
            listOf(
                reservation(ITEM_ID, mealId = 2, date = today.plusDays(1), amount = 300.0, ingredientId = chicken.id),
                reservation(ITEM_ID, mealId = 5, date = today.plusDays(3), amount = 450.0, ingredientId = chicken.id),
                reservation(ITEM_ID + 1, mealId = 5, date = today.plusDays(3), amount = 100.0, ingredientId = chicken.id),
            ),
            ingredients = listOf(chicken),
            mealNames = mapOf(5L to "Tray bake"),
        )

        val reserved = loaded.reserved
        assertEquals(listOf("300 g", "450 g"), reserved.map { it.amount })
        assertEquals(listOf(2L, 5L), reserved.map { it.meal.mealId })
        assertEquals(listOf(1L, 3L), reserved.map { it.meal.daysAway })
        assertEquals(listOf(null, "Tray bake"), reserved.map { it.meal.name })
    }

    @Test
    fun `an exact batch shows its amount, dates and use-by`() = runWithState {
        show(item(useBy = today.plusDays(1), useByUserSet = true))

        assertEquals(
            ItemDetailView(
                itemId = ITEM_ID,
                name = "Canned tomatoes",
                isLeftover = false,
                location = Location.PANTRY,
                quantity = Quantity.Amount("3 cans"),
                portions = null,
                addedOn = today.minusDays(3),
                openedOn = null,
                useBy = today.plusDays(1),
                useByDisplay = UseByDisplay(UseByStatus.USE_SOON, UseByLabel.of(today.plusDays(1), today)!!),
                useByUserSet = true,
                openAction = OpenAction.OPEN_ONE,
                ingredientId = cans.id,
            ),
            loaded,
        )
    }

    @Test
    fun `a level item shows its level, and Out has no use-by status`() = runWithState {
        show(item(ingredient = soySauce, amount = null, level = Level.OUT))

        assertEquals(Quantity.AtLevel(Level.OUT), loaded.quantity)
        assertEquals(today.plusDays(700), loaded.useBy)
        assertNull(loaded.useByDisplay)
    }

    @Test
    fun `a keep-stocked ingredient below its minimum says so with the minimum, and clears when back above`() = runWithState {
        val kept = chicken.copy(keepStockedMin = 500.0)
        show(item(ingredient = kept, amount = 200.0).copy(lowOnStock = true))
        assertEquals("500 g", loaded.lowOnStockMin)

        show(item(ingredient = kept, amount = 600.0).copy(lowOnStock = false))
        assertNull(loaded.lowOnStockMin)
    }

    @Test
    fun `the minimum of a counted ingredient reads in its unit`() = runWithState {
        show(item(ingredient = cans.copy(keepStockedMin = 6.0), amount = 2.0).copy(lowOnStock = true))

        assertEquals("6 cans", loaded.lowOnStockMin)
    }

    @Test
    fun `an ingredient that isn't low has no running-low line`() = runWithState {
        show(item(ingredient = cans.copy(keepStockedMin = 2.0), amount = 3.0))

        assertNull(loaded.lowOnStockMin)
    }

    @Test
    fun `a leftover shows its portions and can't be opened`() = runWithState {
        show(leftover())

        assertEquals("Chili", loaded.name)
        assertTrue(loaded.isLeftover)
        assertNull(loaded.quantity)
        assertEquals("1½", loaded.portions)
        assertNull(loaded.openAction)
        assertNull(loaded.ingredientId)
    }

    @Test
    fun `a snack's servings show as a leftover in servings, not made ahead, and are eaten one at a time (#368)`() = runWithState {
        show(
            InventoryItemDetail(
                InventoryItem(
                    id = ITEM_ID,
                    kind = InventoryKind.PREPARED,
                    recipeId = 7,
                    name = "Protein balls",
                    location = Location.FRIDGE,
                    amount = 11.0,
                    useBy = today.plusDays(4),
                    addedAt = now,
                ),
                ingredient = null,
                preparedType = RecipeType.SNACK,
            ),
        )

        assertTrue(loaded.isLeftover)
        assertFalse(loaded.isPrepared)
        assertNull(loaded.quantity)
        assertEquals("11", loaded.portions)
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = false, actionId = "eat-1") }
        viewModel.onEatPortion()
        assertEquals(listOf(Adjust.EatPortions(ITEM_ID, 1.0)), inventory.adjusts)
    }

    @Test
    fun `a rub or marinade made ahead is still made ahead`() = runWithState {
        show(prepared())

        assertTrue(loaded.isPrepared)
        assertFalse(loaded.isLeftover)
    }

    @Test
    fun `opening one is offered for a counted batch of more than one, otherwise the whole item`() = runWithState {
        show(item(amount = 3.0))
        assertEquals(OpenAction.OPEN_ONE, loaded.openAction)

        show(item(amount = 1.0))
        assertEquals(OpenAction.OPEN_WHOLE, loaded.openAction)

        show(item(ingredient = salsa, amount = 400.0))
        assertEquals(OpenAction.OPEN_WHOLE, loaded.openAction)

        show(item(ingredient = soySauce, amount = null, level = Level.FULL))
        assertEquals(OpenAction.OPEN_WHOLE, loaded.openAction)
    }

    @Test
    fun `opening isn't offered when it wouldn't change the item`() = runWithState {
        show(item(ingredient = chicken, amount = 500.0))
        assertNull("no after-opening shelf life", loaded.openAction)

        show(item(ingredient = vinegar, amount = null, level = Level.FULL, useBy = null))
        assertNull("never expires", loaded.openAction)

        show(item(opened = true))
        assertNull("already opened", loaded.openAction)
        assertEquals(today, loaded.openedOn)
    }

    @Test
    fun `open one opens 1 and follows the split-off batch`() = runWithState {
        show(item(amount = 3.0))
        inventory.onMarkOpened = { _, _ -> MarkOpenedResult.Opened(NEW_ID, today.plusDays(5), Location.FRIDGE, FakeInventoryRepository.ACTION_ID) }

        viewModel.onMarkOpened()

        assertEquals(listOf(ITEM_ID to 1.0), inventory.opens)
        assertEquals(listOf(ItemDetailMessage.Opened(today.plusDays(5), Location.FRIDGE)), messages)
        // Still showing the old item until the new one emits.
        show(item(id = NEW_ID, amount = 1.0, location = Location.FRIDGE, useBy = today.plusDays(5), opened = true), id = NEW_ID)
        assertEquals(NEW_ID, loaded.itemId)
        assertEquals(Location.FRIDGE, loaded.location)
        assertNull(loaded.openAction)
    }

    @Test
    fun `mark opened opens the whole item`() = runWithState {
        show(item(ingredient = salsa, amount = 400.0, location = Location.FRIDGE))
        inventory.onMarkOpened = { id, _ -> MarkOpenedResult.Opened(id, today.plusDays(14), movedTo = null, FakeInventoryRepository.ACTION_ID) }

        viewModel.onMarkOpened()

        assertEquals(listOf(ITEM_ID to null), inventory.opens)
        assertEquals(listOf(ItemDetailMessage.Opened(today.plusDays(14), movedTo = null)), messages)
    }

    @Test
    fun `mark opened does nothing when opening isn't offered`() = runWithState {
        show(item(ingredient = chicken, amount = 500.0))

        viewModel.onMarkOpened()

        assertEquals(emptyList<Pair<Long, Double?>>(), inventory.opens)
    }

    @Test
    fun `setting the use-by saves it for the item, past dates included`() = runWithState {
        show(item())

        viewModel.onSetUseBy(today.minusDays(2))

        assertEquals(listOf(ITEM_ID to today.minusDays(2)), inventory.useBys)
        assertTrue(messages.isEmpty())
    }

    @Test
    fun `a write to an item that's gone says so`() = runWithState {
        show(item())
        inventory.onSetUseBy = { _, _ -> SetUseByResult.ItemNotFound }
        inventory.onMarkOpened = { _, _ -> MarkOpenedResult.ItemNotFound }

        viewModel.onSetUseBy(today)
        viewModel.onMarkOpened()

        assertEquals(listOf(ItemDetailMessage.ItemGone, ItemDetailMessage.ItemGone), messages)
    }

    @Test
    fun `a failed save says so and the screen isn't left busy`() = runWithState {
        show(item())
        inventory.onSetUseBy = { _, _ -> throw SQLiteException("disk full") }

        viewModel.onSetUseBy(today)

        assertEquals(listOf<ItemDetailMessage>(ItemDetailMessage.SaveFailed), messages)
        assertFalse((viewModel.uiState.value as ItemDetailUiState.Loaded).busy)
    }

    @Test
    fun `the opened item survives a restart`() = runWithState {
        show(item(amount = 3.0))
        inventory.onMarkOpened = { _, _ -> MarkOpenedResult.Opened(NEW_ID, today.plusDays(5), Location.FRIDGE, FakeInventoryRepository.ACTION_ID) }
        viewModel.onMarkOpened()
        settle()

        assertEquals(NEW_ID, savedState.get<Long>(ItemDetailViewModel.KEY_ITEM_ID))
    }

    // ---- Adjust ----------------------------------------------------------------------------------

    private val loadedState get() = viewModel.uiState.value as ItemDetailUiState.Loaded

    private val dairy = Category(1, "Dairy", 1, TrackingMode.EXACT, BaseUnit.MILLILITRE, Location.FRIDGE)

    private fun withUnits(ingredient: Ingredient, vararg units: IngredientUnit) {
        catalog.details.value += ingredient.id to IngredientDetail(ingredient, dairy, emptyList(), units.toList())
    }

    @Test
    fun `an exact batch offers its convertible units, base unit first, with its own units`() = runWithState {
        withUnits(salsa, IngredientUnit(1, salsa.id, "jar", 250.0))
        show(item(ingredient = salsa, amount = 500.0))

        val options = loadedState.adjust as AdjustOptions.Exact
        assertEquals(500.0, options.amount, 0.0)
        assertEquals("ml", options.baseUnitName)
        assertEquals("ml", options.units.first())
        assertTrue("l" in options.units && "cup" in options.units && "jar" in options.units)
        assertFalse("g" in options.units)
    }

    @Test
    fun `a level item offers its level, a leftover its portions`() = runWithState {
        show(item(ingredient = soySauce, amount = null, level = Level.LOW))
        assertEquals(AdjustOptions.AtLevel(Level.LOW), loadedState.adjust)

        show(leftover())
        assertEquals(AdjustOptions.Leftover(1.5), loadedState.adjust)
    }

    @Test
    fun `edit amount opens prefilled in the base unit and saves the amount and unit entered`() = runWithState {
        show(item(ingredient = salsa, amount = 750.0))
        viewModel.onEditAmount()
        assertEquals(AmountDialog(AmountDialogKind.EDIT_AMOUNT, "750", "ml"), loadedState.dialog)

        viewModel.onDialogAmountChange("0,5")
        viewModel.onDialogUnitChange("l")
        viewModel.onDialogConfirm()

        assertEquals(listOf(Adjust.SetAmount(ITEM_ID, 0.5, "l")), inventory.adjusts)
        assertNull(loadedState.dialog)
        assertEquals(
            AdjustDone(AdjustAction.SetAmount("500 ml"), "Salsa", lowOnStock = false, actionId = FakeInventoryRepository.ACTION_ID),
            loadedState.undo,
        )
    }

    @Test
    fun `edit amount takes 0, used some doesn't`() = runWithState {
        show(item(ingredient = salsa, amount = 750.0))
        viewModel.onEditAmount()
        viewModel.onDialogAmountChange("0")
        assertTrue(loadedState.dialog!!.canConfirm)

        viewModel.onDialogDismiss()
        viewModel.onUseSome()
        viewModel.onDialogAmountChange("0")
        assertFalse(loadedState.dialog!!.canConfirm)
        viewModel.onDialogConfirm()
        assertTrue(inventory.adjusts.isEmpty())
    }

    @Test
    fun `used some takes the amount off and offers its undo, saying when it's running low`() = runWithState {
        show(item(ingredient = salsa, amount = 750.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = true, actionId = "use-1") }
        viewModel.onUseSome()
        assertEquals(AmountDialog(AmountDialogKind.USE_SOME, "", "ml"), loadedState.dialog)

        viewModel.onDialogAmountChange("200")
        viewModel.onDialogConfirm()

        assertEquals(listOf(Adjust.UseSome(ITEM_ID, 200.0, "ml")), inventory.adjusts)
        assertEquals(AdjustDone(AdjustAction.UsedSome("200 ml"), "Salsa", lowOnStock = true, actionId = "use-1"), loadedState.undo)
    }

    @Test
    fun `used some in the item's own count unit says so, so the message names it once`() = runWithState {
        val carrot = cans.copy(id = 6, name = "Carrot", eachUnitName = "carrot")
        show(item(ingredient = carrot, amount = 6.0))
        viewModel.onUseSome()
        viewModel.onDialogAmountChange("2")
        viewModel.onDialogConfirm()

        assertEquals(AdjustAction.UsedSome("2 carrot", namesItem = true), loadedState.undo?.action)

        show(item(amount = 3.0))
        viewModel.onUseSome()
        viewModel.onDialogAmountChange("1")
        viewModel.onDialogConfirm()
        assertEquals(AdjustAction.UsedSome("1 can", namesItem = false), loadedState.undo?.action)
    }

    @Test
    fun `using all removes the item and hands its undo back instead of offering it here`() = runWithState {
        show(item(ingredient = salsa, amount = 750.0))
        viewModel.onUseAll()

        assertEquals(listOf(Adjust.UseAll(ITEM_ID)), inventory.adjusts)
        assertNull(loadedState.undo)
        assertEquals(
            listOf(ItemDetailMessage.Removed(AdjustDone(AdjustAction.UsedAll, "Salsa", false, FakeInventoryRepository.ACTION_ID))),
            messages,
        )
    }

    @Test
    fun `used some that empties the batch also hands its undo back`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = true, lowOnStock = false, actionId = "use-2") }
        viewModel.onUseSome()
        viewModel.onDialogAmountChange("100")
        viewModel.onDialogConfirm()

        assertEquals(listOf(ItemDetailMessage.Removed(AdjustDone(AdjustAction.UsedSome("100 ml"), "Salsa", false, "use-2"))), messages)
        assertNull(loadedState.dialog)
    }

    @Test
    fun `a level is set in one tap, and tapping the current level does nothing`() = runWithState {
        show(item(ingredient = soySauce, amount = null, level = Level.FULL))
        viewModel.onSetLevel(Level.FULL)
        assertTrue(inventory.adjusts.isEmpty())

        viewModel.onSetLevel(Level.LOW)
        assertEquals(listOf(Adjust.SetLevel(ITEM_ID, Level.LOW)), inventory.adjusts)
        assertEquals(AdjustDone(AdjustAction.SetLevel(Level.LOW), "Soy sauce", false, FakeInventoryRepository.ACTION_ID), loadedState.undo)
    }

    @Test
    fun `exact actions do nothing on a level item and the level does nothing on an exact one`() = runWithState {
        show(item(ingredient = soySauce, amount = null, level = Level.FULL))
        viewModel.onUseAll()
        viewModel.onUseSome()
        viewModel.onEditAmount()
        assertNull(loadedState.dialog)

        show(item(ingredient = salsa, amount = 100.0))
        viewModel.onSetLevel(Level.OUT)
        assertTrue(inventory.adjusts.isEmpty())
    }

    @Test
    fun `nothing changed offers no undo`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = false, actionId = null) }
        viewModel.onEditAmount()
        viewModel.onDialogConfirm()

        assertNull(loadedState.undo)
        assertNull(loadedState.dialog)
        assertTrue(messages.isEmpty())
    }

    @Test
    fun `a unit that no longer converts keeps the dialog open with the unit in error`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        inventory.onAdjust = { AdjustResult.NeedsConversion("cup", BaseUnit.MILLILITRE) }
        viewModel.onUseSome()
        viewModel.onDialogAmountChange("1")
        viewModel.onDialogUnitChange("cup")
        viewModel.onDialogConfirm()

        assertEquals(AmountDialog(AmountDialogKind.USE_SOME, "1", "cup", conversionFailed = true, unconvertibleUnit = "cup"), loadedState.dialog)
        assertNull(loadedState.undo)

        viewModel.onDialogUnitChange("ml")
        assertFalse(loadedState.dialog!!.conversionFailed)
    }

    @Test
    fun `an adjust to an item that's gone closes the dialog and says so`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        inventory.onAdjust = { AdjustResult.ItemNotFound }
        viewModel.onUseSome()
        viewModel.onDialogAmountChange("1")
        viewModel.onDialogConfirm()

        assertNull(loadedState.dialog)
        assertEquals(listOf(ItemDetailMessage.ItemGone), messages)
    }

    @Test
    fun `a failed adjust says so and keeps the dialog`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        inventory.onAdjust = { throw SQLiteException("disk full") }
        viewModel.onUseSome()
        viewModel.onDialogAmountChange("1")
        viewModel.onDialogConfirm()

        assertEquals("1", loadedState.dialog?.amount)
        assertFalse(loadedState.busy)
        assertEquals(listOf(ItemDetailMessage.SaveFailed), messages)
    }

    @Test
    fun `the open dialog survives a restart`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        viewModel.onUseSome()
        viewModel.onDialogAmountChange("40")

        assertEquals(AmountDialogKind.USE_SOME.name, savedState.get<String>(ItemDetailViewModel.KEY_DIALOG_KIND))
        assertEquals("40", savedState.get<String>(ItemDetailViewModel.KEY_DIALOG_AMOUNT))
    }

    // ---- Throw out --------------------------------------------------------------------------------

    @Test
    fun `everything but an Out level item can be thrown out`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        assertTrue(loadedState.adjust!!.canThrowOut)
        show(item(ingredient = soySauce, amount = null, level = Level.LOW))
        assertTrue(loadedState.adjust!!.canThrowOut)
        show(leftover())
        assertTrue(loadedState.adjust!!.canThrowOut)

        show(item(ingredient = soySauce, amount = null, level = Level.OUT))
        assertFalse(loadedState.adjust!!.canThrowOut)
        viewModel.onThrowOut()
        assertNull(loadedState.throwOut)

        show(prepared())
        assertTrue(loadedState.adjust!!.canThrowOut)
    }

    @Test
    fun `throw out opens for all of it with Expired picked only when past its use-by`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0, useBy = today.minusDays(1)))
        viewModel.onThrowOut()
        assertEquals(ThrowOutDialog(whole = true, amount = "", unit = "ml", reason = DiscardReason.EXPIRED), loadedState.throwOut)
        viewModel.onThrowOutDismiss()

        // The use-by is the last good day.
        show(item(ingredient = salsa, amount = 100.0, useBy = today))
        viewModel.onThrowOut()
        assertEquals(ThrowOutDialog(whole = true, amount = "", unit = "ml", reason = null), loadedState.throwOut)
        assertFalse(loadedState.throwOut!!.canConfirm)
        viewModel.onThrowOutDismiss()

        show(item(ingredient = vinegar, amount = null, level = Level.FULL, useBy = null))
        viewModel.onThrowOut()
        assertNull(loadedState.throwOut!!.reason)
    }

    @Test
    fun `throw out needs a reason, and some needs an amount`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        viewModel.onThrowOut()
        viewModel.onThrowOutConfirm()
        assertTrue(inventory.adjusts.isEmpty())

        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)
        assertTrue(loadedState.throwOut!!.canConfirm)
        viewModel.onThrowOutWholeChange(false)
        assertFalse(loadedState.throwOut!!.canConfirm)
        viewModel.onThrowOutAmountChange("0")
        assertFalse(loadedState.throwOut!!.canConfirm)
        viewModel.onThrowOutConfirm()
        assertTrue(inventory.adjusts.isEmpty())
        viewModel.onThrowOutAmountChange("2,5")
        assertTrue(loadedState.throwOut!!.canConfirm)
    }

    @Test
    fun `throwing out all removes the item and hands its undo back`() = runWithState {
        show(item(ingredient = chicken, amount = 500.0))
        viewModel.onThrowOut()
        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)
        viewModel.onThrowOutConfirm()

        assertEquals(listOf(Adjust.ThrowOut(ITEM_ID, DiscardReason.SPOILED, null, null)), inventory.adjusts)
        assertNull(loadedState.throwOut)
        assertNull(loadedState.undo)
        assertEquals(
            listOf(
                ItemDetailMessage.Removed(
                    AdjustDone(AdjustAction.ThrewOut(null, DiscardReason.SPOILED), "Chicken thigh", false, FakeInventoryRepository.ACTION_ID),
                ),
            ),
            messages,
        )
    }

    @Test
    fun `throwing out some sends the amount and unit and offers its undo here`() = runWithState {
        show(item(ingredient = chicken, amount = 500.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = true, actionId = "toss-1") }
        viewModel.onThrowOut()
        viewModel.onThrowOutWholeChange(false)
        viewModel.onThrowOutAmountChange("0.2")
        viewModel.onThrowOutUnitChange("kg")
        viewModel.onThrowOutReasonChange(DiscardReason.OTHER)
        viewModel.onThrowOutConfirm()

        assertEquals(listOf(Adjust.ThrowOut(ITEM_ID, DiscardReason.OTHER, 0.2, "kg")), inventory.adjusts)
        assertNull(loadedState.throwOut)
        assertEquals(AdjustDone(AdjustAction.ThrewOut("200 g", DiscardReason.OTHER), "Chicken thigh", true, "toss-1"), loadedState.undo)
    }

    @Test
    fun `throwing out some in the item's own count unit names it once`() = runWithState {
        val carrot = cans.copy(id = 6, name = "Carrot", eachUnitName = "carrot")
        show(item(ingredient = carrot, amount = 6.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = false, actionId = "toss-2") }
        viewModel.onThrowOut()
        viewModel.onThrowOutWholeChange(false)
        viewModel.onThrowOutAmountChange("2")
        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)
        viewModel.onThrowOutConfirm()

        assertEquals(AdjustAction.ThrewOut("2 carrot", DiscardReason.SPOILED, namesItem = true), loadedState.undo?.action)
    }

    @Test
    fun `throwing out some that empties the batch hands its undo back`() = runWithState {
        show(item(ingredient = chicken, amount = 200.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = true, lowOnStock = false, actionId = "toss-3") }
        viewModel.onThrowOut()
        viewModel.onThrowOutWholeChange(false)
        viewModel.onThrowOutAmountChange("250")
        viewModel.onThrowOutReasonChange(DiscardReason.EXPIRED)
        viewModel.onThrowOutConfirm()

        assertEquals(
            listOf(ItemDetailMessage.Removed(AdjustDone(AdjustAction.ThrewOut("250 g", DiscardReason.EXPIRED), "Chicken thigh", false, "toss-3"))),
            messages,
        )
    }

    @Test
    fun `a level item is thrown out whole and stays, offering its undo here`() = runWithState {
        show(item(ingredient = soySauce, amount = null, level = Level.LOW))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = false, actionId = "toss-4") }
        viewModel.onThrowOut()
        // Ignored for a level item: it is always thrown out whole.
        viewModel.onThrowOutWholeChange(false)
        viewModel.onThrowOutAmountChange("5")
        viewModel.onThrowOutReasonChange(DiscardReason.EXPIRED)
        viewModel.onThrowOutConfirm()

        assertEquals(listOf(Adjust.ThrowOut(ITEM_ID, DiscardReason.EXPIRED, null, null)), inventory.adjusts)
        assertEquals(AdjustDone(AdjustAction.ThrewOut(null, DiscardReason.EXPIRED, level = true), "Soy sauce", false, "toss-4"), loadedState.undo)
    }

    @Test
    fun `a leftover is thrown out in portions, without a unit`() = runWithState {
        show(leftover())
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = false, actionId = "toss-5") }
        viewModel.onThrowOut()
        assertNull(loadedState.throwOut!!.unit)
        viewModel.onThrowOutWholeChange(false)
        viewModel.onThrowOutAmountChange("1")
        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)
        viewModel.onThrowOutConfirm()

        assertEquals(listOf(Adjust.ThrowOut(ITEM_ID, DiscardReason.SPOILED, 1.0, null)), inventory.adjusts)
        assertEquals(AdjustDone(AdjustAction.ThrewOut("1", DiscardReason.SPOILED, portions = 1.0), "Chili", false, "toss-5"), loadedState.undo)
    }

    @Test
    fun `throwing out all of a leftover removes it`() = runWithState {
        show(leftover())
        viewModel.onThrowOut()
        viewModel.onThrowOutReasonChange(DiscardReason.OTHER)
        viewModel.onThrowOutConfirm()

        assertEquals(listOf(Adjust.ThrowOut(ITEM_ID, DiscardReason.OTHER, null, null)), inventory.adjusts)
        assertEquals(
            listOf(ItemDetailMessage.Removed(AdjustDone(AdjustAction.ThrewOut(null, DiscardReason.OTHER), "Chili", false, FakeInventoryRepository.ACTION_ID))),
            messages,
        )
    }

    // ---- Eat (#43 AC2) ------------------------------------------------------------------------------

    private fun leftoverWith(portions: Double) = leftover().let { it.copy(item = it.item.copy(amount = portions)) }

    @Test
    fun `eat a portion eats one and offers its undo here`() = runWithState {
        show(leftoverWith(3.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = false, actionId = "eat-1") }
        viewModel.onEatPortion()

        assertEquals(listOf(Adjust.EatPortions(ITEM_ID, 1.0)), inventory.adjusts)
        assertEquals(AdjustDone(AdjustAction.Ate("1", 1.0), "Chili", false, "eat-1"), loadedState.undo)
        assertTrue(messages.isEmpty())
    }

    @Test
    fun `eating the last portion removes the leftover and hands its undo back`() = runWithState {
        show(leftoverWith(1.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = true, lowOnStock = false, actionId = "eat-2") }
        viewModel.onEatPortion()

        assertEquals(listOf(ItemDetailMessage.Removed(AdjustDone(AdjustAction.Ate("1", 1.0), "Chili", false, "eat-2"))), messages)
        assertNull(loadedState.undo)
    }

    @Test
    fun `eat a portion with only half a portion left eats the half`() = runWithState {
        show(leftoverWith(0.5))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = true, lowOnStock = false, actionId = "eat-5") }
        viewModel.onEatPortion()

        assertEquals(listOf(Adjust.EatPortions(ITEM_ID, 0.5)), inventory.adjusts)
        assertEquals(listOf(ItemDetailMessage.Removed(AdjustDone(AdjustAction.Ate("½", 0.5), "Chili", false, "eat-5"))), messages)
    }

    @Test
    fun `an ingredient item isn't eaten`() = runWithState {
        show(item())
        viewModel.onEatPortion()
        viewModel.onEatSeveral()

        assertTrue(inventory.adjusts.isEmpty())
        assertNull(loadedState.eat)
    }

    @Test
    fun `eat several is offered for more than one portion`() = runWithState {
        show(leftoverWith(1.5))
        assertTrue((loadedState.adjust as AdjustOptions.Leftover).canEatSeveral)

        show(leftoverWith(1.0))
        assertFalse((loadedState.adjust as AdjustOptions.Leftover).canEatSeveral)
    }

    @Test
    fun `eat several opens at one portion and steps by halves up to what's left`() = runWithState {
        show(leftoverWith(2.0))
        viewModel.onEatSeveral()
        assertEquals(EatDialog(1.0, 2.0), loadedState.eat)

        viewModel.onEatIncrease()
        viewModel.onEatIncrease()
        assertEquals(2.0, loadedState.eat!!.portions, 0.0)
        assertFalse(loadedState.eat!!.canIncrease)
        viewModel.onEatIncrease()
        assertEquals(2.0, loadedState.eat!!.portions, 0.0)

        repeat(4) { viewModel.onEatDecrease() }
        assertEquals(0.5, loadedState.eat!!.portions, 0.0)
        assertFalse(loadedState.eat!!.canDecrease)
    }

    @Test
    fun `an odd remainder can be eaten whole and steps back onto the halves`() {
        val dialog = EatDialog.opening(1.75)
        assertEquals(1.0, dialog.portions, 0.0)
        assertEquals(1.5, dialog.increased().portions, 0.0)
        assertEquals(1.75, dialog.increased().increased().portions, 0.0)
        assertEquals(1.5, dialog.increased().increased().decreased().portions, 0.0)
        // Under one portion left: it opens at all of it, which is also the least.
        val little = EatDialog.opening(0.25)
        assertEquals(0.25, little.portions, 0.0)
        assertFalse(little.canDecrease)
        assertFalse(little.canIncrease)
    }

    @Test
    fun `eat several eats the portions picked and closes`() = runWithState {
        show(leftoverWith(3.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = false, actionId = "eat-3") }
        viewModel.onEatSeveral()
        viewModel.onEatIncrease()
        viewModel.onEatConfirm()

        assertEquals(listOf(Adjust.EatPortions(ITEM_ID, 1.5)), inventory.adjusts)
        assertNull(loadedState.eat)
        assertEquals(AdjustDone(AdjustAction.Ate("1½", 1.5), "Chili", false, "eat-3"), loadedState.undo)
    }

    @Test
    fun `eat several is clamped to what's left when the leftover changes underneath`() = runWithState {
        show(leftoverWith(3.0))
        viewModel.onEatSeveral()
        viewModel.onEatIncrease()
        viewModel.onEatIncrease()
        show(leftoverWith(1.5))

        assertEquals(EatDialog(1.5, 1.5), loadedState.eat)
    }

    @Test
    fun `eating a leftover that's gone closes the dialog and says so`() = runWithState {
        show(leftoverWith(3.0))
        inventory.onAdjust = { AdjustResult.ItemNotFound }
        viewModel.onEatSeveral()
        viewModel.onEatConfirm()

        assertNull(loadedState.eat)
        assertEquals(listOf(ItemDetailMessage.ItemGone), messages)
    }

    @Test
    fun `a failed eat says so and leaves the dialog open`() = runWithState {
        show(leftoverWith(3.0))
        inventory.onAdjust = { throw SQLiteException("disk full") }
        viewModel.onEatSeveral()
        viewModel.onEatConfirm()

        assertEquals(listOf(ItemDetailMessage.SaveFailed), messages)
        assertEquals(EatDialog(1.0, 3.0), loadedState.eat)
        assertFalse(loadedState.busy)
    }

    @Test
    fun `the open eat dialog survives a restart`() = runWithState {
        show(leftoverWith(3.0))
        viewModel.onEatSeveral()
        viewModel.onEatIncrease()

        val restored = ItemDetailViewModel(SavedStateHandle(savedState.keys().associateWith { savedState.get<Any?>(it) }), inventory, catalog, settings, Clock.fixed(now, ZoneOffset.UTC), kitchen, groceryAdds)
        val collector = launch { restored.uiState.collect {} }
        show(leftoverWith(3.0))
        assertEquals(EatDialog(1.5, 3.0), (restored.uiState.settled as ItemDetailUiState.Loaded).eat)
        collector.cancel()
    }

    @Test
    fun `undoing an eat undoes its action`() = runWithState {
        show(leftoverWith(3.0))
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = false, actionId = "eat-4") }
        viewModel.onEatPortion()
        viewModel.onUndo("eat-4")

        assertEquals(listOf("eat-4"), inventory.undos)
        assertNull(loadedState.undo)
    }

    @Test
    fun `a throw-out unit that no longer converts keeps the dialog open with the unit in error`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        inventory.onAdjust = { AdjustResult.NeedsConversion("cup", BaseUnit.MILLILITRE) }
        viewModel.onThrowOut()
        viewModel.onThrowOutWholeChange(false)
        viewModel.onThrowOutAmountChange("1")
        viewModel.onThrowOutUnitChange("cup")
        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)
        viewModel.onThrowOutConfirm()

        assertEquals(
            ThrowOutDialog(false, "1", "cup", DiscardReason.SPOILED, conversionFailed = true, unconvertibleUnit = "cup"),
            loadedState.throwOut,
        )
        assertNull(loadedState.undo)

        viewModel.onThrowOutUnitChange("ml")
        assertFalse(loadedState.throwOut!!.conversionFailed)
    }

    @Test
    fun `throwing out an item that's gone closes the dialog and says so`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        inventory.onAdjust = { AdjustResult.ItemNotFound }
        viewModel.onThrowOut()
        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)
        viewModel.onThrowOutConfirm()

        assertNull(loadedState.throwOut)
        assertEquals(listOf(ItemDetailMessage.ItemGone), messages)
    }

    @Test
    fun `the open throw-out dialog survives a restart`() = runWithState {
        show(item(ingredient = salsa, amount = 100.0))
        viewModel.onThrowOut()
        viewModel.onThrowOutWholeChange(false)
        viewModel.onThrowOutAmountChange("40")
        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)

        val restored = ItemDetailViewModel(SavedStateHandle(savedState.keys().associateWith { savedState.get<Any?>(it) }), inventory, catalog, settings, Clock.fixed(now, ZoneOffset.UTC), kitchen, groceryAdds)
        val collector = launch { restored.uiState.collect {} }
        show(item(ingredient = salsa, amount = 100.0))
        assertEquals(
            ThrowOutDialog(false, "40", "ml", DiscardReason.SPOILED),
            (restored.uiState.settled as ItemDetailUiState.Loaded).throwOut,
        )
        collector.cancel()
    }

    // ---- Move (#23) ------------------------------------------------------------------------------

    /** Chicken: fridge 2 days, freezer 270, not kept in the pantry. */
    private val freezable = chicken.copy(usualLocation = Location.FRIDGE, pantryDays = null, fridgeDays = 2, freezerDays = 270)

    @Test
    fun `everything but an Out level item can be moved`() = runWithState {
        show(item())
        assertTrue(loadedState.adjust!!.canMove)
        show(item(ingredient = soySauce, amount = null, level = Level.LOW))
        assertTrue(loadedState.adjust!!.canMove)
        show(leftover())
        assertTrue(loadedState.adjust!!.canMove)

        show(item(ingredient = soySauce, amount = null, level = Level.OUT))
        assertFalse(loadedState.adjust!!.canMove)
        viewModel.onMove()
        assertNull(loadedState.move)

        show(prepared())
        assertTrue(loadedState.adjust!!.canMove)
    }

    @Test
    fun `move opens for all of it with no location, and its own location can't be picked`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        viewModel.onMove()
        assertEquals(MoveDialog(to = null, whole = true, amount = "", unit = "g"), loadedState.move)
        assertFalse(loadedState.move!!.canConfirm)

        viewModel.onMoveLocationChange(Location.FRIDGE)
        assertNull(loadedState.move!!.to)
        viewModel.onMoveLocationChange(Location.FREEZER)
        assertTrue(loadedState.move!!.canConfirm)

        viewModel.onMoveDismiss()
        assertNull(loadedState.move)
        assertTrue(inventory.moves.isEmpty())
    }

    @Test
    fun `moving all of it follows the moved item and offers its undo`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        inventory.onMove = { MoveResult.Moved(ITEM_ID, today.plusDays(270), wasPastUseBy = false, actionId = "move-1") }
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveConfirm()

        assertEquals(listOf(Move(ITEM_ID, Location.FREEZER, null, null, null)), inventory.moves)
        assertNull(loadedState.move)
        assertEquals(
            AdjustDone(AdjustAction.Moved(null, Location.FREEZER, today.plusDays(270)), "Chicken thigh", false, "move-1", restoreItemId = ITEM_ID),
            loadedState.undo,
        )

        show(item(ingredient = freezable, amount = 500.0, location = Location.FREEZER, useBy = today.plusDays(270), frozenAt = now))
        assertEquals(Location.FREEZER, loaded.location)
        assertEquals(today.plusDays(270), loaded.useBy)
        assertEquals(today, loaded.frozenOn)
    }

    @Test
    fun `moving some sends the amount and unit and follows the new batch`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        inventory.onMove = { MoveResult.Moved(NEW_ID, today.plusDays(270), wasPastUseBy = false, actionId = "move-2") }
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveWholeChange(false)
        assertFalse(loadedState.move!!.canConfirm)
        viewModel.onMoveAmountChange("0.25")
        viewModel.onMoveUnitChange("kg")
        viewModel.onMoveConfirm()

        assertEquals(listOf(Move(ITEM_ID, Location.FREEZER, 0.25, "kg", null)), inventory.moves)
        assertEquals(
            AdjustDone(AdjustAction.Moved("250 g", Location.FREEZER, today.plusDays(270)), "Chicken thigh", false, "move-2", restoreItemId = ITEM_ID),
            loadedState.undo,
        )
        // Still the old item until the new batch emits.
        show(item(id = NEW_ID, ingredient = freezable, amount = 250.0, location = Location.FREEZER, useBy = today.plusDays(270), frozenAt = now), id = NEW_ID)
        assertEquals(NEW_ID, loaded.itemId)
        assertEquals(today, loaded.frozenOn)
    }

    @Test
    fun `undoing a move goes back to the item it started from`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        inventory.onMove = { MoveResult.Moved(NEW_ID, today.plusDays(270), wasPastUseBy = false, actionId = "move-3") }
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveWholeChange(false)
        viewModel.onMoveAmountChange("250")
        viewModel.onMoveConfirm()
        show(item(id = NEW_ID, ingredient = freezable, amount = 250.0, location = Location.FREEZER, frozenAt = now), id = NEW_ID)
        assertEquals(NEW_ID, loaded.itemId)

        viewModel.onUndo("move-3")
        // The split-off batch is deleted by the undo; the screen shows the original again.
        show(null, id = NEW_ID)
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))

        assertEquals(listOf("move-3"), inventory.undos)
        assertEquals(ITEM_ID, loaded.itemId)
        assertEquals(500.0, (loadedState.adjust as AdjustOptions.Exact).amount, 0.0)
        assertNull(loadedState.undo)
    }

    @Test
    fun `an undo that fails stays on the moved item and says why`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        inventory.onMove = { MoveResult.Moved(NEW_ID, today.plusDays(270), wasPastUseBy = false, actionId = "move-4") }
        inventory.onUndo = { UndoResult.Superseded }
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveConfirm()
        show(item(id = NEW_ID, ingredient = freezable, amount = 500.0, location = Location.FREEZER, frozenAt = now), id = NEW_ID)

        viewModel.onUndo("move-4")

        assertEquals(NEW_ID, loaded.itemId)
        assertEquals(listOf(ItemDetailMessage.UndoFailed(UndoProblem.SUPERSEDED)), messages)
    }

    @Test
    fun `a level item moves whole, and following it lands on the one it merged into`() = runWithState {
        val soySauce = soySauce.copy(fridgeDays = 180)
        show(item(ingredient = soySauce, amount = null, level = Level.LOW))
        inventory.onMove = { MoveResult.Moved(NEW_ID, today.plusDays(700), wasPastUseBy = false, actionId = "move-5") }
        viewModel.onMove()
        assertNull(loadedState.move!!.unit)
        viewModel.onMoveLocationChange(Location.FRIDGE)
        // A level item has no "some".
        viewModel.onMoveWholeChange(false)
        assertTrue(loadedState.move!!.whole)
        viewModel.onMoveConfirm()

        assertEquals(listOf(Move(ITEM_ID, Location.FRIDGE, null, null, null)), inventory.moves)
        show(item(id = NEW_ID, ingredient = soySauce, amount = null, level = Level.LOW, location = Location.FRIDGE), id = NEW_ID)
        assertEquals(NEW_ID, loaded.itemId)
    }

    @Test
    fun `a leftover moves in portions, without a unit`() = runWithState {
        show(leftover())
        inventory.onMove = { MoveResult.Moved(NEW_ID, today.plusDays(90), wasPastUseBy = false, actionId = "move-6") }
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveWholeChange(false)
        viewModel.onMoveAmountChange("1")
        viewModel.onMoveConfirm()

        assertEquals(listOf(Move(ITEM_ID, Location.FREEZER, 1.0, null, null)), inventory.moves)
        assertEquals(AdjustAction.Moved("1", Location.FREEZER, today.plusDays(90), portions = 1.0), loadedState.undo!!.action)
    }

    @Test
    fun `a location with no shelf life asks for a use-by, today onwards, or another location`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.PANTRY)
        assertTrue(loadedState.move!!.needsUseBy)
        assertFalse(loadedState.move!!.canConfirm)

        viewModel.onMoveLocationChange(Location.FREEZER)
        assertFalse(loadedState.move!!.needsUseBy)

        viewModel.onMoveLocationChange(Location.PANTRY)
        viewModel.onMoveUseByChange(today.plusDays(1))
        assertTrue(loadedState.move!!.canConfirm)
        viewModel.onMoveConfirm()

        assertEquals(listOf(Move(ITEM_ID, Location.PANTRY, null, null, today.plusDays(1))), inventory.moves)
    }

    @Test
    fun `a leftover needs a use-by in the pantry only`() = runWithState {
        show(leftover())
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        assertFalse(loadedState.move!!.needsUseBy)
        viewModel.onMoveLocationChange(Location.PANTRY)
        assertTrue(loadedState.move!!.needsUseBy)
    }

    @Test
    fun `a use-by entered for a location that doesn't need one isn't sent`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.PANTRY)
        viewModel.onMoveUseByChange(today.plusDays(1))
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveConfirm()

        assertEquals(listOf(Move(ITEM_ID, Location.FREEZER, null, null, null)), inventory.moves)
    }

    @Test
    fun `when the repository needs a use-by after all, the dialog asks for one`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        inventory.onMove = { MoveResult.NeedsUseBy(it.to) }
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveConfirm()

        assertTrue(loadedState.move!!.needsUseBy)
        assertFalse(loadedState.move!!.canConfirm)
        assertNull(loadedState.undo)

        inventory.onMove = { MoveResult.Moved(ITEM_ID, it.useBy, wasPastUseBy = false, actionId = "move-7") }
        viewModel.onMoveUseByChange(today.plusDays(30))
        viewModel.onMoveConfirm()
        assertEquals(Move(ITEM_ID, Location.FREEZER, null, null, today.plusDays(30)), inventory.moves.last())
        assertNull(loadedState.move)
    }

    @Test
    fun `moving into the freezer past its use-by warns first, and cancel saves nothing`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.minusDays(1)))
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveConfirm()

        assertTrue(loadedState.move!!.freezerWarning)
        assertTrue(inventory.moves.isEmpty())

        viewModel.onMoveWarningCancel()
        assertEquals(MoveDialog(to = Location.FREEZER, unit = "g"), loadedState.move)
        assertTrue(inventory.moves.isEmpty())
    }

    @Test
    fun `continuing past the freezer warning moves it`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.minusDays(1)))
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveConfirm()
        viewModel.onMoveWarningContinue()

        assertEquals(listOf(Move(ITEM_ID, Location.FREEZER, null, null, null)), inventory.moves)
        assertNull(loadedState.move)
    }

    @Test
    fun `no warning for the fridge, or for the freezer on its use-by day`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.PANTRY, useBy = today.minusDays(1)))
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FRIDGE)
        viewModel.onMoveConfirm()
        assertEquals(1, inventory.moves.size)

        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today))
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveConfirm()
        assertEquals(2, inventory.moves.size)
    }

    @Test
    fun `a move unit that no longer converts keeps the dialog open with the unit in error`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        inventory.onMove = { MoveResult.NeedsConversion("cup", BaseUnit.GRAM) }
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveWholeChange(false)
        viewModel.onMoveAmountChange("1")
        viewModel.onMoveUnitChange("cup")
        viewModel.onMoveConfirm()

        assertTrue(loadedState.move!!.conversionFailed)
        assertEquals("cup", loadedState.move!!.unconvertibleUnit)
        viewModel.onMoveUnitChange("g")
        assertFalse(loadedState.move!!.conversionFailed)
    }

    @Test
    fun `moving an item that's gone closes the dialog and says so`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.plusDays(2)))
        inventory.onMove = { MoveResult.ItemNotFound }
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        viewModel.onMoveConfirm()

        assertNull(loadedState.move)
        assertEquals(listOf(ItemDetailMessage.ItemGone), messages)
    }

    @Test
    fun `the frozen date shows only while it is in the freezer`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FREEZER, frozenAt = now.minusSeconds(86_400)))
        assertEquals(today.minusDays(1), loaded.frozenOn)
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE))
        assertNull(loaded.frozenOn)
    }

    @Test
    fun `thawed raw meat can't be moved back to the freezer`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE).copy(thawedAt = now.minusSeconds(86_400), refreeze = Refreeze.NOT_ADVISED))

        assertEquals(today.minusDays(1), loaded.thawedOn)
        assertEquals(listOf(Location.PANTRY), loaded.moveTargets)
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        assertNull(loadedState.move?.to)
    }

    @Test
    fun `other thawed items can go back to the freezer`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE).copy(thawedAt = now, refreeze = Refreeze.THAWED_EARLIER))

        assertEquals(today, loaded.thawedOn)
        assertEquals(listOf(Location.PANTRY, Location.FREEZER), loaded.moveTargets)
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.FREEZER)
        assertEquals(Location.FREEZER, loadedState.move?.to)
    }

    @Test
    fun `never thawed has no thawed date`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE))
        assertNull(loaded.thawedOn)
        assertEquals(listOf(Location.PANTRY, Location.FREEZER), loaded.moveTargets)
    }

    @Test
    fun `the open move dialog survives a restart`() = runWithState {
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.minusDays(1)))
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.PANTRY)
        viewModel.onMoveWholeChange(false)
        viewModel.onMoveAmountChange("200")
        viewModel.onMoveUseByChange(today.plusDays(3))

        val restored = ItemDetailViewModel(SavedStateHandle(savedState.keys().associateWith { savedState.get<Any?>(it) }), inventory, catalog, settings, Clock.fixed(now, ZoneOffset.UTC), kitchen, groceryAdds)
        val collector = launch { restored.uiState.collect {} }
        show(item(ingredient = freezable, amount = 500.0, location = Location.FRIDGE, useBy = today.minusDays(1)))
        assertEquals(
            MoveDialog(Location.PANTRY, whole = false, amount = "200", unit = "g", useBy = today.plusDays(3), needsUseBy = true),
            (restored.uiState.settled as ItemDetailUiState.Loaded).move,
        )
        collector.cancel()
    }

    // ---- Undo ------------------------------------------------------------------------------------

    @Test
    fun `undo undoes the action and stops offering it`() = runWithState {
        show(item(ingredient = soySauce, amount = null, level = Level.FULL))
        viewModel.onSetLevel(Level.OUT)
        viewModel.onUndo(FakeInventoryRepository.ACTION_ID)

        assertEquals(listOf(FakeInventoryRepository.ACTION_ID), inventory.undos)
        assertNull(loadedState.undo)
        assertTrue(messages.isEmpty())
    }

    @Test
    fun `undo that can't be done says why`() = runWithState {
        show(item(ingredient = soySauce, amount = null, level = Level.FULL))
        inventory.onUndo = { UndoResult.Superseded }
        viewModel.onUndo("a")
        inventory.onUndo = { UndoResult.NotFound }
        viewModel.onUndo("b")
        inventory.onUndo = { throw SQLiteException("disk full") }
        viewModel.onUndo("c")

        assertEquals(
            listOf(
                ItemDetailMessage.UndoFailed(UndoProblem.SUPERSEDED),
                ItemDetailMessage.UndoFailed(UndoProblem.ALREADY_UNDONE),
                ItemDetailMessage.UndoFailed(UndoProblem.SAVE_FAILED),
            ),
            messages,
        )
    }

    @Test
    fun `the undo goes once its snackbar has`() = runWithState {
        show(item(ingredient = soySauce, amount = null, level = Level.FULL))
        viewModel.onSetLevel(Level.LOW)
        viewModel.onUndoDismissed()
        assertNull(loadedState.undo)
    }

    // History

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources
    private var nextEventId = 1L

    private fun snapshot(
        ingredient: Ingredient? = chicken,
        amount: Double? = 500.0,
        level: Level? = null,
        location: Location = Location.FRIDGE,
        useBy: LocalDate? = today.plusDays(2),
        id: Long = ITEM_ID,
    ) = InventoryItem(
        id = id,
        kind = if (ingredient == null) InventoryKind.LEFTOVER else InventoryKind.INGREDIENT,
        ingredientId = ingredient?.id,
        mealId = if (ingredient == null) 9 else null,
        name = if (ingredient == null) "Chili" else null,
        location = location,
        amount = amount,
        level = level,
        useBy = useBy,
        addedAt = now,
    )

    private fun event(
        type: EventType,
        itemId: Long = ITEM_ID,
        delta: Double? = null,
        level: Level? = null,
        from: Location? = null,
        to: Location? = null,
        reason: DiscardReason? = null,
        before: InventoryItem? = null,
        at: Instant = now,
        action: String? = null,
    ): InventoryEvent {
        val id = nextEventId++
        return InventoryEvent(
            id = id,
            occurredAt = at,
            type = type,
            inventoryItemId = itemId,
            amountDelta = delta,
            levelAfter = level,
            locationFrom = from,
            locationTo = to,
            discardReason = reason,
            itemSnapshot = before,
            actionId = action ?: "action-$id",
        )
    }

    private fun history(vararg events: ItemHistoryEvent, itemId: Long = ITEM_ID) {
        inventory.history(itemId).value = events.toList()
    }

    private fun own(event: InventoryEvent, related: List<InventoryEvent> = emptyList(), inherited: Boolean = false) =
        ItemHistoryEvent(event, related, inherited)

    private val historyLines get() = loadedState.history.map { it.kind.text(resources, Locale.ENGLISH) }

    @Test
    fun `an exact batch's history says what each change did, newest first`() = runWithState {
        show(item(ingredient = chicken, amount = 250.0, location = Location.FREEZER, useBy = today.plusDays(5)))
        history(
            own(event(EventType.ADD, delta = 500.0, to = Location.FRIDGE)),
            own(event(EventType.USE, delta = -100.0, before = snapshot(amount = 500.0))),
            own(event(EventType.ADJUST, delta = -100.0, before = snapshot(amount = 400.0))),
            own(event(EventType.ADJUST, before = snapshot(amount = 300.0, useBy = today.plusDays(2)))),
            own(event(EventType.DISCARD, delta = -50.0, reason = DiscardReason.SPOILED, before = snapshot(amount = 300.0, useBy = today.plusDays(5)))),
            own(event(EventType.MOVE, from = Location.FRIDGE, to = Location.FREEZER, before = snapshot(amount = 250.0, useBy = today.plusDays(5)))),
        )

        assertEquals(
            listOf(
                "Moved from the fridge to the freezer",
                "Thrown out 50 g · Spoiled",
                "Use-by set to 12 Dec",
                "Amount set to 300 g",
                "Used 100 g",
                "Added 500 g to the fridge",
            ),
            historyLines,
        )
        assertEquals(List(6) { today }, loadedState.history.map { it.date })
        assertTrue(loadedState.history.none { it.inherited })
    }

    @Test
    fun `using or throwing out the rest reads as all of it`() = runWithState {
        show(item(ingredient = chicken, amount = 100.0))
        history(
            own(event(EventType.USE, delta = -100.0, before = snapshot(amount = 100.0))),
            own(event(EventType.DISCARD, delta = -100.0, reason = DiscardReason.EXPIRED, before = snapshot(amount = 100.0))),
        )

        assertEquals(listOf("Thrown out · Expired", "Used all"), historyLines)
        assertEquals(listOf(HistoryKind.ThrewOut(null, DiscardReason.EXPIRED), HistoryKind.UsedAll), loadedState.history.map { it.kind })
    }

    @Test
    fun `a level item's history has levels, restocks, opening and merges`() = runWithState {
        show(item(ingredient = soySauce, amount = null, level = Level.OUT, location = Location.FRIDGE))
        val full = snapshot(ingredient = soySauce, amount = null, level = Level.FULL, location = Location.FRIDGE)
        history(
            own(event(EventType.ADD, level = Level.FULL, to = Location.FRIDGE)),
            own(event(EventType.ADD, level = Level.FULL, to = Location.FRIDGE, before = full.copy(level = Level.LOW))),
            own(event(EventType.ADJUST, level = Level.LOW, before = full)),
            own(
                event(EventType.ADJUST, level = Level.LOW, before = full.copy(level = Level.LOW), action = "merge"),
                related = listOf(
                    event(EventType.OPEN, itemId = NEW_ID, from = Location.PANTRY, to = Location.FRIDGE, before = full.copy(id = NEW_ID), action = "merge"),
                ),
            ),
            own(event(EventType.OPEN, before = full.copy(location = Location.PANTRY), from = Location.PANTRY, to = Location.FRIDGE)),
            own(event(EventType.OPEN, before = full)),
            own(event(EventType.DISCARD, level = Level.OUT, reason = DiscardReason.OTHER, before = full.copy(level = Level.LOW))),
        )

        assertEquals(
            listOf(
                "Thrown out · Other",
                "Opened",
                "Opened and moved to the fridge",
                "Opened and moved in from the pantry",
                "Set to Low",
                "Restocked · Full",
                "Added at Full to the fridge",
            ),
            historyLines,
        )
    }

    @Test
    fun `a batch split off another reads as the split, after the other batch's earlier events`() = runWithState {
        show(item(id = ITEM_ID, ingredient = chicken, amount = 200.0, location = Location.FREEZER))
        val original = snapshot(id = NEW_ID, amount = 400.0)
        history(
            own(event(EventType.ADD, itemId = NEW_ID, delta = 500.0, to = Location.FRIDGE), inherited = true),
            own(event(EventType.USE, itemId = NEW_ID, delta = -100.0, before = original.copy(amount = 500.0)), inherited = true),
            own(
                event(EventType.MOVE, delta = 200.0, from = Location.FRIDGE, to = Location.FREEZER, action = "split"),
                related = listOf(event(EventType.ADJUST, itemId = NEW_ID, delta = -200.0, before = original, action = "split")),
            ),
        )

        assertEquals(listOf("Moved 200 g from the fridge to the freezer", "Used 100 g", "Added 500 g to the fridge"), historyLines)
        assertEquals(listOf(false, true, true), loadedState.history.map { it.inherited })
    }

    @Test
    fun `the batch a part was split off says what went`() = runWithState {
        show(item(amount = 2.0))
        val batch = snapshot(ingredient = cans, amount = 3.0, location = Location.PANTRY)
        history(
            own(
                event(EventType.ADJUST, delta = -1.0, before = batch, action = "open"),
                related = listOf(event(EventType.OPEN, itemId = NEW_ID, delta = 1.0, from = Location.PANTRY, to = Location.FRIDGE, action = "open")),
            ),
            own(
                event(EventType.ADJUST, delta = -1.0, before = batch.copy(amount = 2.0), action = "move"),
                related = listOf(event(EventType.MOVE, itemId = NEW_ID + 1, delta = 1.0, from = Location.PANTRY, to = Location.FRIDGE, action = "move")),
            ),
        )

        assertEquals(listOf("1 can moved to the fridge", "1 can opened and moved to the fridge"), historyLines)
    }

    @Test
    fun `a part opened off a counted batch says so`() = runWithState {
        show(item(amount = 1.0, location = Location.FRIDGE, opened = true))
        history(own(event(EventType.OPEN, delta = 1.0, from = Location.PANTRY, to = Location.FRIDGE)))

        assertEquals(listOf("Opened 1 can from the batch, moved to the fridge"), historyLines)
    }

    @Test
    fun `a leftover's history is in portions`() = runWithState {
        show(leftover())
        val chili = snapshot(ingredient = null, amount = 3.0)
        history(
            own(event(EventType.DISCARD, delta = -1.0, reason = DiscardReason.EXPIRED, before = chili)),
            own(event(EventType.MOVE, delta = 0.5, from = Location.FRIDGE, to = Location.FREEZER)),
            own(event(EventType.EAT, delta = -1.5, before = chili.copy(amount = 2.0))),
        )

        assertEquals(listOf("Ate 1½ portions", "Moved ½ portion from the fridge to the freezer", "Thrown out 1 portion · Expired"), historyLines)
    }

    @Test
    fun `the history is newest first by time, then by the order events were written`() = runWithState {
        show(item(ingredient = chicken, amount = 350.0))
        val earlier = now.minusSeconds(2 * 86_400)
        history(
            own(event(EventType.ADD, delta = 500.0, to = Location.FRIDGE, at = earlier)),
            own(event(EventType.USE, delta = -100.0, before = snapshot(amount = 500.0))),
            own(event(EventType.USE, delta = -50.0, before = snapshot(amount = 400.0))),
        )

        assertEquals(
            listOf(
                HistoryKind.UsedSome(HistoryAmount("50 g")),
                HistoryKind.UsedSome(HistoryAmount("100 g")),
                HistoryKind.Added(HistoryAmount("500 g"), null, Location.FRIDGE),
            ),
            loadedState.history.map { it.kind },
        )
        assertEquals(listOf(today, today, today.minusDays(2)), loadedState.history.map { it.date })
    }

    @Test
    fun `the history follows the item when opening moves the screen to the opened part`() = runWithState {
        show(item(amount = 3.0))
        history(own(event(EventType.ADD, delta = 3.0, to = Location.PANTRY)))
        assertEquals(listOf("Added 3 cans to the pantry"), historyLines)

        inventory.onMarkOpened = { _, _ -> MarkOpenedResult.Opened(NEW_ID, today.plusDays(5), Location.FRIDGE, FakeInventoryRepository.ACTION_ID) }
        show(item(id = NEW_ID, amount = 1.0, location = Location.FRIDGE, opened = true), id = NEW_ID)
        history(own(event(EventType.OPEN, itemId = NEW_ID, delta = 1.0, from = Location.PANTRY, to = Location.FRIDGE)), itemId = NEW_ID)
        viewModel.onMarkOpened()

        assertEquals(listOf("Opened 1 can from the batch, moved to the fridge"), historyLines)
    }

    private companion object {
        const val ITEM_ID = 7L
        const val NEW_ID = 8L
    }

    // ---- Prepared items (#175) ---------------------------------------------------------------------

    @Test
    fun `a prepared item shows its label and level with the level choice`() = runWithState {
        show(prepared(level = Level.LOW))

        assertTrue(loaded.isPrepared)
        assertFalse(loaded.isLeftover)
        assertEquals("Garlic herb marinade", loaded.name)
        assertEquals(Quantity.AtLevel(Level.LOW), loaded.quantity)
        assertNull(loaded.openAction)
        assertNull(loaded.ingredientId)
        assertEquals(AdjustOptions.AtLevel(Level.LOW, prepared = true), loadedState.adjust)
    }

    @Test
    fun `setting a prepared item to Low keeps it, offering undo here`() = runWithState {
        show(prepared())
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = false, lowOnStock = false, actionId = "low-1") }

        viewModel.onSetLevel(Level.LOW)

        assertEquals(listOf(Adjust.SetLevel(ITEM_ID, Level.LOW)), inventory.adjusts)
        assertEquals(AdjustDone(AdjustAction.SetLevel(Level.LOW), "Garlic herb marinade", false, "low-1"), loadedState.undo)
    }

    @Test
    fun `setting a prepared item to Out uses it up, so the screen closes`() = runWithState {
        show(prepared())
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = true, lowOnStock = false, actionId = "out-1") }

        viewModel.onSetLevel(Level.OUT)

        assertEquals(listOf(Adjust.SetLevel(ITEM_ID, Level.OUT)), inventory.adjusts)
        assertEquals(listOf(ItemDetailMessage.Removed(AdjustDone(AdjustAction.UsedAll, "Garlic herb marinade", false, "out-1"))), messages)
    }

    @Test
    fun `a prepared item is thrown out whole and leaves`() = runWithState {
        show(prepared())
        inventory.onAdjust = { AdjustResult.Updated(ITEM_ID, removed = true, lowOnStock = false, actionId = "toss-9") }
        viewModel.onThrowOut()
        viewModel.onThrowOutReasonChange(DiscardReason.SPOILED)
        viewModel.onThrowOutConfirm()

        assertEquals(listOf(Adjust.ThrowOut(ITEM_ID, DiscardReason.SPOILED, null, null)), inventory.adjusts)
        assertEquals(
            listOf(ItemDetailMessage.Removed(AdjustDone(AdjustAction.ThrewOut(null, DiscardReason.SPOILED), "Garlic herb marinade", false, "toss-9"))),
            messages,
        )
    }

    @Test
    fun `a prepared item's move needs a use-by where it has no estimate`() = runWithState {
        show(prepared())
        viewModel.onMove()
        viewModel.onMoveLocationChange(Location.PANTRY)
        assertTrue(loadedState.move!!.needsUseBy)
        assertTrue(loadedState.move!!.whole)
        viewModel.onMoveLocationChange(Location.FREEZER)
        assertFalse(loadedState.move!!.needsUseBy)

        show(prepared(type = null))
        viewModel.onMoveLocationChange(Location.PANTRY)
        assertTrue(loadedState.move!!.needsUseBy)
        viewModel.onMoveLocationChange(Location.FREEZER)
        assertFalse(loadedState.move!!.needsUseBy)
    }

    @Test
    fun `moveNeedsUseBy follows the prepared shelf life`() {
        assertFalse(prepared(type = RecipeType.SPICE_RUB).moveNeedsUseBy(Location.PANTRY, today))
        assertFalse(prepared(type = RecipeType.SPICE_RUB).moveNeedsUseBy(Location.FRIDGE, today))
        assertTrue(prepared(type = RecipeType.MARINADE).moveNeedsUseBy(Location.PANTRY, today))
        assertFalse(prepared(type = RecipeType.MARINADE).moveNeedsUseBy(Location.FRIDGE, today))
        assertTrue(prepared(type = null).moveNeedsUseBy(Location.FRIDGE, today))
        assertFalse(prepared(type = null).moveNeedsUseBy(Location.FREEZER, today))
    }

    // ---- Add to grocery list (#26 AC4) -------------------------------------------------------------

    @Test
    fun `Add to grocery list puts the item's ingredient on the list, offered for undo`() = runWithState {
        show(item())

        viewModel.onAddToList()

        assertEquals(listOf(cans.id), groceryAdds.ingredientAdds)
        val offer = viewModel.groceryAdd.offer!!
        assertEquals(GroceryAddMessage.Added("Canned tomatoes"), offer.message)
        assertTrue(offer.add.changedAnything)

        viewModel.groceryAdd.onUndo(offer.id)
        assertEquals(listOf(offer.add), groceryAdds.undone)
    }

    @Test
    fun `Add to grocery list for an ingredient already on the list just says so`() = runWithState {
        groceryAdds.onList += cans.id
        show(item())

        viewModel.onAddToList()

        val offer = viewModel.groceryAdd.offer!!
        assertEquals(GroceryAddMessage.AlreadyOnList("Canned tomatoes"), offer.message)
        assertFalse(offer.add.changedAnything)
    }

    @Test
    fun `a leftover has no ingredient to add`() = runWithState {
        show(leftover())

        viewModel.onAddToList()

        assertTrue(groceryAdds.ingredientAdds.isEmpty())
        assertNull(viewModel.groceryAdd.offer)
    }

    @Test
    fun `a failed Add to grocery list says so`() = runWithState {
        groceryAdds.failing = true
        show(item())

        viewModel.onAddToList()

        assertEquals(listOf<ItemDetailMessage>(ItemDetailMessage.SaveFailed), messages)
        assertNull(viewModel.groceryAdd.offer)
    }
}
