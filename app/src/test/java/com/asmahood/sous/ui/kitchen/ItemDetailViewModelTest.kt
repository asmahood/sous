package com.asmahood.sous.ui.kitchen

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.InventoryItemDetail
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.inventory.MarkOpenedResult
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
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.kitchen.FakeInventoryRepository.Adjust
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric for SavedStateHandle.toRoute and SQLiteException.
@RunWith(RobolectricTestRunner::class)
class ItemDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val now = Instant.parse("2026-12-07T18:00:00Z")
    private val today = LocalDate.of(2026, 12, 7)
    private val inventory = FakeInventoryRepository()
    private val catalog = FakeCatalogRepository()
    private val settings = FakeSettingsRepository()
    private val savedState = SavedStateHandle(mapOf("itemId" to ITEM_ID))
    private val viewModel by lazy {
        ItemDetailViewModel(savedState, inventory, catalog, settings, Clock.fixed(now, ZoneOffset.UTC))
    }
    private val messages = mutableListOf<ItemDetailMessage>()

    private fun runWithState(block: suspend CoroutineScope.() -> Unit) = runTest {
        val collector = launch(mainDispatcherRule.dispatcher) { viewModel.uiState.collect {} }
        val messageCollector = launch(mainDispatcherRule.dispatcher) { viewModel.messages.collect { messages += it } }
        block()
        collector.cancel()
        messageCollector.cancel()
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
    ) = InventoryItemDetail(
        InventoryItem(
            id = id,
            kind = InventoryKind.INGREDIENT,
            ingredientId = ingredient?.id,
            location = location,
            amount = amount,
            level = level,
            useBy = useBy,
            useByUserSet = useByUserSet,
            addedAt = now.minusSeconds(3 * 86_400),
            openedAt = if (opened) now else null,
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

    private fun show(detail: InventoryItemDetail?, id: Long = ITEM_ID) {
        check(inventory.item(id).tryEmit(detail))
    }

    @Test
    fun `loading until the item arrives, gone when it doesn't exist`() = runWithState {
        assertEquals(ItemDetailUiState.Loading, viewModel.uiState.value)

        show(null)
        assertEquals(ItemDetailUiState.Gone, viewModel.uiState.value)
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
                quantity = Quantity.Amount("3 can"),
                portions = null,
                addedOn = today.minusDays(3),
                openedOn = null,
                useBy = today.plusDays(1),
                useByDisplay = UseByDisplay(UseByStatus.USE_SOON, UseByLabel.of(today.plusDays(1), today)!!),
                useByUserSet = true,
                openAction = OpenAction.OPEN_ONE,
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
    fun `a leftover shows its portions and can't be opened`() = runWithState {
        show(leftover())

        assertEquals("Chili", loaded.name)
        assertTrue(loaded.isLeftover)
        assertNull(loaded.quantity)
        assertEquals("1½", loaded.portions)
        assertNull(loaded.openAction)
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
    fun `everything but an Out level item and a prepared item can be thrown out`() = runWithState {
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

        val prepared = leftover().let { it.copy(item = it.item.copy(kind = InventoryKind.PREPARED, mealId = null, recipeId = 3, amount = null, level = Level.FULL)) }
        show(prepared)
        assertNull(loadedState.adjust)
        viewModel.onThrowOut()
        assertNull(loadedState.throwOut)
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

        val restored = ItemDetailViewModel(SavedStateHandle(savedState.keys().associateWith { savedState.get<Any?>(it) }), inventory, catalog, settings, Clock.fixed(now, ZoneOffset.UTC))
        val collector = launch(mainDispatcherRule.dispatcher) { restored.uiState.collect {} }
        show(item(ingredient = salsa, amount = 100.0))
        assertEquals(
            ThrowOutDialog(false, "40", "ml", DiscardReason.SPOILED),
            (restored.uiState.value as ItemDetailUiState.Loaded).throwOut,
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

    private companion object {
        const val ITEM_ID = 7L
        const val NEW_ID = 8L
    }
}
