package com.asmahood.sous.ui.ingredient

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.catalog.IngredientUsage
import com.asmahood.sous.data.catalog.RecipeRef
import com.asmahood.sous.data.substitution.NamedAmount
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.catalog.SourceBadge
import com.asmahood.sous.ui.nutrition.NutritionView
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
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
    fun `the Always on hand switch is off for a tracked ingredient and turns it on`() {
        val taps = mutableListOf<Boolean>()
        show(state, actions = DetailActions(onAlwaysOnHandChange = { taps += it }))

        composeRule.onNodeWithText(text(R.string.ingredient_tracking_exact)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(ALWAYS_ON_HAND_SWITCH_TAG).performScrollTo().assertIsOff().performClick()
        composeRule.runOnIdle { assertEquals(listOf(true), taps) }
    }

    @Test
    fun `an always-on-hand ingredient hides tracking and keep stocked`() {
        show(state.copy(form = form.copy(trackingMode = TrackingMode.ALWAYS_ON_HAND)))

        composeRule.onNodeWithTag(ALWAYS_ON_HAND_SWITCH_TAG).performScrollTo().assertIsOn()
        composeRule.onNodeWithText(text(R.string.ingredient_always_on_hand_summary)).assertExists()
        composeRule.onNodeWithText(text(R.string.ingredient_tracking_exact)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.ingredient_tracking_level)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.ingredient_keep_stocked)).assertDoesNotExist()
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

    // ---- Substitutions ------------------------------------------------------------------

    private val buttermilk = NamedAmount(1, "Buttermilk", 1.0, "cup")
    private val milkRow = SubstitutionRow(
        id = 7,
        original = buttermilk,
        parts = listOf(NamedAmount(2, "Milk", 1.0, "cup"), NamedAmount(3, "Lemon juice", 1.0, "tbsp")),
        note = "baking only",
        twoWay = false,
        badge = SubstitutionBadge.BUILT_IN,
    )
    private val kefirRow = SubstitutionRow(
        id = 8,
        original = buttermilk,
        parts = listOf(NamedAmount(4, "Kefir", 1.0, "cup")),
        note = null,
        twoWay = true,
        badge = SubstitutionBadge.MINE,
    )
    private val milkLine = "1 cup buttermilk = 1 cup milk + 1 tbsp lemon juice"

    private fun withSubstitutions(vararg rows: SubstitutionRow, hiddenSeeded: Int = 0) =
        state.copy(substitutions = SubstitutionsSection(rows.toList(), hiddenSeeded))

    private fun withNutrition(food: LinkedFood) = state.copy(
        nutrition = NutritionSection(
            food = food,
            perServing = false,
            servingGrams = null,
            servingMeasure = null,
            view = NutritionView(rows = emptyList(), badges = emptyList(), uncounted = emptyList(), optional = emptyList(), saltToTaste = false),
        ),
    )

    @Test
    fun `nutrition from a CNF food names the food`() {
        show(withNutrition(LinkedFood(129, "Egg, chicken, whole, raw")))
        composeRule.onNodeWithText("From the Canadian Nutrient File: Egg, chicken, whole, raw").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `seeded label values say they're typical label values and name the product`() {
        show(withNutrition(LinkedFood(null, "NOW Whey Protein Isolate, unflavoured", fromLabel = true)))
        composeRule.onNodeWithText("Typical label values (NOW Whey Protein Isolate, unflavoured)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.ingredient_nutrition_own_values)).assertDoesNotExist()
    }

    @Test
    fun `the user's own values say so`() {
        show(withNutrition(LinkedFood(null, null)))
        composeRule.onNodeWithText(text(R.string.ingredient_nutrition_own_values)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `lists substitutions with their ratio, note, badge and two-way marker`() {
        show(withSubstitutions(milkRow, kefirRow))
        composeRule.onNodeWithText(text(R.string.ingredient_substitutions).uppercase()).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(milkLine).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("baking only").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.ingredient_substitution_built_in)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 cup buttermilk = 1 cup kefir").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.ingredient_substitution_mine)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription(text(R.string.ingredient_substitution_two_way)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.ingredient_no_substitutions)).assertDoesNotExist()
    }

    @Test
    fun `an ingredient without substitutions says so`() {
        show(withSubstitutions())
        composeRule.onNodeWithText(text(R.string.ingredient_no_substitutions)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `restore hidden shows the count and restores`() {
        var restored = false
        show(withSubstitutions(milkRow, hiddenSeeded = 3), actions = DetailActions(onRestoreHiddenSubstitutions = { restored = true }))
        composeRule.onNodeWithText("Restore 3 hidden substitutions").performScrollTo().performClick()
        assertTrue(restored)
    }

    @Test
    fun `no restore button when nothing is hidden`() {
        show(withSubstitutions(milkRow))
        composeRule.onNodeWithText("Restore", substring = true).assertDoesNotExist()
    }

    @Test
    fun `delete from a row's menu`() {
        var deleted: Long? = null
        show(withSubstitutions(milkRow), actions = DetailActions(onDeleteSubstitution = { deleted = it }))
        composeRule.onNodeWithContentDescription(context.getString(R.string.ingredient_substitution_more, milkLine))
            .performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.ingredient_substitution_edit)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.ingredient_substitution_delete)).performClick()
        assertEquals(7L, deleted)
    }

    @Test
    fun `add and edit show only when there's somewhere to go`() {
        var added = false
        var edited: Long? = null
        show(
            withSubstitutions(milkRow),
            actions = DetailActions(onAddSubstitution = { added = true }, onEditSubstitution = { edited = it }),
        )
        composeRule.onNodeWithText(text(R.string.ingredient_add_substitution)).performScrollTo().performClick()
        composeRule.onNodeWithContentDescription(context.getString(R.string.ingredient_substitution_more, milkLine))
            .performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.ingredient_substitution_edit)).performClick()
        assertTrue(added)
        assertEquals(7L, edited)
    }

    @Test
    fun `no add button without a form to open`() {
        show(withSubstitutions(milkRow))
        composeRule.onNodeWithText(text(R.string.ingredient_add_substitution)).assertDoesNotExist()
    }

    @Test
    fun `a delete offers undo in a snackbar`() {
        var undone: Long? = null
        show(
            state.copy(substitutions = SubstitutionsSection(emptyList(), 0, pendingUndo = PendingUndo(token = 4, hidden = true))),
            actions = DetailActions(onUndoDeleteSubstitution = { undone = it }),
        )
        composeRule.onNodeWithText(text(R.string.ingredient_msg_substitution_hidden)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_undo)).performClick()
        composeRule.waitForIdle()
        assertEquals(4L, undone)
    }

    @Test
    fun `a substitution line formats amounts and names`() {
        assertEquals(
            "0.75 cup plain yogurt = 0.33 cup BBQ sauce",
            substitutionLine(
                NamedAmount(1, "Plain yogurt", 0.75, "cup"),
                listOf(NamedAmount(2, "BBQ sauce", 1.0 / 3, "cup")),
            ),
        )
        assertEquals(
            "2 tbsp butter = 1.5 tbsp oil + 0.5 tbsp water",
            substitutionLine(
                NamedAmount(1, "Butter", 2.0, "tbsp"),
                listOf(NamedAmount(2, "Oil", 1.5, "tbsp"), NamedAmount(3, "Water", 0.5, "tbsp")),
            ),
        )
    }
}
