package com.asmahood.sous.ui.kitchen

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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

    private fun show(state: ItemDetailUiState) {
        composeRule.setContent {
            SousTheme {
                ItemDetailScreen(
                    state = state,
                    today = today,
                    onBack = {},
                    onSetUseBy = { useBys += it },
                    onMarkOpened = { opens++ },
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
}
