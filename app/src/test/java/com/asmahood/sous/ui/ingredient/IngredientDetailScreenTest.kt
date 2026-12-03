package com.asmahood.sous.ui.ingredient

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
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.catalog.SourceBadge
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IngredientDetailScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val form = IngredientForm(
        categoryId = 2,
        protein = Protein.CHICKEN,
        usualLocation = Location.FRIDGE,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.GRAM,
        eachUnitName = "",
        pantryDays = null,
        fridgeDays = 2,
        freezerDays = 180,
        keepStocked = false,
        keepStockedMinText = "",
        units = listOf(UnitRow("package", 900.0, learned = true)),
        aliases = listOf(AliasChip("boneless thigh", learned = false)),
    )

    private val state = IngredientDetailUiState.Loaded(
        name = "Chicken thigh",
        isEdited = true,
        neverExpires = false,
        categories = listOf(CategoryOption(2, "Meat & Poultry")),
        form = form,
        shelfLifeBadge = SourceBadge.HEALTH_CANADA,
        isDirty = false,
        canSave = false,
        canReset = true,
    )

    private fun show(state: IngredientDetailUiState, onBack: () -> Unit = {}) {
        composeRule.setContent {
            SousTheme { IngredientDetailScreen(state, DetailActions(), onBack = onBack) }
        }
    }

    private fun text(id: Int) = context.getString(id)

    @Test
    fun `shows the edited badge, values and shelf-life cells`() {
        show(state)
        composeRule.onNodeWithText(text(R.string.ingredient_edited_by_you)).assertIsDisplayed()
        composeRule.onNodeWithText("Meat & Poultry ▾").assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.ingredient_not_stored)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("2 days").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("6 mo").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.ingredient_reset)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `the protein row is labelled Main protein and says Not a protein when empty`() {
        show(state.copy(form = form.copy(protein = null)))
        composeRule.onNodeWithText(text(R.string.ingredient_protein)).assertIsDisplayed()
        composeRule.onNodeWithText("${text(R.string.protein_not_a_protein)} ▾").assertIsDisplayed()
    }

    @Test
    fun `marks learned units`() {
        show(state)
        composeRule.onNodeWithText("≈ 900 g").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(" " + text(R.string.ingredient_learned)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `no edited badge or reset for an unedited ingredient`() {
        show(state.copy(isEdited = false, canReset = false))
        composeRule.onNodeWithText(text(R.string.ingredient_edited_by_you)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.ingredient_reset)).assertDoesNotExist()
    }

    @Test
    fun `back with unsaved changes asks before leaving`() {
        var left = false
        show(state.copy(isDirty = true, canSave = true), onBack = { left = true })
        composeRule.onNodeWithContentDescription(text(R.string.action_back)).performClick()

        composeRule.onNodeWithText(text(R.string.ingredient_discard_title)).assertIsDisplayed()
        assertFalse(left)

        composeRule.onNodeWithText(text(R.string.ingredient_discard)).performClick()
        assertTrue(left)
    }

    @Test
    fun `the unit picker shows the saved unit and Each asks for the unit's name`() {
        show(state.copy(form = form.copy(baseUnit = BaseUnit.EACH, eachUnitName = "")))
        composeRule.onNodeWithText(text(R.string.ingredient_unit_each)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.ingredient_each_unit_name_missing)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `after a unit change the units section says why the units went`() {
        show(
            state.copy(
                form = form.copy(baseUnit = BaseUnit.MILLILITRE, units = emptyList()),
                unitsClearedFrom = SavedUnit(BaseUnit.GRAM, null),
            ),
        )
        composeRule.onNodeWithText(context.getString(R.string.ingredient_units_cleared, "grams", "millilitres"))
            .performScrollTo()
            .assertIsDisplayed()
    }
}
