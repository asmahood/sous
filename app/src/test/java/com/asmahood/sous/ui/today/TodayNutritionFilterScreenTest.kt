package com.asmahood.sous.ui.today

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.ui.recipes.NutritionFilter
import com.asmahood.sous.ui.recipes.nutritionChoiceTag
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Nutrition filter in What can I make's header (#68 AC3). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class TodayNutritionFilterScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val changes = mutableListOf<NutritionFilter>()

    private fun text(id: Int) = context.getString(id)

    private fun card(id: Long, name: String, bucket: Bucket) =
        RecipeCard(id, name, photoPath = null, totalMinutes = null, bucket = bucket, missing = emptyList(), caveats = emptyList())

    private fun loaded(
        nutrition: NutritionFilter = NutritionFilter(),
        ready: List<RecipeCard> = listOf(card(1, "Garlic chicken", Bucket.READY), card(2, "Salmon", Bucket.READY)),
        hiddenByNutrition: Boolean = false,
    ) = TodayUiState.Loaded(
        portions = 4,
        filter = RecipeTypeFilter.MAINS,
        sections = listOf(
            TodaySection(Bucket.READY, ready, total = ready.size, expanded = false),
            TodaySection(Bucket.ALMOST, emptyList(), total = 0, expanded = false),
            TodaySection(Bucket.NEEDS_SHOPPING, emptyList(), total = 0, expanded = false),
        ),
        nutrition = nutrition,
        hiddenByNutrition = hiddenByNutrition,
    )

    private fun show(state: TodayUiState) {
        composeRule.setContent {
            SousTheme {
                TodayScreen(
                    state = state,
                    useSoon = null,
                    onOpenUseSoon = {},
                    onFilter = {},
                    onToggleExpanded = {},
                    onOpenRecipe = {},
                    onNewRecipe = {},
                    onNutritionFilter = { changes += it },
                )
            }
        }
    }

    @Test
    fun `the chip reads Nutrition when unset`() {
        show(loaded())

        composeRule.onNodeWithTag(TODAY_NUTRITION_CHIP_TAG).assertIsDisplayed().assertIsNotSelected()
        composeRule.onNodeWithText(text(R.string.recipes_filter_nutrition)).assertIsDisplayed()
    }

    @Test
    fun `the chip shows the pick when set`() {
        show(loaded(NutritionFilter(exclude = setOf(NutritionBadge.CAUTION_SODIUM))))

        composeRule.onNodeWithTag(TODAY_NUTRITION_CHIP_TAG).assertIsSelected()
        composeRule.onNodeWithText(text(R.string.recipes_nutrition_no_sodium)).assertIsDisplayed()
    }

    @Test
    fun `the chip opens the sheet, which counts the suggestions and changes the filter`() {
        show(loaded())

        composeRule.onNodeWithTag(TODAY_NUTRITION_CHIP_TAG).performClick()

        composeRule.onNodeWithText(text(R.string.recipes_nutrition_high_in)).assertIsDisplayed()
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.recipes_filter_count, 2, 2)).assertIsDisplayed()
        composeRule.onNodeWithTag(nutritionChoiceTag(NutritionBadge.HIGH_PROTEIN)).performClick()
        assertEquals(listOf(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN))), changes)
    }

    @Test
    fun `when the filter hides every suggestion it says so and offers to clear it`() {
        show(loaded(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_FIBRE)), ready = emptyList(), hiddenByNutrition = true))

        composeRule.onNodeWithText(text(R.string.today_nutrition_hides_all)).assertIsDisplayed()
        // The sections' own empty text would wrongly blame the kitchen.
        composeRule.onNodeWithText(text(R.string.today_empty_ready)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.today_nutrition_clear)).performClick()
        assertEquals(listOf(NutritionFilter()), changes)
    }

    @Test
    fun `the sections show as usual when some suggestions are left`() {
        show(loaded(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN))))

        composeRule.onNodeWithText("Garlic chicken").assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.today_nutrition_hides_all)).assertDoesNotExist()
    }
}
