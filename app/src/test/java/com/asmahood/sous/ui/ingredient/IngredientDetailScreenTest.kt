package com.asmahood.sous.ui.ingredient

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.catalog.IngredientUsage
import com.asmahood.sous.data.catalog.RecipeRef
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.catalog.SourceBadge
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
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

    private fun show(state: IngredientDetailUiState, onBack: () -> Unit = {}, actions: DetailActions = DetailActions()) {
        composeRule.setContent {
            SousTheme { IngredientDetailScreen(state, actions, onBack = onBack) }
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

    private val canned = state.copy(
        name = "Canned kidney beans",
        form = form.copy(
            baseUnit = BaseUnit.EACH,
            eachUnitName = "can",
            units = listOf(UnitRow("g", 0.0025, learned = false), UnitRow("package", 6.0, learned = false)),
        ),
    )

    @Test
    fun `a counted ingredient's weight reads per item and its other units as before`() {
        show(canned)
        composeRule.onNodeWithText("1 can").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("≈ 400 g").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 package").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("≈ 6 can").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 g").assertDoesNotExist()
    }

    @Test
    fun `a gram ingredient's units keep their wording`() {
        show(state.copy(form = form.copy(units = listOf(UnitRow("cup", 90.0, learned = false)))))
        composeRule.onNodeWithText("1 cup").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("≈ 90 g").performScrollTo().assertIsDisplayed()
    }

    private fun addUnit(name: String, amount: String) {
        composeRule.onNodeWithText(text(R.string.ingredient_add_unit)).performScrollTo().performClick()
        val fields = composeRule.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))
        fields[0].performTextInput(name)
        fields[1].performTextInput(amount)
    }

    @Test
    fun `adding a weight to a counted ingredient asks per item and saves the inverse`() {
        var added: Pair<String, Double>? = null
        show(canned.copy(form = canned.form.copy(units = emptyList())), actions = DetailActions(onAddUnit = { n, f -> added = n to f }))
        addUnit("g", "400")
        composeRule.onNodeWithText(context.getString(R.string.ingredient_unit_amount_per_each, "can", "g")).assertIsDisplayed()
        composeRule.onNode(hasAnyAncestor(isDialog()) and hasText(text(R.string.action_add))).performClick()
        assertEquals("g", added?.first)
        assertEquals(0.0025, added!!.second, 1e-12)
    }

    @Test
    fun `adding a named unit to a counted ingredient asks in items as before`() {
        var added: Pair<String, Double>? = null
        show(canned.copy(form = canned.form.copy(units = emptyList())), actions = DetailActions(onAddUnit = { n, f -> added = n to f }))
        addUnit("package", "6")
        composeRule.onNodeWithText(context.getString(R.string.ingredient_unit_amount, "can")).assertIsDisplayed()
        composeRule.onNode(hasAnyAncestor(isDialog()) and hasText(text(R.string.action_add))).performClick()
        assertEquals("package" to 6.0, added)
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
        composeRule.onNodeWithText(text(R.string.ingredient_units_cleared_grams))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `delete shows only for a custom ingredient`() {
        var clicked = false
        show(state.copy(isEdited = false, canReset = false, canDelete = true), actions = DetailActions(onDeleteClick = { clicked = true }))
        composeRule.onNodeWithContentDescription(text(R.string.ingredient_delete)).performClick()
        assertTrue(clicked)
    }

    @Test
    fun `no delete for a seeded ingredient`() {
        show(state)
        composeRule.onNodeWithContentDescription(text(R.string.ingredient_delete)).assertDoesNotExist()
    }

    @Test
    fun `the delete confirmation deletes on Delete`() {
        var confirmed = false
        show(
            state.copy(canReset = false, canDelete = true, dialog = DetailDialog.ConfirmDelete(discardsEdits = true)),
            actions = DetailActions(onDeleteConfirmed = { confirmed = true }),
        )
        composeRule.onNodeWithText(context.getString(R.string.ingredient_delete_title, "Chicken thigh")).assertIsDisplayed()
        composeRule.onNodeWithText(
            "${text(R.string.ingredient_delete_body)} ${text(R.string.ingredient_reset_discards)}",
        ).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.ingredient_delete_confirm)).performClick()
        assertTrue(confirmed)
    }

    @Test
    fun `a blocked delete lists where the ingredient is used`() {
        val usage = IngredientUsage(
            recipes = listOf(RecipeRef(1, "Paella"), RecipeRef(2, "Risotto")),
            inventoryItems = mapOf(Location.FRIDGE to 2, Location.PANTRY to 1),
            groceryItems = 1,
            substitutions = 2,
        )
        show(state.copy(canReset = false, canDelete = true, dialog = DetailDialog.DeleteBlocked(usage)))
        composeRule.onNodeWithText(context.getString(R.string.ingredient_delete_blocked_title, "Chicken thigh")).assertIsDisplayed()
        composeRule.onNodeWithText("• Recipes: Paella, Risotto").assertIsDisplayed()
        composeRule.onNodeWithText("• In stock: 1 in Pantry, 2 in Fridge").assertIsDisplayed()
        composeRule.onNodeWithText("• On the grocery list (1 item)").assertIsDisplayed()
        composeRule.onNodeWithText("• Used in 2 substitutions").assertIsDisplayed()
    }

    @Test
    fun `a blocked delete shows only the kinds of use there are`() {
        show(state.copy(canDelete = true, dialog = DetailDialog.DeleteBlocked(IngredientUsage(groceryItems = 3))))
        composeRule.onNodeWithText("• On the grocery list (3 items)").assertIsDisplayed()
        composeRule.onNodeWithText("Recipes", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("In stock", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("substitution", substring = true).assertDoesNotExist()
    }
}
