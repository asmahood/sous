package com.asmahood.sous.ui.ingredient

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.catalog.FakeCatalogRepository
import com.asmahood.sous.ui.catalog.FakeNutritionRepository
import com.asmahood.sous.ui.navigation.NewIngredient
import com.asmahood.sous.ui.navigation.NewIngredientResultEffect
import com.asmahood.sous.ui.navigation.newIngredientDestination
import com.asmahood.sous.ui.theme.SousTheme
import java.time.Duration
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The stand-in calling flow's route. */
@Serializable
internal data object Caller

/**
 * A flow that searches ingredients adds one through the picker's "Add as new" option and gets
 * it back selected, the way the recipe form, add item and grocery list will. Uses the real
 * navigation destination and screen over an in-memory repository.
 */
@RunWith(RobolectricTestRunner::class)
class NewIngredientRoundTripTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val repository = FakeCatalogRepository()

    private lateinit var navController: NavHostController

    /** What the calling screen has selected. */
    private var selected: Long? = null

    private val produce = Category(
        id = 1,
        name = "Produce",
        sortOrder = 0,
        defaultTrackingMode = TrackingMode.EXACT,
        defaultBaseUnit = BaseUnit.EACH,
        defaultLocation = Location.FRIDGE,
        defaultFridgeDays = 5,
    )
    private val greenOnion = Ingredient(
        id = 11,
        name = "Green onion",
        categoryId = produce.id,
        trackingMode = TrackingMode.EXACT,
        baseUnit = BaseUnit.EACH,
        usualLocation = Location.FRIDGE,
        shelfLifeSource = ShelfLifeSource.HEALTH_CANADA,
        seedKey = "green-onion",
    )

    @Before
    fun setUp() {
        repository.catalog.value = listOf(CategoryWithIngredients(produce, listOf(greenOnion)))
        repository.aliases.value = mapOf(greenOnion.id to listOf("scallion"))
    }

    /** A stand-in calling flow: an ingredient search for [query] with no matches. */
    private fun showCaller(query: String) {
        composeRule.setContent {
            navController = rememberNavController()
            SousTheme {
                NavHost(navController = navController, startDestination = Caller) {
                    composable<Caller> { entry ->
                        entry.NewIngredientResultEffect { selected = it }
                        Column {
                            Text("Caller")
                            IngredientPickerResults(
                                query = query,
                                results = emptyList(),
                                onPick = { selected = it },
                                onAddNew = { navController.navigate(NewIngredient(it)) },
                            )
                        }
                    }
                    newIngredientDestination(
                        navController,
                        viewModel = { viewModel { NewIngredientViewModel(createSavedStateHandle(), repository, FakeNutritionRepository()) } },
                    )
                }
            }
        }
    }

    private fun newIngredientTitle() = hasText(string(R.string.title_new_ingredient)) and isHeading()

    /**
     * Polls [condition], moving the main looper's clock on (it runs the duplicate check's
     * debounce) and letting Compose settle in between. composeRule.waitUntil doesn't render
     * frames reliably once the looper clock has jumped, so this steps explicitly.
     */
    private fun waitFor(condition: () -> Boolean) {
        repeat(50) {
            composeRule.waitForIdle()
            if (condition()) return
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        }
        throw AssertionError("condition not met after 5 s of main-looper time")
    }

    @Test
    fun `adding from the picker returns to the caller with the new ingredient selected`() {
        showCaller("dragon fruit")

        composeRule.onNodeWithText(string(R.string.picker_add_as_new, "dragon fruit")).performClick()

        composeRule.onNode(newIngredientTitle()).assertIsDisplayed()
        composeRule.onNode(hasSetTextAction() and hasText("dragon fruit")).assertIsDisplayed()

        composeRule.onNodeWithText(string(R.string.ingredient_category)).performClick()
        composeRule.onNodeWithText("Produce").performClick()
        composeRule.onNode(hasSetTextAction() and hasText(string(R.string.ingredient_each_unit_name)))
            .performScrollTo()
            .performTextInput("fruit")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()

        waitFor { selected != null }
        composeRule.onNodeWithText("Caller").assertIsDisplayed()
        val added = repository.added.single()
        assertEquals("dragon fruit", added.name)
        assertEquals(produce.id, added.categoryId)
        assertEquals("fruit", added.eachUnitName)
        assertEquals(added.id, selected)
    }

    @Test
    fun `choosing the existing ingredient for a duplicate name returns that one selected`() {
        showCaller("scallions")

        composeRule.onNodeWithText(string(R.string.picker_add_as_new, "scallions")).performClick()
        composeRule.onNode(newIngredientTitle()).assertIsDisplayed()
        val useExisting = string(R.string.new_ingredient_use_existing, "Green onion")
        waitFor { composeRule.onAllNodes(hasText(useExisting)).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText(useExisting).performClick()

        waitFor { selected != null }
        composeRule.onNodeWithText("Caller").assertIsDisplayed()
        assertEquals(greenOnion.id, selected)
        assertEquals(emptyList<Ingredient>(), repository.added)
    }

    @Test
    fun `closing New ingredient untouched returns nothing`() {
        showCaller("dragon fruit")
        composeRule.onNodeWithText(string(R.string.picker_add_as_new, "dragon fruit")).performClick()
        composeRule.onNode(newIngredientTitle()).assertIsDisplayed()

        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()

        composeRule.onNodeWithText("Caller").assertIsDisplayed()
        composeRule.onNode(newIngredientTitle()).assertDoesNotExist()
        assertNull(selected)
    }
}
