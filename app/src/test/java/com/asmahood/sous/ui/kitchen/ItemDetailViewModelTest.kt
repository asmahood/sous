package com.asmahood.sous.ui.kitchen

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import com.asmahood.sous.data.inventory.InventoryItemDetail
import com.asmahood.sous.data.inventory.MarkOpenedResult
import com.asmahood.sous.data.inventory.SetUseByResult
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.testing.MainDispatcherRule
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
    private val settings = FakeSettingsRepository()
    private val savedState = SavedStateHandle(mapOf("itemId" to ITEM_ID))
    private val viewModel by lazy {
        ItemDetailViewModel(savedState, inventory, settings, Clock.fixed(now, ZoneOffset.UTC))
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

    private companion object {
        const val ITEM_ID = 7L
        const val NEW_ID = 8L
    }
}
