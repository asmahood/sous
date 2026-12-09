package com.asmahood.sous.ui.kitchen

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ui.cook.ReservedUseView
import com.asmahood.sous.ui.cook.ReservedMealView
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class ItemDetailScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    // A Monday.
    private val today = LocalDate.of(2026, 12, 7)

    private var opens = 0
    private val useBys = mutableListOf<LocalDate>()
    private val calls = mutableListOf<String>()

    private fun show(state: ItemDetailUiState) {
        composeRule.setContent {
            SousTheme {
                ItemDetailScreen(
                    state = state,
                    today = today,
                    onBack = {},
                    onSetUseBy = { useBys += it },
                    onMarkOpened = { opens++ },
                    onOpenRecipesUsing = { calls += "recipes $it" },
                    onAddToList = { calls += "add to list" },
                    adjust = AdjustCallbacks(
                        onEditAmount = { calls += "edit" },
                        onUseSome = { calls += "some" },
                        onUseAll = { calls += "all" },
                        onSetLevel = { calls += "level $it" },
                        onDialogConfirm = { calls += "confirm" },
                        onDialogDismiss = { calls += "dismiss" },
                        onThrowOut = { calls += "throw out" },
                        onThrowOutWholeChange = { calls += "whole $it" },
                        onThrowOutReasonChange = { calls += "reason $it" },
                        onThrowOutConfirm = { calls += "throw out confirm" },
                        onThrowOutDismiss = { calls += "throw out dismiss" },
                        onEatPortion = { calls += "eat" },
                        onEatSeveral = { calls += "eat several" },
                        onEatDecrease = { calls += "fewer" },
                        onEatIncrease = { calls += "more" },
                        onEatConfirm = { calls += "eat confirm" },
                        onEatDismiss = { calls += "eat dismiss" },
                        onMove = { calls += "move" },
                        onMoveLocationChange = { calls += "to $it" },
                        onMoveWholeChange = { calls += "move whole $it" },
                        onMoveConfirm = { calls += "move confirm" },
                        onMoveDismiss = { calls += "move dismiss" },
                        onMoveWarningContinue = { calls += "warning continue" },
                        onMoveWarningCancel = { calls += "warning cancel" },
                    ),
                )
            }
        }
    }

    private fun item(useBy: LocalDate? = today.plusDays(3)) = ItemDetailView(
        itemId = 1,
        name = "Canned tomatoes",
        isLeftover = false,
        location = Location.PANTRY,
        quantity = Quantity.Amount("3 can"),
        portions = null,
        addedOn = LocalDate.of(2026, 12, 4),
        openedOn = null,
        useBy = useBy,
        useByDisplay = useBy?.let { UseByDisplay(UseByStatus.of(it, today, 2), UseByLabel.of(it, today)!!) },
        useByUserSet = false,
        openAction = OpenAction.OPEN_ONE,
        ingredientId = 7,
    )

    @Test
    fun `shows the item's details and its use-by relative to today`() {
        show(ItemDetailUiState.Loaded(item()))

        composeRule.onNodeWithText("Canned tomatoes").assertIsDisplayed()
        composeRule.onNodeWithText("Use by Thu · 3 days").assertIsDisplayed()
        composeRule.onNodeWithText("Thursday, December 10, 2026").assertIsDisplayed()
        composeRule.onNodeWithText("Pantry").assertIsDisplayed()
        composeRule.onNodeWithText("3 can").assertIsDisplayed()
        composeRule.onNodeWithText("Dec 4, 2026").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_set_by_you)).assertDoesNotExist()
    }

    @Test
    fun `an item held for planned meals lists each meal and amount`() {
        val tomorrow = ReservedMealView(mealId = 2, date = today.plusDays(1), daysAway = 1, mealType = MealType.DINNER, name = null)
        val thursday = ReservedMealView(mealId = 5, date = today.plusDays(3), daysAway = 3, mealType = MealType.DINNER, name = "Tray bake")
        show(ItemDetailUiState.Loaded(item().copy(reserved = listOf(ReservedUseView(tomorrow, "1 can"), ReservedUseView(thursday, "2 can")))))

        composeRule.onNodeWithText(context.getString(R.string.item_reserved_title)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 can · tomorrow’s dinner").assertIsDisplayed()
        composeRule.onNodeWithText("2 can · Thursday’s Tray bake").assertIsDisplayed()
    }

    @Test
    fun `an item nothing is reserved from has no reserved section`() {
        show(ItemDetailUiState.Loaded(item()))

        composeRule.onNodeWithText(context.getString(R.string.item_reserved_title)).assertDoesNotExist()
    }

    @Test
    fun `a keep-stocked ingredient below its minimum says it is running low under the amount`() {
        show(
            ItemDetailUiState.Loaded(
                item().copy(quantity = Quantity.Amount("200 g"), lowOnStockMin = "500 g"),
                adjust = AdjustOptions.Exact(200.0, listOf("g"), "g"),
            ),
        )

        composeRule.onNodeWithText("200 g").assertIsDisplayed()
        composeRule.onNodeWithText("Running low · keep at least 500 g").assertIsDisplayed()
    }

    @Test
    fun `no running-low line when the ingredient isn't low`() {
        show(ItemDetailUiState.Loaded(item()))

        composeRule.onNodeWithText("Running low", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a use-by in another year shows the year`() {
        show(ItemDetailUiState.Loaded(item(useBy = LocalDate.of(2027, 12, 2))))

        composeRule.onNodeWithText("Use by 2 Dec 2027 · 360 days").assertIsDisplayed()
    }

    @Test
    fun `open one opens and explains the rest stay unopened`() {
        show(ItemDetailUiState.Loaded(item()))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_open_one_hint)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_open_one)).performScrollTo().performClick()

        assertEquals(1, opens)
    }

    @Test
    fun `the open button is disabled while saving`() {
        show(ItemDetailUiState.Loaded(item().copy(openAction = OpenAction.OPEN_WHOLE), busy = true))
        composeRule.onNodeWithText(context.getString(R.string.item_detail_mark_opened)).assertIsNotEnabled()
    }

    @Test
    fun `an opened level item shows its level, opened date and a user-set use-by`() {
        show(
            ItemDetailUiState.Loaded(
                item().copy(
                    quantity = Quantity.AtLevel(Level.LOW),
                    openedOn = today,
                    useByUserSet = true,
                    openAction = null,
                ),
            ),
        )

        composeRule.onNodeWithText(context.getString(R.string.level_low)).assertIsDisplayed()
        composeRule.onNodeWithText("Dec 7, 2026").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_set_by_you)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_mark_opened)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_open_one)).assertDoesNotExist()
    }

    @Test
    fun `edit use-by opens a date picker that saves the date`() {
        show(ItemDetailUiState.Loaded(item()))

        composeRule.onNodeWithContentDescription(context.getString(R.string.item_detail_edit_use_by)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.action_ok)).performClick()

        assertEquals(listOf(today.plusDays(3)), useBys)
    }

    @Test
    fun `an item with no use-by can have one set`() {
        show(ItemDetailUiState.Loaded(item(useBy = null)))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_no_use_by)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.item_detail_set_use_by)).assertIsDisplayed()
    }

    @Test
    fun `a gone item says so`() {
        show(ItemDetailUiState.Gone)

        composeRule.onNodeWithText(context.getString(R.string.item_detail_gone)).assertIsDisplayed()
    }

    private val exact = AdjustOptions.Exact(3.0, listOf("can"), "can")

    @Test
    fun `an exact batch can have its amount edited, some used or all used`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact))

        composeRule.onNodeWithContentDescription(context.getString(R.string.item_detail_edit_amount)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_used_some)).performScrollTo().performClick()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_used_all)).performScrollTo().performClick()

        assertEquals(listOf("edit", "some", "all"), calls)
    }

    @Test
    fun `the adjust buttons are disabled while saving`() {
        show(ItemDetailUiState.Loaded(item(), busy = true, adjust = exact))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_used_all)).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(context.getString(R.string.item_detail_edit_amount)).assertIsNotEnabled()
    }

    @Test
    fun `a level item is set to Full, Low or Out in one tap`() {
        show(
            ItemDetailUiState.Loaded(
                item().copy(quantity = Quantity.AtLevel(Level.LOW), openAction = null),
                adjust = AdjustOptions.AtLevel(Level.LOW),
            ),
        )

        composeRule.onNodeWithText(context.getString(R.string.level_low)).assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.level_out)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_used_all)).assertDoesNotExist()

        assertEquals(listOf("level OUT"), calls)
    }

    @Test
    fun `an item without adjust options has no adjust actions`() {
        show(ItemDetailUiState.Loaded(item()))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_used_some)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(context.getString(R.string.item_detail_edit_amount)).assertDoesNotExist()
    }

    @Test
    fun `used some asks for an amount and says when its unit doesn't convert`() {
        show(
            ItemDetailUiState.Loaded(
                item(),
                adjust = exact,
                dialog = AmountDialog(AmountDialogKind.USE_SOME, "2", "cup", conversionFailed = true, unconvertibleUnit = "cup"),
            ),
        )

        composeRule.onNodeWithText(context.getString(R.string.item_detail_used_some_amount)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.add_item_unit_unconvertible, "cup", "can")).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_use)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.action_cancel)).performClick()

        assertEquals(listOf("confirm", "dismiss"), calls)
    }

    @Test
    fun `edit amount can't be saved without a valid amount`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact, dialog = AmountDialog(AmountDialogKind.EDIT_AMOUNT, "", "can")))

        composeRule.onNodeWithText(context.getString(R.string.action_save)).assertIsNotEnabled()
    }

    private fun thrownOutButton() = composeRule.onNodeWithText(context.getString(R.string.item_detail_thrown_out))

    @Test
    fun `an exact batch can be thrown out`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact))
        thrownOutButton().performScrollTo().performClick()
        assertEquals(listOf("throw out"), calls)
    }

    @Test
    fun `a level item can be thrown out until it is Out`() {
        val level = item().copy(quantity = Quantity.AtLevel(Level.LOW), openAction = null)
        show(ItemDetailUiState.Loaded(level, adjust = AdjustOptions.AtLevel(Level.OUT)))
        thrownOutButton().assertDoesNotExist()
    }

    @Test
    fun `recipes using this opens the item's ingredient's recipes, even while saving`() {
        show(ItemDetailUiState.Loaded(item(), busy = true))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_recipes_using)).performScrollTo().assertIsEnabled().performClick()

        assertEquals(listOf("recipes 7"), calls)
    }

    @Test
    fun `a leftover has no recipes using this`() {
        val chili = item().copy(name = "Chili", isLeftover = true, quantity = null, portions = "2", openAction = null, ingredientId = null)
        show(ItemDetailUiState.Loaded(chili, adjust = AdjustOptions.Leftover(2.0)))

        thrownOutButton().performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_recipes_using)).assertDoesNotExist()
    }

    @Test
    fun `a leftover can be thrown out`() {
        val chili = item().copy(name = "Chili", isLeftover = true, quantity = null, portions = "2", openAction = null)
        show(ItemDetailUiState.Loaded(chili, adjust = AdjustOptions.Leftover(2.0)))
        thrownOutButton().performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_used_some)).assertDoesNotExist()
    }

    @Test
    fun `a prepared item shows the Made ahead badge, the level choice, Thrown out and Move`() {
        val rub = item().copy(name = "Smoky BBQ rub", isPrepared = true, quantity = Quantity.AtLevel(Level.FULL), openAction = null, ingredientId = null)
        show(ItemDetailUiState.Loaded(rub, adjust = AdjustOptions.AtLevel(Level.FULL, prepared = true)))

        composeRule.onNodeWithText(context.getString(R.string.kitchen_made_ahead_badge)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.level_low)).assertIsDisplayed()
        thrownOutButton().performScrollTo().assertIsDisplayed()
        moveButton().performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_used_some)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_recipes_using)).assertDoesNotExist()
    }

    @Test
    fun `throwing out a prepared item says all of it goes`() {
        val rub = item().copy(name = "Smoky BBQ rub", isPrepared = true, quantity = Quantity.AtLevel(Level.FULL), openAction = null, ingredientId = null)
        show(ItemDetailUiState.Loaded(rub, adjust = AdjustOptions.AtLevel(Level.FULL, prepared = true), throwOut = ThrowOutDialog()))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_throw_out_prepared_hint)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_throw_out_level_hint)).assertDoesNotExist()
    }

    private fun chili(portions: String = "3") =
        item().copy(name = "Chili", isLeftover = true, quantity = null, portions = portions, openAction = null, ingredientId = null)

    @Test
    fun `a leftover eats a portion or several`() {
        show(ItemDetailUiState.Loaded(chili(), adjust = AdjustOptions.Leftover(3.0)))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_eat_portion)).performScrollTo().performClick()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_eat_several)).performScrollTo().performClick()

        assertEquals(listOf("eat", "eat several"), calls)
    }

    @Test
    fun `one portion left offers only eat a portion`() {
        show(ItemDetailUiState.Loaded(chili("1"), adjust = AdjustOptions.Leftover(1.0)))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_eat_portion)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_eat_several)).assertDoesNotExist()
    }

    @Test
    fun `an ingredient item has no eat actions`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_eat_portion)).assertDoesNotExist()
    }

    @Test
    fun `eat several steps the portions and eats them`() {
        show(ItemDetailUiState.Loaded(chili(), adjust = AdjustOptions.Leftover(3.0), eat = EatDialog(1.5, 3.0)))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_eat_title, "Chili")).assertIsDisplayed()
        composeRule.onNodeWithText("1½").assertIsDisplayed()
        composeRule.onNodeWithText("3 portions left").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.item_detail_eat_fewer)).performClick()
        composeRule.onNodeWithContentDescription(context.getString(R.string.item_detail_eat_more)).performClick()
        composeRule.onNode(hasText(context.getString(R.string.item_detail_eat_confirm)) and hasAnyAncestor(isDialog())).performClick()

        assertEquals(listOf("fewer", "more", "eat confirm"), calls)
    }

    @Test
    fun `eat several can't step past what's left`() {
        show(ItemDetailUiState.Loaded(chili("2"), adjust = AdjustOptions.Leftover(2.0), eat = EatDialog(2.0, 2.0)))

        composeRule.onNodeWithContentDescription(context.getString(R.string.item_detail_eat_more)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(context.getString(R.string.item_detail_eat_fewer)).assertIsEnabled()
    }

    @Test
    fun `throw out asks all or some and why, with the amount only for some`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact, throwOut = ThrowOutDialog(reason = DiscardReason.EXPIRED)))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_throw_out_amount)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_reason_expired)).assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_throw_out_some)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_reason_spoiled)).performClick()
        composeRule.onNode(hasText(context.getString(R.string.item_detail_throw_out)) and hasClickAction()).performClick()
        composeRule.onNodeWithText(context.getString(R.string.action_cancel)).performClick()

        assertEquals(listOf("whole false", "reason SPOILED", "throw out confirm", "throw out dismiss"), calls)
    }

    @Test
    fun `some shows the amount, and throw out needs a reason`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact, throwOut = ThrowOutDialog(whole = false, unit = "can")))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_throw_out_amount)).assertIsDisplayed()
        composeRule.onNode(hasText(context.getString(R.string.item_detail_throw_out)) and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun `a level item is thrown out whole`() {
        val level = item().copy(quantity = Quantity.AtLevel(Level.LOW), openAction = null)
        show(ItemDetailUiState.Loaded(level, adjust = AdjustOptions.AtLevel(Level.LOW), throwOut = ThrowOutDialog()))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_throw_out_level_hint)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_throw_out_some)).assertDoesNotExist()
    }

    // ---- Move ------------------------------------------------------------------------------------

    private fun moveButton() = composeRule.onNode(hasText(context.getString(R.string.item_detail_move)) and hasClickAction())

    private fun inDialog(text: String) = composeRule.onNode(hasText(text) and hasClickAction() and hasAnyAncestor(isDialog()))

    @Test
    fun `move sits beside thrown out`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact))
        moveButton().performScrollTo().performClick()
        assertEquals(listOf("move"), calls)
    }

    @Test
    fun `an Out level item can't be moved`() {
        val level = item().copy(quantity = Quantity.AtLevel(Level.OUT), openAction = null)
        show(ItemDetailUiState.Loaded(level, adjust = AdjustOptions.AtLevel(Level.OUT)))
        moveButton().assertDoesNotExist()
    }

    @Test
    fun `move offers the other two locations and all or some`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact, move = MoveDialog()))

        inDialog("Pantry").assertDoesNotExist()
        inDialog("Fridge").performClick()
        inDialog("Freezer").assertIsDisplayed()
        inDialog(context.getString(R.string.item_detail_move)).assertIsNotEnabled()
        composeRule.onNodeWithText(context.getString(R.string.item_detail_move_amount)).assertDoesNotExist()
        inDialog(context.getString(R.string.item_detail_throw_out_some)).performClick()
        inDialog(context.getString(R.string.action_cancel)).performClick()

        assertEquals(listOf("to FRIDGE", "move whole false", "move dismiss"), calls)
    }

    @Test
    fun `some shows the amount to move`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact, move = MoveDialog(to = Location.FRIDGE, whole = false, amount = "1", unit = "can")))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_move_amount)).assertIsDisplayed()
        inDialog(context.getString(R.string.item_detail_move)).performClick()
        assertEquals(listOf("move confirm"), calls)
    }

    @Test
    fun `a location with no shelf life asks for a use-by`() {
        show(ItemDetailUiState.Loaded(item(), adjust = exact, move = MoveDialog(to = Location.FREEZER, needsUseBy = true)))

        composeRule.onNodeWithText("Canned tomatoes isn’t usually kept in the freezer. Choose another location or set a use-by date.")
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.add_item_use_by_pick)).assertIsDisplayed()
        inDialog(context.getString(R.string.item_detail_move)).assertIsNotEnabled()
    }

    @Test
    fun `the freezer warning says freezing won't make it safe, with continue or cancel`() {
        show(
            ItemDetailUiState.Loaded(
                item(useBy = today.minusDays(2)),
                adjust = exact,
                move = MoveDialog(to = Location.FREEZER, freezerWarning = true),
            ),
        )

        composeRule.onNodeWithText(context.getString(R.string.item_detail_freezer_warning_title)).assertIsDisplayed()
        composeRule.onNodeWithText(
            "Canned tomatoes was due to be used by 5 Dec. Freezing stops the clock but doesn’t undo spoilage.",
        ).assertIsDisplayed()
        inDialog(context.getString(R.string.item_detail_freezer_warning_continue)).performClick()
        inDialog(context.getString(R.string.action_cancel)).performClick()

        assertEquals(listOf("warning continue", "warning cancel"), calls)
    }

    @Test
    fun `a frozen item shows when it was frozen`() {
        show(ItemDetailUiState.Loaded(item().copy(location = Location.FREEZER, frozenOn = LocalDate.of(2026, 12, 5)), adjust = exact))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_frozen)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Dec 5, 2026").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the history lists the newest events, with the split batch's earlier ones under a caption`() {
        val history = listOf(
            HistoryEntry(today, HistoryKind.UsedSome(HistoryAmount("1 can"))),
            HistoryEntry(today.minusDays(1), HistoryKind.Moved(Location.FRIDGE, Location.PANTRY, HistoryAmount("2 can"))),
            HistoryEntry(today.minusDays(3), HistoryKind.Added(HistoryAmount("6 can"), null, Location.FRIDGE), inherited = true),
        )
        show(ItemDetailUiState.Loaded(item(), history = history))

        composeRule.onNodeWithText("History").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Used 1 can").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Dec 7, 2026").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Moved 2 can from the fridge to the pantry").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Before it was split off").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Added 6 can to the fridge").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Show all", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a long history shows the newest ten until Show all`() {
        val history = (1..12).map { HistoryEntry(today, HistoryKind.UsedSome(HistoryAmount("$it g"))) }
        show(ItemDetailUiState.Loaded(item(), history = history))

        composeRule.onNodeWithText("Used 10 g").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Used 11 g").assertDoesNotExist()

        composeRule.onNodeWithText("Show all (12)").performScrollTo().performClick()
        composeRule.onNodeWithText("Used 12 g").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("Show less").performScrollTo().performClick()
        composeRule.onNodeWithText("Used 11 g").assertDoesNotExist()
    }

    @Test
    fun `no history, no section`() {
        show(ItemDetailUiState.Loaded(item()))

        composeRule.onNodeWithText("History").assertDoesNotExist()
    }

    @Test
    fun `Add to grocery list adds the item's ingredient`() {
        show(ItemDetailUiState.Loaded(item()))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_add_to_list)).performScrollTo().performClick()

        assertEquals(listOf("add to list"), calls)
    }

    @Test
    fun `a leftover can't be added to the grocery list`() {
        val chili = item().copy(name = "Chili", isLeftover = true, quantity = null, portions = "2", openAction = null, ingredientId = null)
        show(ItemDetailUiState.Loaded(chili, adjust = AdjustOptions.Leftover(2.0)))

        composeRule.onNodeWithText(context.getString(R.string.item_detail_add_to_list)).assertDoesNotExist()
    }
}
