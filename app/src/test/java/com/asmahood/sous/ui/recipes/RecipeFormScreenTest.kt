package com.asmahood.sous.ui.recipes

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.importer.UnsureField
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.importer.ImportedComponent
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
class RecipeFormScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int) = context.getString(id)

    private var closes = 0
    private var saves = 0
    private val typeChanges = mutableListOf<RecipeType>()
    private var addedLines = 0
    private var linesFocused = 0
    private val removedLines = mutableListOf<Long>()
    private val lineChanges = mutableListOf<Pair<Long, String>>()
    private val optionalChanges = mutableListOf<Pair<Long, Boolean>>()
    private val pickersOpened = mutableListOf<Long>()
    private val picks = mutableListOf<Long>()
    private val addedAsNew = mutableListOf<String>()
    private var pickerDismissals = 0
    private val unitAnswers = mutableListOf<Pair<UnitKey, String>>()
    private var addedSteps = 0
    private var stepsFocused = 0
    private val stepChanges = mutableListOf<Pair<Long, String>>()
    private val removedSteps = mutableListOf<Long>()
    private val stepMoves = mutableListOf<Pair<Long, Int>>()
    private var cuisineSheetsOpened = 0
    private val toggledCuisines = mutableListOf<String>()
    private val addedCuisines = mutableListOf<String>()
    private val removedCuisines = mutableListOf<String>()
    private val proteinChanges = mutableListOf<Protein?>()
    private val toggledSuits = mutableListOf<Protein>()
    private val seasoningChanges = mutableListOf<Seasoning>()
    private val minHoursChanges = mutableListOf<String>()
    private val maxHoursChanges = mutableListOf<String>()
    private val addedTags = mutableListOf<String>()
    private val removedTags = mutableListOf<String>()
    private var galleryOpens = 0
    private var cameraOpens = 0
    private var photoRemovals = 0
    private val confirmedLines = mutableListOf<Long>()
    private var linesScrolled = 0
    private var saveAnyways = 0
    private var duplicateDismissals = 0
    private val pagesUsed = mutableListOf<Int>()
    private var comesWithOpens = 0
    private val comesWithChanges = mutableListOf<Long?>()
    private val newComesWith = mutableListOf<Pair<RecipeType, Protein?>>()
    private var ownSaves = 0
    private var ownKeeps = 0

    private fun show(state: RecipeFormUiState, canTakePhoto: Boolean = true) {
        composeRule.setContent {
            SousTheme {
                RecipeFormScreen(
                    state = state,
                    actions = RecipeFormActions(
                        onClose = { closes++ },
                        onSave = { saves++ },
                        onTypeChange = { typeChanges += it },
                        onSeasoningChange = { seasoningChanges += it },
                        onMarinateMinHoursChange = { minHoursChanges += it },
                        onMarinateMaxHoursChange = { maxHoursChanges += it },
                        onAddLine = { addedLines++ },
                        onLineChange = { id, text -> lineChanges += id to text },
                        onLineOptionalChange = { id, optional -> optionalChanges += id to optional },
                        onRemoveLine = { removedLines += it },
                        onLineFocused = { linesFocused++ },
                        onOpenPicker = { pickersOpened += it },
                        onPick = { picks += it },
                        onDismissPicker = { pickerDismissals++ },
                        onAddNewIngredient = { addedAsNew += it },
                        onUnitAnswerChange = { key, text -> unitAnswers += key to text },
                        onAddStep = { addedSteps++ },
                        onStepChange = { id, text -> stepChanges += id to text },
                        onRemoveStep = { removedSteps += it },
                        onStepFocused = { stepsFocused++ },
                        onMoveStep = { id, to -> stepMoves += id to to },
                        onOpenCuisineSheet = { cuisineSheetsOpened++ },
                        onToggleCuisine = { toggledCuisines += it },
                        onAddCuisine = { addedCuisines += it },
                        onRemoveCuisine = { removedCuisines += it },
                        onMainProteinChange = { proteinChanges += it },
                        onToggleSuits = { toggledSuits += it },
                        onAddTag = { addedTags += it },
                        onRemoveTag = { removedTags += it },
                        onConfirmLine = { confirmedLines += it },
                        onLineScrolled = { linesScrolled++ },
                        onSaveAnyway = { saveAnyways++ },
                        onDismissDuplicate = { duplicateDismissals++ },
                        onChooseFromGallery = { galleryOpens++ },
                        onTakePhoto = { cameraOpens++ },
                        onRemovePhoto = { photoRemovals++ },
                        onUsePageAsPhoto = { pagesUsed += it },
                        onOpenComesWith = { comesWithOpens++ },
                        onComesWithChange = { comesWithChanges += it },
                        onNewComesWith = { type, protein -> newComesWith += type to protein },
                        onSaveOwnSeasoning = { ownSaves++ },
                        onKeepOwnSeasoning = { ownKeeps++ },
                    ),
                    canTakePhoto = canTakePhoto,
                )
            }
        }
    }

    private val untouched = RecipeFormUiState()
    private val edited = RecipeFormUiState(form = RecipeFormFields(name = "Miso salmon"), isDirty = true)

    private fun closeButton() = composeRule.onNodeWithContentDescription(string(R.string.action_close))

    private fun systemBack() = composeRule.runOnUiThread {
        composeRule.activity.onBackPressedDispatcher.onBackPressed()
    }

    private fun discardDialog() = composeRule.onNode(isDialog())

    // ---- Edit mode -------------------------------------------------------------------------------

    private val editing = RecipeFormUiState(recipeId = 7, form = RecipeFormFields(name = "Roast chicken"))

    private fun moreButton() = composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more))

    @Test
    fun `New recipe has no menu`() {
        show(untouched)

        composeRule.onNodeWithText(string(R.string.title_new_recipe)).assertIsDisplayed()
        moreButton().assertDoesNotExist()
    }

    @Test
    fun `editing is titled Edit recipe and has no menu, as Duplicate and Delete are on the detail screen`() {
        show(editing)

        composeRule.onNodeWithText(string(R.string.title_edit_recipe)).assertIsDisplayed()
        moreButton().assertDoesNotExist()
    }

    @Test
    fun `while the recipe loads there is nothing to edit and Save is off`() {
        show(editing.copy(isLoading = true))

        composeRule.onNodeWithText(string(R.string.recipe_form_name)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `closing an edited recipe with changes says the changes will be lost`() {
        show(editing.copy(isDirty = true))

        closeButton().performClick()

        composeRule.onNodeWithText(string(R.string.recipe_form_discard_edit_text)).assertIsDisplayed()
        assertEquals(0, closes)
    }

    @Test
    fun `a main shows the leftovers row`() {
        show(untouched)

        composeRule.onNodeWithText(string(R.string.recipe_form_leftovers_keep)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_freezes_well)).assertIsDisplayed()
    }

    @Test
    fun `a rub has no leftovers row`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.SPICE_RUB)))

        composeRule.onNodeWithText(string(R.string.recipe_form_leftovers_keep)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_freezes_well)).assertDoesNotExist()
    }

    @Test
    fun `a marinade has no leftovers row`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.MARINADE)))

        composeRule.onNodeWithText(string(R.string.recipe_form_freezes_well)).assertDoesNotExist()
    }

    @Test
    fun `a main or side picks its seasoning, and has no marinating time`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.MAIN, seasoning = Seasoning.RUBBED), suggestedProtein = Protein.CHICKEN))

        composeRule.onNodeWithText(string(R.string.recipe_form_seasoning), ignoreCase = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_rubbed)).assertIsSelected()
        // The Seasoning chip, not Comes with's "None".
        composeRule.onNode(hasText(string(R.string.recipe_seasoning_none)) and isSelectable()).assertIsNotSelected()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_glazed)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_marinated)).performScrollTo().performClick()
        assertEquals(listOf(Seasoning.MARINATED), seasoningChanges)
        composeRule.onNodeWithText(string(R.string.recipe_form_marinate_min)).assertDoesNotExist()
    }

    @Test
    fun `a side offers None, Seasoned, Glazed or Dressed, and shows a rub as Seasoned`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.SIDE, seasoning = Seasoning.RUBBED), suggestedProtein = Protein.CHICKEN))

        composeRule.onNodeWithText(string(R.string.recipe_seasoning_seasoned)).performScrollTo().assertIsSelected()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_marinated)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_rubbed)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_dressed)).performScrollTo().performClick()
        assertEquals(listOf(Seasoning.DRESSED), seasoningChanges)
    }

    @Test
    fun `a main can be Sauced (#388)`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.MAIN)))
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_sauced)).performScrollTo().performClick()
        assertEquals(listOf(Seasoning.SAUCED), seasoningChanges)
    }

    @Test
    fun `a side can be Sauced (#388)`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.SIDE)))
        composeRule.onNodeWithText(string(R.string.recipe_seasoning_sauced)).performScrollTo().performClick()
        assertEquals(listOf(Seasoning.SAUCED), seasoningChanges)
    }

    private val marinades = listOf(
        SeasoningRecipeOption(1, "Tandoori marinade", RecipeType.MARINADE, setOf(Protein.CHICKEN)),
        SeasoningRecipeOption(2, "Beef marinade", RecipeType.MARINADE, setOf(Protein.BEEF)),
        SeasoningRecipeOption(3, "Honey garlic sauce", RecipeType.SAUCE),
    )

    @Test
    fun `a seasoned dish shows what it comes with, and a tap opens the choices (#388)`() {
        show(
            RecipeFormUiState(
                form = RecipeFormFields(seasoning = Seasoning.MARINATED, defaultSeasoningId = 1),
                seasoningRecipes = marinades,
            ),
        )
        composeRule.onNodeWithText("Tandoori marinade").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.recipe_form_comes_with_value, "Tandoori marinade"))
            .performClick()
        assertEquals(1, comesWithOpens)
    }

    private val ownMarinade = ImportedComponent(RecipeType.MARINADE, "Tandoori chicken marinade", listOf("200 g yoghurt", "1 lemon"))

    @Test
    fun `an import's own marinade shows as a new Comes with (#391)`() {
        show(
            RecipeFormUiState(
                form = RecipeFormFields(seasoning = Seasoning.MARINATED),
                ownSeasoning = ownMarinade,
                ownSeasoningPicked = true,
            ),
        )
        composeRule.onNodeWithText(context.getString(R.string.recipe_form_comes_with_own_value, "Tandoori chicken marinade"))
            .performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `Save's offer saves the marinade first or keeps it in the recipe (#391)`() {
        show(
            RecipeFormUiState(
                form = RecipeFormFields(seasoning = Seasoning.MARINATED),
                ownSeasoning = ownMarinade,
                ownSeasoningPicked = true,
                ownSeasoningOffer = true,
            ),
        )
        composeRule.onNodeWithText(context.getString(R.string.recipe_form_own_title, "marinade")).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.recipe_form_own_save, "marinade")).performClick()
        assertEquals(1, ownSaves)
        composeRule.onNodeWithText(string(R.string.recipe_form_own_keep)).performClick()
        assertEquals(1, ownKeeps)
    }

    @Test
    fun `an unseasoned dish has no Comes with (#388)`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.MAIN)))
        composeRule.onNodeWithText(string(R.string.recipe_form_comes_with)).assertDoesNotExist()
    }

    @Test
    fun `a rub has no Comes with (#388)`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.SPICE_RUB, seasoning = Seasoning.RUBBED)))
        composeRule.onNodeWithText(string(R.string.recipe_form_comes_with)).assertDoesNotExist()
    }

    @Test
    fun `the Comes with sheet offers None, New and the recipes of the paired type (#388)`() {
        show(
            RecipeFormUiState(
                form = RecipeFormFields(seasoning = Seasoning.MARINATED, defaultSeasoningId = 1),
                suggestedProtein = Protein.CHICKEN,
                seasoningRecipes = marinades,
                comesWithSheetOpen = true,
            ),
        )
        composeRule.onNodeWithText("Beef marinade").assertIsNotSelected()
        composeRule.onAllNodesWithText("Tandoori marinade").assertCountEquals(2)
        composeRule.onNodeWithText("Honey garlic sauce").assertDoesNotExist()

        composeRule.onNodeWithText("Beef marinade").performClick()
        composeRule.onNode(hasText(string(R.string.recipe_form_comes_with_none)) and hasAnyAncestor(hasTestTag(COMES_WITH_SHEET_TAG)))
            .performClick()
        assertEquals(listOf<Long?>(2, null), comesWithChanges)

        composeRule.onNodeWithText(string(R.string.recipe_form_comes_with_new_marinade)).performClick()
        assertEquals(listOf<Pair<RecipeType, Protein?>>(RecipeType.MARINADE to Protein.CHICKEN), newComesWith)
    }

    @Test
    fun `a marinated main sets its marinating time (#387)`() {
        show(RecipeFormUiState(form = RecipeFormFields(seasoning = Seasoning.MARINATED, marinateMinHours = "4")))

        composeRule.onNodeWithText(string(R.string.recipe_form_optional)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("4").performTextReplacement("6")
        composeRule.onNodeWithText(string(R.string.recipe_form_marinate_max)).performTextReplacement("24")
        assertEquals("6", minHoursChanges.first())
        assertEquals(listOf("24"), maxHoursChanges)
    }

    @Test
    fun `rubs have neither seasoning nor marinating time`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.SPICE_RUB)))

        composeRule.onNodeWithText(string(R.string.recipe_form_seasoning), ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_marinate_min)).assertDoesNotExist()
    }

    @Test
    fun `a marinade has neither seasoning nor marinating time, the dish has the time (#387)`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.MARINADE, marinateMinHours = "4")))

        composeRule.onNodeWithText(string(R.string.recipe_form_seasoning), ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_marinate_min)).assertDoesNotExist()
    }

    @Test
    fun `a maximum below the minimum says so`() {
        val form = RecipeFormFields(seasoning = Seasoning.MARINATED, marinateMinHours = "8", marinateMaxHours = "4")
        show(RecipeFormUiState(form = form, outOfRange = setOf(RecipeField.MARINATE_MAX_HOURS)))

        composeRule.onNodeWithText(string(R.string.recipe_form_marinate_max_below_min)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_optional)).assertDoesNotExist()
    }

    @Test
    fun `hours that aren't positive say so`() {
        val form = RecipeFormFields(seasoning = Seasoning.MARINATED, marinateMinHours = "0", marinateMaxHours = "0")
        show(RecipeFormUiState(form = form, outOfRange = setOf(RecipeField.MARINATE_MIN_HOURS, RecipeField.MARINATE_MAX_HOURS)))
        composeRule.onAllNodesWithText(string(R.string.recipe_form_marinate_positive)).assertCountEquals(2)
    }

    @Test
    fun `a maximum without a minimum marks the minimum required`() {
        val form = RecipeFormFields(seasoning = Seasoning.MARINATED, marinateMaxHours = "4")
        show(RecipeFormUiState(form = form, missing = setOf(RecipeField.MARINATE_MIN_HOURS)))
        composeRule.onNodeWithText(string(R.string.recipe_form_required)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `every type is a chip, the chosen one selected`() {
        show(untouched)

        listOf(
            R.string.recipe_type_main,
            R.string.recipe_type_side,
            R.string.recipe_type_spice_rub,
            R.string.recipe_type_marinade,
            R.string.recipe_type_glaze,
            R.string.recipe_type_dressing,
        ).forEach { composeRule.onNodeWithText(string(it)).assertExists() }
        composeRule.onNodeWithText(string(R.string.recipe_type_main)).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.recipe_type_glaze)).assertIsNotSelected().performClick()
        composeRule.onNodeWithText(string(R.string.recipe_type_dressing)).performClick()

        assertEquals(listOf(RecipeType.GLAZE, RecipeType.DRESSING), typeChanges)
    }

    @Test
    fun `a glaze or dressing has Suits, and neither seasoning nor marinating time`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.GLAZE)))

        composeRule.onNodeWithText(string(R.string.recipe_form_suits)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_seasoning), ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_marinate_min)).assertDoesNotExist()
    }

    @Test
    fun `missing fields are highlighted`() {
        show(untouched.copy(missing = setOf(RecipeField.NAME, RecipeField.SERVINGS, RecipeField.INGREDIENTS)))

        composeRule.onAllNodesWithText(string(R.string.recipe_form_required)).assertCountEquals(2)
        composeRule.onNodeWithText(string(R.string.recipe_form_ingredients_missing)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `nothing is highlighted before Save`() {
        show(untouched)

        composeRule.onNodeWithText(string(R.string.recipe_form_required)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_ingredients_missing)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_line_unlinked)).assertDoesNotExist()
    }

    private fun withLines(vararg texts: String, unlinked: List<Int> = emptyList()) = RecipeFormUiState(
        form = RecipeFormFields(lines = texts.mapIndexed { i, text -> IngredientLineRow(i.toLong(), text) }),
        isDirty = true,
        unlinkedLines = unlinked,
    )

    @Test
    fun `each line shows its parsed parts`() {
        show(withLines("2 cloves garlic, minced", "1½ cups rice", "2-3 tbsp butter", "1 L stock"))

        composeRule.onNodeWithText("2 clove · garlic · minced").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1½ cup · rice").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("2–3 tbsp · butter").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 L · stock").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a line without an amount shows To taste`() {
        show(withLines("salt"))

        composeRule.onNodeWithText("${string(R.string.recipe_line_to_taste)} · salt").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the parsed parts read with their names`() {
        show(withLines("2 cloves garlic, minced"))

        composeRule.onNodeWithContentDescription("Amount 2 clove, ingredient garlic, note minced")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `a blank line shows no parsed parts`() {
        show(withLines(""))

        composeRule.onNodeWithText(string(R.string.recipe_line_to_taste), substring = true).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_line_remove_blank)).assertExists()
    }

    @Test
    fun `an optional line is labelled (optional)`() {
        show(withLines("2 tbsp cilantro, chopped (optional)", "salt"))

        composeRule.onNodeWithText("2 tbsp · cilantro · chopped · (optional)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Amount 2 tbsp, ingredient cilantro, note chopped, optional")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("${string(R.string.recipe_line_to_taste)} · salt").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `each line's Optional chip shows its state and toggles it`() {
        show(withLines("2 tbsp cilantro (optional)", "salt", ""))

        composeRule.onAllNodesWithText(string(R.string.recipe_line_optional)).assertCountEquals(2)
        composeRule.onNodeWithContentDescription("Optional: 2 tbsp cilantro (optional)").performScrollTo().assertIsSelected()
        composeRule.onNodeWithContentDescription("Optional: salt").performScrollTo().assertIsNotSelected().performClick()
        composeRule.onNodeWithContentDescription("Optional: 2 tbsp cilantro (optional)").performClick()

        assertEquals(listOf(1L to true, 0L to false), optionalChanges)
    }

    @Test
    fun `typing, adding and removing lines call through`() {
        show(withLines("2 cloves garlic", "salt"))

        composeRule.onNodeWithText("salt").performTextReplacement("sea salt")
        composeRule.onNodeWithContentDescription("Remove 2 cloves garlic").performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.recipe_form_add_ingredient)).performScrollTo().performClick()

        assertEquals(listOf(1L to "sea salt"), lineChanges)
        assertEquals(listOf(0L), removedLines)
        assertEquals(1, addedLines)
    }

    @Test
    fun `the row asked for takes focus, once`() {
        show(withLines("salt", "pepper").copy(focusLineId = 1))
        composeRule.waitForIdle()

        composeRule.onNodeWithText("pepper").assertIsFocused()
        composeRule.onNodeWithText("salt").assertIsNotFocused()
        assertEquals(1, linesFocused)
    }

    @Test
    fun `unlinked lines are highlighted`() {
        show(withLines("500 g shrimp", "salt", "pepper", unlinked = listOf(0, 2)))

        composeRule.onAllNodesWithText(string(R.string.recipe_line_unlinked)).assertCountEquals(2)
    }

    @Test
    fun `a linked line shows its ingredient, which opens the picker`() {
        val state = withLines("2 scallions", "salt")
        show(
            state.copy(
                form = state.form.copy(
                    lines = state.form.lines.mapIndexed { i, row ->
                        if (i == 0) row.copy(link = LineLink(1, "Green onion")) else row
                    },
                ),
            ),
        )

        composeRule.onNodeWithText("Green onion").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Linked to Green onion. Change").performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.recipe_line_choose)).performScrollTo().performClick()

        assertEquals(listOf(0L, 1L), pickersOpened)
    }

    @Test
    fun `an unlinked line offers to choose an ingredient, and a blank one doesn't`() {
        show(withLines("salt", ""))

        composeRule.onAllNodesWithText(string(R.string.recipe_line_choose)).assertCountEquals(1)
        composeRule.onNodeWithContentDescription("salt isn’t linked to an ingredient. Choose one").assertExists()
    }

    private fun withPicker(query: String, rows: List<IngredientPickerRow>) = withLines("1 onion").copy(
        picker = LinePickerState(lineId = 0, query = query, rows = rows),
    )

    @Test
    fun `the picker lists matches, and picking one calls through`() {
        show(
            withPicker(
                "onion",
                listOf(
                    IngredientPickerRow(1, "Green onion", detail = "Produce"),
                    IngredientPickerRow(2, "Red onion", detail = "Produce"),
                ),
            ),
        )

        composeRule.onNodeWithText("Link “onion”").assertIsDisplayed()
        composeRule.onNodeWithText("Red onion").performClick()

        assertEquals(listOf(2L), picks)
    }

    @Test
    fun `the picker offers the text as a new ingredient when nothing has that name`() {
        show(withPicker("onion", listOf(IngredientPickerRow(1, "Green onion"))))

        composeRule.onNodeWithText(context.getString(R.string.picker_add_as_new, "onion")).performClick()

        assertEquals(listOf("onion"), addedAsNew)
    }

    @Test
    fun `the picker doesn't offer a name an alias already has`() {
        show(withPicker("scallions", listOf(IngredientPickerRow(1, "Green onion", aliases = listOf("scallion")))))

        composeRule.onNodeWithText(context.getString(R.string.picker_add_as_new, "scallions")).assertDoesNotExist()
    }

    private val cupOfBroccoli = UnitPrompt(ingredientId = 5, ingredientName = "Broccoli", unit = "cup", baseUnit = BaseUnit.GRAM)

    private fun broccoliForm(prompt: UnitPrompt?, answers: Map<UnitKey, String> = emptyMap()) = RecipeFormUiState(
        form = RecipeFormFields(
            lines = listOf(IngredientLineRow(0, "1 cup broccoli", link = LineLink(5, "Broccoli"), unitPrompt = prompt)),
        ),
        isDirty = true,
        unitAnswers = answers,
    )

    private fun unitField(prompt: String = "How many grams is 1 cup of Broccoli?") =
        composeRule.onNodeWithContentDescription(prompt)

    @Test
    fun `a row that can't convert its unit asks for the equivalent, with the answer so far`() {
        show(broccoliForm(cupOfBroccoli, mapOf(cupOfBroccoli.key to "90")))

        composeRule.onNodeWithText("Broccoli is tracked in grams. Save an equivalent for future recipes:").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 cup ≈").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("g").performScrollTo().assertIsDisplayed()
        unitField().assertTextContains("90")
    }

    @Test
    fun `typing an answer calls through with the prompt's key`() {
        show(broccoliForm(cupOfBroccoli))

        unitField().performTextReplacement("120")

        assertEquals(listOf(cupOfBroccoli.key to "120"), unitAnswers)
    }

    @Test
    fun `a counted ingredient's prompt names its each unit`() {
        val dozen = UnitPrompt(ingredientId = 6, ingredientName = "Egg", unit = "dozen", baseUnit = BaseUnit.EACH, eachUnitName = "egg")
        show(broccoliForm(dozen))

        composeRule.onNodeWithText("Egg is tracked by count. Save an equivalent for future recipes:").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 dozen ≈").performScrollTo().assertIsDisplayed()
        unitField("How many egg is 1 dozen of Egg?").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a weight of a counted ingredient asks how much one item weighs`() {
        val grams = UnitPrompt(ingredientId = 8, ingredientName = "Canned kidney beans", unit = "g", baseUnit = BaseUnit.EACH, eachUnitName = "can")
        show(broccoliForm(grams, mapOf(grams.key to "400")))

        composeRule.onNodeWithText("Canned kidney beans is tracked by count. Save an equivalent for future recipes:")
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 can ≈").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("g").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 g ≈").assertDoesNotExist()
        unitField("How many g is 1 can of Canned kidney beans?").performScrollTo().assertTextContains("400")
    }

    @Test
    fun `a counted ingredient without an each unit asks per item`() {
        val grams = UnitPrompt(ingredientId = 9, ingredientName = "Dumplings", unit = "g", baseUnit = BaseUnit.EACH)
        show(broccoliForm(grams))

        composeRule.onNodeWithText("1 item ≈").performScrollTo().assertIsDisplayed()
        unitField("How many g is 1 item of Dumplings?").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a row without a unit asks what one whole item weighs`() {
        val whole = UnitPrompt(ingredientId = 5, ingredientName = "Broccoli", unit = "each", baseUnit = BaseUnit.GRAM)
        show(broccoliForm(whole, mapOf(whole.key to "300")))

        composeRule.onNodeWithText("Broccoli is tracked in grams. Save an equivalent for future recipes:").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 broccoli ≈").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("g").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 each ≈").assertDoesNotExist()
        unitField("How many grams is 1 broccoli?").performScrollTo().assertTextContains("300")

        unitField("How many grams is 1 broccoli?").performTextReplacement("350")
        assertEquals(listOf(whole.key to "350"), unitAnswers)
    }

    @Test
    fun `a row whose unit converts asks nothing`() {
        show(broccoliForm(prompt = null))

        composeRule.onNodeWithText("1 cup ≈").assertDoesNotExist()
    }

    // ---- Steps ---------------------------------------------------------------------------

    private fun withSteps(vararg texts: String) = RecipeFormUiState(
        form = RecipeFormFields(steps = texts.mapIndexed { i, text -> StepRow(i.toLong(), text) }),
    )

    private fun reorderHandle(number: Int) =
        composeRule.onNodeWithContentDescription(context.getString(R.string.recipe_step_reorder, number))

    private fun SemanticsNodeInteraction.actionLabels(): List<String?> =
        fetchSemanticsNode().config.getOrElse(SemanticsActions.CustomActions) { emptyList() }.map { it.label }

    private fun SemanticsNodeInteraction.performCustomAction(label: String) {
        val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
        composeRule.runOnUiThread { action.action() }
    }

    @Test
    fun `an empty form shows the Steps section with Add step`() {
        show(untouched)

        composeRule.onNodeWithText(string(R.string.recipe_form_steps).uppercase()).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_add_step)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `steps are numbered in order`() {
        show(withSteps("Season", "Sear"))

        composeRule.onNodeWithText("Season").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Step 1").assertExists()
        composeRule.onNodeWithText("Step 2").assertExists()
    }

    @Test
    fun `typing, adding and removing steps call through`() {
        show(withSteps("Season", "Sear"))

        composeRule.onNodeWithText("Sear").performScrollTo().performTextReplacement("Sear hard")
        composeRule.onNodeWithContentDescription("Remove step 1").performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.recipe_form_add_step)).performScrollTo().performClick()

        assertEquals(listOf(1L to "Sear hard"), stepChanges)
        assertEquals(listOf(0L), removedSteps)
        assertEquals(1, addedSteps)
    }

    @Test
    fun `the step asked for takes focus, once`() {
        show(withSteps("Season", "Sear").copy(focusStepId = 1))
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Sear").assertIsFocused()
        composeRule.onNodeWithText("Season").assertIsNotFocused()
        assertEquals(1, stepsFocused)
    }

    @Test
    fun `each step offers Move up and Move down where it can move`() {
        show(withSteps("Season", "Sear", "Rest"))
        val up = string(R.string.recipe_step_move_up)
        val down = string(R.string.recipe_step_move_down)

        assertEquals(listOf(down), reorderHandle(1).actionLabels())
        assertEquals(listOf(up, down), reorderHandle(2).actionLabels())
        assertEquals(listOf(up), reorderHandle(3).actionLabels())
        // The field offers them too, for whoever reaches the step there.
        assertEquals(listOf(up, down), composeRule.onNodeWithText("Sear").actionLabels())
    }

    @Test
    fun `Move up and Move down call through with the new index`() {
        show(withSteps("Season", "Sear", "Rest"))

        reorderHandle(2).performCustomAction(string(R.string.recipe_step_move_up))
        reorderHandle(2).performCustomAction(string(R.string.recipe_step_move_down))

        assertEquals(listOf(1L to 0, 1L to 2), stepMoves)
    }

    @Test
    fun `dragging a step's handle down past the next step moves it there`() {
        show(withSteps("Season", "Sear", "Rest"))
        reorderHandle(1).performScrollTo()

        reorderHandle(1).performTouchInput {
            down(center)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 1f))
            repeat(10) { moveBy(Offset(0f, height * 0.2f)) }
            up()
        }

        assertEquals(0L to 1, stepMoves.firstOrNull())
    }

    @Test
    fun `Save calls through`() {
        show(untouched)
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()
        assertEquals(1, saves)
    }

    @Test
    fun `Save is disabled while a save is running`() {
        show(untouched.copy(isSaving = true))

        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `closing an untouched form leaves without asking`() {
        show(untouched)

        closeButton().performClick()

        discardDialog().assertDoesNotExist()
        assertEquals(1, closes)
    }

    @Test
    fun `system back on an untouched form leaves without asking`() {
        // Added before the screen's own handler, so it only sees back if the screen lets it through.
        var activityBacks = 0
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.addCallback(
                object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        activityBacks++
                    }
                },
            )
        }
        show(untouched)

        systemBack()

        discardDialog().assertDoesNotExist()
        assertEquals(1, activityBacks)
    }

    @Test
    fun `closing an edited form asks first, and Discard leaves`() {
        show(edited)

        closeButton().performClick()
        composeRule.onNodeWithText(string(R.string.discard_changes_title)).assertIsDisplayed()
        assertEquals(0, closes)

        composeRule.onNodeWithText(string(R.string.action_discard)).performClick()

        discardDialog().assertDoesNotExist()
        assertEquals(1, closes)
    }

    @Test
    fun `system back on an edited form asks first, and Keep editing stays`() {
        show(edited)

        systemBack()
        composeRule.onNodeWithText(string(R.string.discard_changes_title)).assertIsDisplayed()

        composeRule.onNodeWithText(string(R.string.action_keep_editing)).performClick()

        discardDialog().assertDoesNotExist()
        assertEquals(0, closes)
    }

    @Test
    fun `back after a save closes without asking`() {
        var activityBacks = 0
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.addCallback(
                object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        activityBacks++
                    }
                },
            )
        }
        show(edited.copy(savedId = 3))

        systemBack()

        discardDialog().assertDoesNotExist()
        assertEquals(1, activityBacks)
    }

    // ---- Cuisine, main protein and tags ----

    private fun string(id: Int, arg: String) = context.getString(id, arg)

    private val tagged = RecipeFormUiState(
        form = RecipeFormFields(cuisines = listOf("Thai"), tags = listOf("spicy")),
        suggestedProtein = Protein.BEEF,
        tagQuery = "wee",
        tagSuggestions = listOf("weeknight"),
    )

    @Test
    fun `a main shows its suggested main protein and no suits`() {
        show(tagged)

        composeRule.onNodeWithText(string(R.string.protein_beef)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_main_protein_suggested)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_suits)).assertDoesNotExist()
    }

    @Test
    fun `a picked main protein offers the suggestion back`() {
        show(tagged.copy(form = tagged.form.copy(mainProtein = Protein.LAMB)))

        composeRule.onNodeWithText(string(R.string.protein_lamb)).performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.recipe_form_main_protein_use_suggestion, string(R.string.protein_beef)))
            .performClick()
        assertEquals(listOf<Protein?>(null), proteinChanges)
    }

    @Test
    fun `a rub shows suits instead of a main protein`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.SPICE_RUB, suits = setOf(Protein.PORK))))

        composeRule.onNodeWithText(string(R.string.recipe_form_main_protein)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.protein_pork)).performScrollTo().assertIsSelected()
        composeRule.onNodeWithText(string(R.string.protein_vegetables)).performScrollTo().performClick()
        assertEquals(listOf(Protein.VEGETABLES), toggledSuits)
    }

    @Test
    fun `a snack shows leftovers days but no main protein, suits or seasoning`() {
        show(RecipeFormUiState(form = RecipeFormFields(type = RecipeType.SNACK, leftoversKeepDays = "4")))

        composeRule.onNodeWithText(string(R.string.recipe_form_leftovers_keep)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_main_protein)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_suits)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_seasoning)).assertDoesNotExist()
    }

    @Test
    fun `picked cuisines and tags show as chips that remove themselves`() {
        show(tagged)

        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_remove_chip, "Thai")).performScrollTo().performClick()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_remove_chip, "spicy")).performScrollTo().performClick()
        assertEquals(listOf("Thai"), removedCuisines)
        assertEquals(listOf("spicy"), removedTags)
    }

    @Test
    fun `a tag suggestion adds that tag`() {
        show(tagged)

        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_add_tag_suggestion, "weeknight")).performScrollTo().performClick()
        assertEquals(listOf("weeknight"), addedTags)
    }

    @Test
    fun `the cuisine sheet lists every cuisine and the user's own`() {
        show(
            tagged.copy(
                form = tagged.form.copy(cuisines = listOf("Thai", "Sichuan")),
                allCuisines = listOf(Cuisine(1, "Italian", true), Cuisine(2, "Thai", true)),
                cuisineSheetOpen = true,
            ),
        )

        composeRule.onNodeWithText("Italian").assertIsNotSelected().performClick()
        composeRule.onAllNodesWithText("Sichuan").assertCountEquals(2)
        composeRule.onNodeWithText(string(R.string.recipe_cuisine_own)).performTextReplacement("Nonna's")
        composeRule.onNodeWithContentDescription(string(R.string.recipe_cuisine_own_add, "Nonna's")).performClick()
        assertEquals(listOf("Italian"), toggledCuisines)
        assertEquals(listOf("Nonna's"), addedCuisines)
    }

    @Test
    fun `Add cuisine opens the sheet`() {
        show(tagged)

        composeRule.onNodeWithText(string(R.string.recipe_form_add_cuisine)).performScrollTo().performClick()
        assertEquals(1, cuisineSheetsOpened)
    }

    @Test
    fun `Add photo offers the gallery and the camera`() {
        show(untouched)

        composeRule.onNodeWithText(string(R.string.recipe_form_add_photo)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_form_photo_camera)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_photo_gallery)).performClick()
        assertEquals(1, galleryOpens)

        composeRule.onNodeWithText(string(R.string.recipe_form_add_photo)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_form_photo_camera)).performClick()
        assertEquals(1, cameraOpens)
    }

    @Test
    fun `without a camera only the gallery is offered`() {
        show(untouched, canTakePhoto = false)

        composeRule.onNodeWithText(string(R.string.recipe_form_add_photo)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_form_photo_gallery)).assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_form_photo_camera)).assertCountEquals(0)
    }

    @Test
    fun `with a photo, Replace opens the menu and Remove removes it`() {
        show(RecipeFormUiState(form = RecipeFormFields(photoPath = "/missing/photo.jpg"), isDirty = true))

        composeRule.onAllNodesWithText(string(R.string.recipe_form_add_photo)).assertCountEquals(0)
        composeRule.onNodeWithText(string(R.string.recipe_form_photo_replace)).performClick()
        composeRule.onNodeWithText(string(R.string.recipe_form_photo_gallery)).performClick()
        assertEquals(1, galleryOpens)

        composeRule.onNodeWithText(string(R.string.recipe_form_photo_remove)).performClick()
        assertEquals(1, photoRemovals)
    }

    @Test
    fun `an import in progress shows instead of the photo`() {
        show(RecipeFormUiState(photoImporting = true))

        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_photo_loading)).assertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.recipe_form_add_photo)).assertCountEquals(0)
    }

    // ---- Imports -----------------------------------------------------------------------------

    /** Two imported lines: "2 tbsp olive oil" linked to Olive oil and flagged, "salt" unflagged. */
    private fun imported(unconfirmed: List<Int> = emptyList()): RecipeFormUiState {
        val state = withLines("2 tbsp olive oil", "salt")
        return state.copy(
            form = state.form.copy(
                lines = listOf(
                    state.form.lines[0].copy(link = LineLink(2, "Olive oil"), needsConfirm = true),
                    state.form.lines[1].copy(link = LineLink(3, "Salt")),
                ),
            ),
            importedFrom = "bbcgoodfood.com",
            unconfirmedLines = unconfirmed,
        )
    }

    @Test
    fun `an import shows the site it came from`() {
        show(imported())

        composeRule.onNodeWithText("Imported from bbcgoodfood.com").assertIsDisplayed()
    }

    @Test
    fun `a line to check offers Looks right`() {
        show(imported())

        composeRule.onAllNodesWithText(string(R.string.recipe_line_check)).assertCountEquals(1)
        composeRule.onNodeWithText(string(R.string.recipe_line_looks_right)).performScrollTo().performClick()

        composeRule.runOnIdle { assertEquals(listOf(0L), confirmedLines) }
    }

    // ---- Read from photos (#17) -----------------------------------------------------------------

    @Test
    fun `fields AI was unsure of are highlighted for a check against the photo`() {
        show(
            RecipeFormUiState(
                form = RecipeFormFields(name = "Stew", servings = "4", steps = listOf(StepRow(0, "Simmer."))),
                unsureFields = setOf(UnsureField.NAME, UnsureField.TIMES, UnsureField.STEPS),
            ),
        )

        composeRule.onNodeWithText(string(R.string.recipe_form_unsure)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_unsure_numbers)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_unsure_steps)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `nothing is highlighted when AI was sure`() {
        show(RecipeFormUiState(form = RecipeFormFields(name = "Stew")))

        composeRule.onNodeWithText(string(R.string.recipe_form_unsure)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_unsure_numbers)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_form_photos_hint)).assertDoesNotExist()
    }

    @Test
    fun `a line AI was unsure of asks for a check against the photo`() {
        val state = imported()
        show(state.copy(form = state.form.copy(lines = listOf(state.form.lines[0].copy(unsureText = true), state.form.lines[1]))))

        composeRule.onNodeWithText(string(R.string.recipe_line_unsure)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_line_check)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.recipe_line_looks_right)).performScrollTo().performClick()

        composeRule.runOnIdle { assertEquals(listOf(0L), confirmedLines) }
    }

    @Test
    fun `the photos open full screen and one can be used as the recipe photo`() {
        show(RecipeFormUiState(pages = listOf(byteArrayOf(1), byteArrayOf(2))))

        composeRule.onNodeWithText(string(R.string.recipe_form_photos_hint)).performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithTag(IMPORT_PHOTO_TAG).assertCountEquals(2)
        composeRule.onAllNodesWithTag(IMPORT_PHOTO_TAG)[1].performClick()
        composeRule.onNodeWithTag(IMPORT_PHOTO_VIEWER_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_photos_use)).performClick()

        composeRule.onNodeWithTag(IMPORT_PHOTO_VIEWER_TAG).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(listOf(1), pagesUsed) }
    }

    @Test
    fun `a line Save found unchecked is an error and is scrolled to`() {
        show(imported(unconfirmed = listOf(0)).copy(scrollToLineId = 0))

        composeRule.onNodeWithText(string(R.string.recipe_line_unconfirmed)).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, linesScrolled) }
    }

    @Test
    fun `a duplicate import asks before saving`() {
        show(imported().copy(duplicateOf = RecipeSummary(9, "Garlic pasta", RecipeType.MAIN)))

        composeRule.onNodeWithText(string(R.string.recipe_form_duplicate_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_form_duplicate_save)).performClick()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        composeRule.runOnIdle {
            assertEquals(1, saveAnyways)
            assertEquals(1, duplicateDismissals)
        }
    }

    @Test
    fun `an expired import says to share again and can't be saved`() {
        show(RecipeFormUiState(importExpired = true))

        composeRule.onNodeWithText(string(R.string.recipe_form_import_expired)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }
}
