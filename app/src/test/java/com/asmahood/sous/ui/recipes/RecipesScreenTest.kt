package com.asmahood.sous.ui.recipes

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

// A phone-sized screen, so the filter chips leave room for the cards.
@Config(qualifiers = "en-w411dp-h891dp")
@RunWith(SousTestRunner::class)
class RecipesScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val opened = mutableListOf<Long>()
    private val queries = mutableListOf<String>()
    private var newRecipeTaps = 0
    private var catalogTaps = 0
    private var composeTaps = 0
    private val sorts = mutableListOf<RecipeSort>()
    private val filterChanges = mutableListOf<RecipeFilters>()

    private val suggested = mutableListOf<SeasoningKind>()

    private var photoImports = 0

    private fun show(
        state: RecipesUiState,
        composable: Boolean = true,
        canSuggestRub: Boolean = false,
        canImportPhotos: Boolean = false,
    ) {
        composeRule.setContent {
            SousTheme {
                RecipesScreen(
                    state = state,
                    onQueryChange = { queries += it },
                    onSortChange = { sorts += it },
                    onFiltersChange = { filterChanges += it },
                    onOpenCatalog = { catalogTaps++ },
                    onNewRecipe = { newRecipeTaps++ },
                    onOpenRecipe = { opened += it },
                    onComposeMeal = if (composable) ({ composeTaps++ }) else null,
                    canSuggestRub = canSuggestRub,
                    onSuggestRub = { suggested += it },
                    canImportPhotos = canImportPhotos,
                    onImportPhotos = { photoImports++ },
                )
            }
        }
    }

    private fun library(rows: List<RecipeRow>, query: String = "") =
        RecipesUiState(isLoaded = true, query = query, hasRecipes = true, recipes = rows)

    private val rows = listOf(
        RecipeRow(2, "Baked beans", RecipeType.SIDE, totalMinutes = 40, bucket = Bucket.ALMOST),
        RecipeRow(
            1,
            "Garlic chicken",
            RecipeType.MAIN,
            cuisines = listOf("Italian", "Mexican"),
            totalMinutes = 75,
            bucket = Bucket.READY,
            latestRating = Rating.UP,
        ),
        RecipeRow(3, "Smoky rub", RecipeType.SPICE_RUB, bucket = Bucket.NEEDS_SHOPPING),
        RecipeRow(4, "Teriyaki marinade", RecipeType.MARINADE),
    )

    private fun text(id: Int) = context.getString(id)

    @Test
    fun `no recipes shows the empty state without a search box`() {
        show(RecipesUiState(isLoaded = true))

        composeRule.onNodeWithText(text(R.string.recipes_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.recipes_empty_body)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.recipes_search_hint)).assertDoesNotExist()
    }

    @Test
    fun `the empty state's button adds the first recipe`() {
        show(RecipesUiState(isLoaded = true))

        composeRule.onNodeWithText(text(R.string.recipes_add_first)).performClick()

        assertEquals(1, newRecipeTaps)
    }

    @Test
    fun `the empty state waits for the list to load`() {
        show(RecipesUiState(isLoaded = false))

        composeRule.onNodeWithText(text(R.string.recipes_empty_title)).assertDoesNotExist()
    }

    @Test
    fun `each card shows its name, type, cuisines and total time`() {
        show(library(rows))

        composeRule.onNodeWithText("Garlic chicken").assertIsDisplayed()
        composeRule.onNodeWithText("Main · Italian, Mexican · 1 h 15 min", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Side · 40 min", useUnmergedTree = true).assertIsDisplayed()
        // The lower cards may sit below the test screen's fold (and the lazy list skips the last).
        composeRule.onNodeWithText(text(R.string.recipe_type_spice_rub), useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(text(R.string.recipes_empty_title)).assertDoesNotExist()
    }

    @Test
    fun `each card shows its bucket badge`() {
        show(library(rows))

        listOf(R.string.recipes_badge_ready, R.string.recipes_badge_almost, R.string.recipes_badge_needs_shopping).forEach {
            composeRule.onNodeWithText(text(it), useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun `no badge until the recipe is matched`() {
        show(library(listOf(RecipeRow(4, "Teriyaki marinade", RecipeType.MARINADE))))

        listOf(R.string.recipes_badge_ready, R.string.recipes_badge_almost, R.string.recipes_badge_needs_shopping).forEach {
            composeRule.onNodeWithText(text(it), useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun `the latest rating shows only when there is one`() {
        show(library(rows))

        composeRule.onNodeWithText(text(R.string.rating_up), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.rating_meh), useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.rating_down), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `each card shows its nutrition badges`() {
        show(
            library(
                listOf(
                    RecipeRow(2, "Baked beans", RecipeType.SIDE, badges = listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.CAUTION_SODIUM)),
                    RecipeRow(1, "Garlic chicken", RecipeType.MAIN, badges = listOf(NutritionBadge.HIGH_PROTEIN)),
                    RecipeRow(3, "Smoky rub", RecipeType.SPICE_RUB),
                ),
            ),
        )

        listOf(
            R.string.nutrition_badge_high_fibre,
            R.string.nutrition_badge_caution_sodium,
            R.string.nutrition_badge_high_protein,
        ).forEach { composeRule.onNodeWithText(text(it), useUnmergedTree = true).assertIsDisplayed() }
        composeRule.onNodeWithText(text(R.string.nutrition_badge_high_iron), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `tapping a card opens the recipe`() {
        show(library(rows))

        composeRule.onNodeWithText("Garlic chicken", useUnmergedTree = true).performClick()

        assertEquals(listOf(1L), opened)
    }

    @Test
    fun `typing in the search box searches`() {
        show(library(rows))

        composeRule.onNodeWithText(text(R.string.recipes_search_hint)).performTextInput("chick")

        assertEquals(listOf("chick"), queries)
    }

    @Test
    fun `the clear button clears the search`() {
        show(library(rows.take(1), query = "beans"))

        composeRule.onNodeWithContentDescription(text(R.string.action_clear_search)).performClick()

        assertEquals(listOf(""), queries)
    }

    @Test
    fun `no match says so and offers to clear the search`() {
        show(library(emptyList(), query = "lasagne "))

        composeRule.onNodeWithText(context.getString(R.string.recipes_no_match, "lasagne")).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_clear_search)).performClick()

        assertEquals(listOf(""), queries)
        composeRule.onNodeWithText(text(R.string.recipes_empty_title)).assertDoesNotExist()
    }

    @Test
    fun `the New recipe button starts a new recipe`() {
        show(library(rows))

        // The extended FAB keeps its label out of the merged tree, so click the label itself.
        composeRule.onNodeWithText(text(R.string.action_new_recipe), useUnmergedTree = true).performClick()

        assertEquals(1, newRecipeTaps)
    }

    @Test
    fun `the catalog icon opens the catalog`() {
        show(RecipesUiState(isLoaded = true))

        composeRule.onNodeWithContentDescription(text(R.string.action_open_catalog)).performClick()

        assertEquals(1, catalogTaps)
    }

    @Test
    fun `the compose icon opens Compose a meal`() {
        show(RecipesUiState(isLoaded = true))

        composeRule.onNodeWithContentDescription(text(R.string.compose_meal_entry)).performClick()

        assertEquals(1, composeTaps)
    }

    @Test
    fun `without onComposeMeal there's no compose icon`() {
        show(RecipesUiState(isLoaded = true), composable = false)

        composeRule.onNodeWithContentDescription(text(R.string.compose_meal_entry)).assertDoesNotExist()
    }

    // ---- filters and sort ------------------------------------------------------

    private val options = RecipeFilterOptions(
        cuisines = listOf(NamedOption(1, "Italian"), NamedOption(2, "Mediterranean")),
        proteins = listOf(Protein.CHICKEN),
        tags = listOf(NamedOption(10, "Weeknight")),
    )

    private fun filtered(filters: RecipeFilters = RecipeFilters(), rows: List<RecipeRow> = this.rows, query: String = "") =
        library(rows, query).copy(filters = filters, filterOptions = options)

    private fun chip(field: FilterField) = composeRule.onNodeWithTag(filterChipTag(field))

    @Test
    fun `the sort menu shows the current sort and picks another`() {
        show(filtered().copy(sort = RecipeSort.RATING))

        composeRule.onNodeWithContentDescription(context.getString(R.string.action_sort, text(R.string.recipes_sort_rating)))
            .performClick()
        composeRule.onNodeWithText(text(R.string.recipes_sort_least_recently_cooked)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.recipes_sort_readiness)).performClick()

        assertEquals(listOf(RecipeSort.READINESS), sorts)
    }

    @Test
    fun `a chip per field on offer, named for the field when unset`() {
        show(filtered())

        chip(FilterField.TYPE).assertTextContains(text(R.string.recipes_filter_type)).assertIsNotSelected()
        chip(FilterField.CUISINE).assertTextContains(text(R.string.recipes_filter_cuisine))
        chip(FilterField.PROTEIN).assertExists()
        chip(FilterField.TAG).assertExists()
        chip(FilterField.MAX_TIME).assertTextContains(text(R.string.recipes_filter_max_time))
        composeRule.onNodeWithText(text(R.string.recipes_filter_clear_all)).assertDoesNotExist()
    }

    @Test
    fun `fields with nothing to pick have no chip`() {
        show(library(rows))

        chip(FilterField.TYPE).assertExists()
        chip(FilterField.MAX_TIME).assertExists()
        chip(FilterField.CUISINE).assertDoesNotExist()
        chip(FilterField.PROTEIN).assertDoesNotExist()
        chip(FilterField.TAG).assertDoesNotExist()
    }

    @Test
    fun `a set field's chip shows its choice`() {
        show(filtered(RecipeFilters(cuisineIds = setOf(1, 2), types = setOf(RecipeType.SIDE), maxMinutes = 30)))

        chip(FilterField.CUISINE).assertTextContains("Italian +1").assertIsSelected()
        chip(FilterField.TYPE).assertTextContains(text(R.string.recipe_type_side)).assertIsSelected()
        chip(FilterField.MAX_TIME).assertTextContains(context.getString(R.string.recipes_filter_up_to, "30 min"))
        chip(FilterField.TAG).assertIsNotSelected()
    }

    @Test
    fun `set fields lead the chip row, after clear all`() {
        show(filtered(RecipeFilters(maxMinutes = 30)))

        val clearAllRight = composeRule.onNodeWithText(text(R.string.recipes_filter_clear_all)).fetchSemanticsNode().boundsInRoot.right
        val maxTimeLeft = chip(FilterField.MAX_TIME).fetchSemanticsNode().boundsInRoot.left
        val typeLeft = chip(FilterField.TYPE).fetchSemanticsNode().boundsInRoot.left
        assertTrue(clearAllRight <= maxTimeLeft)
        assertTrue(maxTimeLeft < typeLeft)
        chip(FilterField.MAX_TIME).assertIsDisplayed()
    }

    @Test
    fun `a chip opens its field's sheet and taps change the filters`() {
        show(filtered(RecipeFilters(cuisineIds = setOf(1)), rows = rows.take(2)))

        chip(FilterField.CUISINE).performScrollTo().performClick()

        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.recipes_filter_count, 2, 2)).assertIsDisplayed()
        composeRule.onNodeWithText("Mediterranean").performClick()
        assertEquals(listOf(RecipeFilters(cuisineIds = setOf(1, 2))), filterChanges)

        composeRule.onNodeWithText(text(R.string.recipes_filter_clear)).performClick()
        assertEquals(RecipeFilters(), filterChanges.last())
    }

    @Test
    fun `the type sheet offers Glaze and Dressing, and a chosen one shows on its chip`() {
        show(filtered(RecipeFilters(types = setOf(RecipeType.GLAZE)), rows = rows.take(2)))

        chip(FilterField.TYPE).assertTextContains(text(R.string.recipe_type_glaze)).assertIsSelected()
        chip(FilterField.TYPE).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.recipe_type_dressing)).performClick()

        assertEquals(listOf(RecipeFilters(types = setOf(RecipeType.GLAZE, RecipeType.DRESSING))), filterChanges)
    }

    @Test
    fun `the type sheet offers Sauce (#388)`() {
        show(filtered(RecipeFilters(), rows = rows.take(2)))

        chip(FilterField.TYPE).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.recipe_type_sauce)).performClick()

        assertEquals(listOf(RecipeFilters(types = setOf(RecipeType.SAUCE))), filterChanges)
    }

    @Test
    fun `the max time sheet picks one limit`() {
        show(filtered(RecipeFilters(maxMinutes = 30)))

        chip(FilterField.MAX_TIME).performScrollTo().performClick()
        composeRule.onNodeWithText("45 min").performClick()
        composeRule.onNodeWithText(text(R.string.recipes_filter_any_time)).performClick()

        assertEquals(listOf(RecipeFilters(maxMinutes = 45), RecipeFilters()), filterChanges)
    }

    @Test
    fun `clear all clears every filter`() {
        show(filtered(RecipeFilters(types = setOf(RecipeType.MAIN), tagIds = setOf(10))))

        composeRule.onNodeWithText(text(R.string.recipes_filter_clear_all)).performClick()

        assertEquals(listOf(RecipeFilters()), filterChanges)
    }

    @Test
    fun `no match with filters offers to clear them`() {
        show(filtered(RecipeFilters(types = setOf(RecipeType.MARINADE)), rows = emptyList()))

        composeRule.onNodeWithText(text(R.string.recipes_no_filter_match)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_clear_search)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.action_clear_filters)).performClick()

        assertEquals(listOf(RecipeFilters()), filterChanges)
    }

    @Test
    fun `no match with a search and filters offers to clear both`() {
        show(filtered(RecipeFilters(types = setOf(RecipeType.MARINADE)), rows = emptyList(), query = "pho"))

        composeRule.onNodeWithText(context.getString(R.string.recipes_no_match, "pho")).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_clear_search)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.action_clear_filters)).assertIsDisplayed()
    }

    // ---- nutrition filter (#68 AC1) ------------------------------------------

    @Test
    fun `the Nutrition chip is always offered, named for the field when unset`() {
        show(library(rows))

        chip(FilterField.NUTRITION).assertTextContains(text(R.string.recipes_filter_nutrition)).assertIsNotSelected()
    }

    @Test
    fun `the Nutrition chip shows the first pick and how many more`() {
        show(
            filtered(
                RecipeFilters(
                    nutrition = NutritionFilter(
                        highIn = setOf(NutritionBadge.HIGH_IRON, NutritionBadge.HIGH_FIBRE),
                        exclude = setOf(NutritionBadge.CAUTION_SODIUM),
                    ),
                ),
            ),
        )

        chip(FilterField.NUTRITION).assertTextContains("High in fibre +2").assertIsSelected()
    }

    @Test
    fun `an excluded caution alone reads as No`() {
        show(filtered(RecipeFilters(nutrition = NutritionFilter(exclude = setOf(NutritionBadge.CAUTION_SODIUM)))))

        chip(FilterField.NUTRITION).assertTextContains(text(R.string.recipes_nutrition_no_sodium)).assertIsSelected()
    }

    @Test
    fun `the Nutrition sheet picks High in and caution badges and keeps the other filters`() {
        val start = RecipeFilters(
            types = setOf(RecipeType.MAIN),
            nutrition = NutritionFilter(highIn = setOf(NutritionBadge.HIGH_FIBRE)),
        )
        show(filtered(start, rows = rows.take(2)))

        chip(FilterField.NUTRITION).performScrollTo().performClick()

        composeRule.onNodeWithText(text(R.string.recipes_nutrition_high_in)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.recipes_nutrition_exclude)).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.recipes_filter_count, 2, 2)).assertIsDisplayed()
        composeRule.onNodeWithTag(nutritionChoiceTag(NutritionBadge.HIGH_FIBRE)).assertIsSelected()
        composeRule.onNodeWithTag(nutritionChoiceTag(NutritionBadge.CAUTION_SODIUM)).assertIsNotSelected()

        composeRule.onNodeWithTag(nutritionChoiceTag(NutritionBadge.CAUTION_SODIUM)).performClick()
        assertEquals(
            start.copy(
                nutrition = NutritionFilter(
                    highIn = setOf(NutritionBadge.HIGH_FIBRE),
                    exclude = setOf(NutritionBadge.CAUTION_SODIUM),
                ),
            ),
            filterChanges.last(),
        )

        composeRule.onNodeWithTag(nutritionChoiceTag(NutritionBadge.HIGH_FIBRE)).performClick()
        assertEquals(start.copy(nutrition = NutritionFilter()), filterChanges.last())

        composeRule.onNodeWithText(text(R.string.recipes_filter_clear)).performClick()
        assertEquals(start.copy(nutrition = NutritionFilter()), filterChanges.last())
    }

    @Test
    fun `the empty library has no filters or sort`() {
        show(RecipesUiState(isLoaded = true))

        chip(FilterField.TYPE).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(context.getString(R.string.action_sort, text(R.string.recipes_sort_name)))
            .assertDoesNotExist()
    }

    // ---- Suggest a rub or marinade from the library (#51 AC1) ----

    @Test
    fun `the list filtered to spice rubs offers Suggest a rub, even with none yet`() {
        show(filtered(RecipeFilters(types = setOf(RecipeType.SPICE_RUB)), rows = emptyList()), canSuggestRub = true)

        composeRule.onNodeWithText(text(R.string.recipe_ai_rub_entry_rub)).performClick()

        assertEquals(listOf(SeasoningKind.RUB), suggested)
    }

    @Test
    fun `the list filtered to marinades offers Suggest a marinade`() {
        show(filtered(RecipeFilters(types = setOf(RecipeType.MARINADE))), canSuggestRub = true)

        composeRule.onNodeWithText(text(R.string.recipe_ai_rub_entry_marinade)).performClick()

        assertEquals(listOf(SeasoningKind.MARINADE), suggested)
    }

    @Test
    fun `the list filtered to glazes, dressings or sauces offers Suggest a glaze, a dressing or a sauce (#367, #390)`() {
        var filters by mutableStateOf(RecipeFilters(types = setOf(RecipeType.GLAZE)))
        composeRule.setContent {
            SousTheme {
                RecipesScreen(
                    state = filtered(filters),
                    onQueryChange = {},
                    onSortChange = {},
                    onFiltersChange = {},
                    onOpenCatalog = {},
                    onNewRecipe = {},
                    onOpenRecipe = {},
                    canSuggestRub = true,
                    onSuggestRub = { suggested += it },
                )
            }
        }
        composeRule.onNodeWithText(text(R.string.recipe_ai_rub_entry_glaze)).performClick()
        filters = RecipeFilters(types = setOf(RecipeType.DRESSING))
        composeRule.onNodeWithText(text(R.string.recipe_ai_rub_entry_dressing)).performClick()
        filters = RecipeFilters(types = setOf(RecipeType.SAUCE))
        composeRule.onNodeWithText(text(R.string.recipe_ai_rub_entry_sauce)).performClick()

        assertEquals(listOf(SeasoningKind.GLAZE, SeasoningKind.DRESSING, SeasoningKind.SAUCE), suggested)
    }

    @Test
    fun `other filters, both seasoning types, or no AI offer no Suggest`() {
        var filters by mutableStateOf(RecipeFilters(types = setOf(RecipeType.MAIN)))
        var ai by mutableStateOf(true)
        composeRule.setContent {
            SousTheme {
                RecipesScreen(
                    state = filtered(filters),
                    onQueryChange = {},
                    onSortChange = {},
                    onFiltersChange = {},
                    onOpenCatalog = {},
                    onNewRecipe = {},
                    onOpenRecipe = {},
                    canSuggestRub = ai,
                )
            }
        }
        val entries = hasText(text(R.string.recipe_ai_rub_entry_rub)) or hasText(text(R.string.recipe_ai_rub_entry_marinade))
        composeRule.onNode(entries).assertDoesNotExist()

        filters = RecipeFilters(types = setOf(RecipeType.SPICE_RUB, RecipeType.MARINADE))
        composeRule.onNode(entries).assertDoesNotExist()

        filters = RecipeFilters(types = setOf(RecipeType.SPICE_RUB))
        ai = false
        composeRule.onNode(entries).assertDoesNotExist()
    }

    // ---- Suggest something new from an ingredient search (#49 AC1) ----

    private fun showSuggestNew(state: RecipesUiState, ai: Boolean = true): MutableList<List<String>> {
        val asked = mutableListOf<List<String>>()
        composeRule.setContent {
            SousTheme {
                RecipesScreen(
                    state = state,
                    onQueryChange = {},
                    onSortChange = {},
                    onFiltersChange = {},
                    onOpenCatalog = {},
                    onNewRecipe = {},
                    onOpenRecipe = {},
                    canSuggestNew = ai,
                    onSuggestNew = { asked += it },
                )
            }
        }
        return asked
    }

    private val withIngredients = options.copy(ingredientNames = mapOf(5L to "Salsa", 6L to "Rice"))

    @Test
    fun `the list filtered to ingredients offers Suggest something new using them, even with no recipe matching`() {
        val state = library(emptyList()).copy(filters = RecipeFilters(ingredientIds = linkedSetOf(5L, 6L)), filterOptions = withIngredients)
        val asked = showSuggestNew(state)

        composeRule.onNodeWithText(text(R.string.suggest_new_entry)).performClick()

        assertEquals(listOf(listOf("Salsa", "Rice")), asked)
    }

    @Test
    fun `no ingredient filter, or no AI, offers no Suggest something new`() {
        var ai by mutableStateOf(true)
        var filters by mutableStateOf(RecipeFilters(types = setOf(RecipeType.MAIN)))
        composeRule.setContent {
            SousTheme {
                RecipesScreen(
                    state = filtered(filters).copy(filterOptions = withIngredients),
                    onQueryChange = {},
                    onSortChange = {},
                    onFiltersChange = {},
                    onOpenCatalog = {},
                    onNewRecipe = {},
                    onOpenRecipe = {},
                    canSuggestNew = ai,
                )
            }
        }
        composeRule.onNodeWithText(text(R.string.suggest_new_entry)).assertDoesNotExist()

        filters = RecipeFilters(ingredientIds = linkedSetOf(5L))
        composeRule.onNodeWithText(text(R.string.suggest_new_entry)).assertIsDisplayed()

        ai = false
        composeRule.onNodeWithText(text(R.string.suggest_new_entry)).assertDoesNotExist()
    }

    @Test
    fun `with photo import available New recipe offers typing it in or photos`() {
        show(library(rows), canImportPhotos = true)

        composeRule.onNodeWithText(text(R.string.action_new_recipe), useUnmergedTree = true).performClick()
        composeRule.onNodeWithText(text(R.string.recipes_add_from_photos)).performClick()
        assertEquals(1, photoImports)
        assertEquals(0, newRecipeTaps)

        composeRule.onNodeWithText(text(R.string.action_new_recipe), useUnmergedTree = true).performClick()
        composeRule.onNodeWithText(text(R.string.recipes_add_type_in)).performClick()
        assertEquals(1, newRecipeTaps)
    }

    @Test
    fun `the empty state's button offers photos too when it can`() {
        show(RecipesUiState(isLoaded = true), canImportPhotos = true)

        composeRule.onNodeWithText(text(R.string.recipes_add_first)).performClick()
        composeRule.onNodeWithText(text(R.string.recipes_add_from_photos)).performClick()

        assertEquals(1, photoImports)
    }

    @Test
    fun `without photo import New recipe opens the form straight away`() {
        show(library(rows))

        composeRule.onNodeWithText(text(R.string.action_new_recipe), useUnmergedTree = true).performClick()

        assertEquals(1, newRecipeTaps)
        composeRule.onNodeWithText(text(R.string.recipes_add_from_photos)).assertDoesNotExist()
    }
}
