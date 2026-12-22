package com.asmahood.sous.ui.kitchen

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SousTestRunner::class)
@Config(qualifiers = "en")
class AddItemScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val picks = mutableListOf<Long>()
    private val addedNew = mutableListOf<String>()
    private var changeTaps = 0
    private var closeTaps = 0
    private val opened = mutableListOf<Boolean>()
    private var resetTaps = 0

    private fun show(state: AddItemUiState) {
        composeRule.setContent {
            SousTheme {
                AddItemScreen(
                    state = state,
                    actions = AddItemActions(
                        onClose = { closeTaps++ },
                        onPick = { picks += it },
                        onAddNewIngredient = { addedNew += it },
                        onChangeIngredient = { changeTaps++ },
                        onAlreadyOpenedChange = { opened += it },
                        onResetUseBy = { resetTaps++ },
                    ),
                    today = LocalDate.of(2026, 12, 7),
                )
            }
        }
    }

    private fun ingredient(trackingMode: TrackingMode, openedDays: Int? = null) = Ingredient(
        id = 1,
        name = "Salsa",
        categoryId = 1,
        trackingMode = trackingMode,
        baseUnit = BaseUnit.GRAM,
        usualLocation = Location.PANTRY,
        pantryDays = 365,
        openedDays = openedDays,
        openedLocation = Location.FRIDGE,
        shelfLifeSource = ShelfLifeSource.CUSTOM,
    )

    private fun form(ingredient: Ingredient, state: AddItemUiState = AddItemUiState()) = state.copy(
        searching = false,
        picked = AddItemIngredient(ingredient, "Condiments", listOf("g", "kg")),
        unit = "g",
        location = Location.PANTRY,
    )

    @Test
    fun `the search lists matches and offers adding the text as new`() {
        show(AddItemUiState(query = "sal", results = listOf(IngredientPickerRow(1, "Salmon", detail = "Fish"))))

        composeRule.onNodeWithText("Salmon").performClick()
        composeRule.onNodeWithText(string(R.string.picker_add_as_new, "sal")).performClick()

        assertEquals(listOf(1L), picks)
        assertEquals(listOf("sal"), addedNew)
        // No Save while searching.
        composeRule.onNodeWithText(string(R.string.action_save)).assertDoesNotExist()
    }

    @Test
    fun `closing with nothing picked closes straight away`() {
        show(AddItemUiState())

        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()

        assertEquals(1, closeTaps)
    }

    @Test
    fun `an exact ingredient takes an amount and a unit`() {
        show(form(ingredient(TrackingMode.EXACT)))

        composeRule.onNodeWithText("Salsa").assertExists()
        composeRule.onNode(hasText(string(R.string.add_item_amount)) and hasSetTextAction()).assertExists()
        composeRule.onNodeWithText(string(R.string.add_item_unit)).assertExists()
        composeRule.onNodeWithText(string(R.string.add_item_level).uppercase()).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
        composeRule.onNode(hasText(string(R.string.location_pantry)) and isSelectable()).assertIsSelected()

        composeRule.onNodeWithText(string(R.string.add_item_change)).performClick()
        assertEquals(1, changeTaps)
    }

    @Test
    fun `a level ingredient takes a level and can save`() {
        show(form(ingredient(TrackingMode.LEVEL)))

        composeRule.onNode(hasText(string(R.string.level_full)) and isSelectable()).assertIsSelected()
        composeRule.onNode(hasText(string(R.string.add_item_amount)) and hasSetTextAction()).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsEnabled()
    }

    @Test
    fun `an always-on-hand ingredient says so and can't be saved`() {
        show(form(ingredient(TrackingMode.ALWAYS_ON_HAND)))

        composeRule.onNodeWithText(context.getString(R.string.add_item_always_on_hand, "Salsa")).assertExists()
        composeRule.onNode(hasText(string(R.string.add_item_amount)) and hasSetTextAction()).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.add_item_location).uppercase()).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `Already opened shows only when opening matters`() {
        show(form(ingredient(TrackingMode.LEVEL)))
        composeRule.onNodeWithText(string(R.string.add_item_opened)).assertDoesNotExist()
    }

    @Test
    fun `Already opened toggles`() {
        show(form(ingredient(TrackingMode.LEVEL, openedDays = 14)))

        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.add_item_opened_hint, 14, 14)).assertExists()
        composeRule.onNodeWithText(string(R.string.add_item_opened)).performClick()

        assertEquals(listOf(true), opened)
    }

    @Test
    fun `a location the ingredient isn't kept at asks for a use-by`() {
        show(form(ingredient(TrackingMode.LEVEL), AddItemUiState(needsUseBy = true)))

        composeRule.onNodeWithText(string(R.string.add_item_needs_use_by, "Salsa", "pantry")).assertExists()
        composeRule.onNodeWithText(string(R.string.add_item_use_by_pick)).assertExists()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `a unit that couldn't be converted says so`() {
        show(
            form(ingredient(TrackingMode.EXACT), AddItemUiState(conversionFailed = true, unconvertibleUnit = "cup")),
        )

        composeRule.onNodeWithText(string(R.string.add_item_unit_unconvertible, "cup", "g")).assertExists()
    }

    private fun medium(date: LocalDate) = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

    @Test
    fun `the use-by always shows, starting at the estimate`() {
        val estimate = LocalDate.of(2026, 12, 9)
        show(form(ingredient(TrackingMode.LEVEL), AddItemUiState(estimatedUseBy = estimate)))

        composeRule.onNodeWithText(string(R.string.add_item_use_by).uppercase()).performScrollTo().assertExists()
        composeRule.onNodeWithText(medium(estimate)).performScrollTo().assertExists()
        composeRule.onNodeWithText(string(R.string.add_item_use_by_estimated)).performScrollTo().assertExists()
        composeRule.onNodeWithText(string(R.string.item_detail_set_by_you)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.add_item_use_by_reset)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsEnabled()
    }

    @Test
    fun `a picked use-by says Set by you and Reset goes back to the estimate`() {
        val picked = LocalDate.of(2026, 12, 8)
        show(
            form(
                ingredient(TrackingMode.LEVEL),
                AddItemUiState(estimatedUseBy = LocalDate.of(2026, 12, 9), useBy = picked),
            ),
        )

        composeRule.onNodeWithText(medium(picked)).performScrollTo().assertExists()
        composeRule.onNodeWithText(string(R.string.item_detail_set_by_you)).performScrollTo().assertExists()
        composeRule.onNodeWithText(string(R.string.add_item_use_by_estimated)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.add_item_use_by_reset)).performScrollTo().performClick()

        assertEquals(1, resetTaps)
    }

    @Test
    fun `a never-expiring ingredient says so and offers a date`() {
        show(form(ingredient(TrackingMode.LEVEL), AddItemUiState(neverExpires = true)))

        composeRule.onNodeWithText(string(R.string.add_item_use_by_never_expires)).performScrollTo().assertExists()
        composeRule.onNodeWithText(string(R.string.add_item_use_by_set)).performScrollTo().assertExists()
        composeRule.onNodeWithText(string(R.string.add_item_use_by_pick)).assertDoesNotExist()
    }
}
