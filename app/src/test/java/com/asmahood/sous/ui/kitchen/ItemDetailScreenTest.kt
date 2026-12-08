package com.asmahood.sous.ui.kitchen

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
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
                    adjust = AdjustCallbacks(
                        onEditAmount = { calls += "edit" },
                        onUseSome = { calls += "some" },
                        onUseAll = { calls += "all" },
                        onSetLevel = { calls += "level $it" },
                        onDialogConfirm = { calls += "confirm" },
                        onDialogDismiss = { calls += "dismiss" },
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
}
