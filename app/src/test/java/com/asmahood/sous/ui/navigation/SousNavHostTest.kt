package com.asmahood.sous.ui.navigation

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsOn
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.testing.HiltTestActivity
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.testing.registerHiltTestActivity
import com.asmahood.sous.R
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.recipe.MealFixtures
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.MealType
import java.time.LocalDate
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.dao.CategoryDao
import com.asmahood.sous.data.db.dao.IngredientDao
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.data.inventory.AddItemResult
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.db.mapper.toModel
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlin.reflect.KClass
import com.asmahood.sous.di.HiltTestDispatcherRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import com.asmahood.sous.ui.theme.SousTheme
import androidx.navigation.toRoute
import com.asmahood.sous.ui.today.TODAY_TYPE_FILTER_TAG
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(SousTestRunner::class)
@Config(application = HiltTestApplication::class)
class SousNavHostTest {

    // The app's dispatchers, scope, database and settings run on this one test clock, which the
    // Compose rule drives: nothing in the app runs on a real thread (#279).
    @get:Rule(order = 0)
    val dispatcherRule = HiltTestDispatcherRule()

    @get:Rule(order = 1)
    val hiltRule = HiltAndroidRule(this)

    // An empty Hilt entry point, so the screens' Hilt ViewModels resolve and the test's nav host
    // is the only content.
    @get:Rule(order = 2)
    val registerActivity = registerHiltTestActivity()

    @get:Rule(order = 3)
    val composeRule = createAndroidComposeRule<HiltTestActivity>(effectContext = dispatcherRule.dispatcher)

    @Inject
    lateinit var categoryDao: CategoryDao

    @Inject
    lateinit var catalog: CatalogRepository

    @Inject
    lateinit var ingredientDao: IngredientDao

    @Inject
    lateinit var recipes: RecipeRepository

    @Inject
    lateinit var inventory: InventoryRepository

    @Inject
    lateinit var db: SousDatabase

    @Inject
    lateinit var kitchen: KitchenStateRepository

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun tab(tab: TopLevelTab): SemanticsMatcher = hasText(string(tab.label)) and isSelectable()

    private fun title(@StringRes id: Int): SemanticsMatcher = hasText(string(id)) and isHeading()

    private lateinit var navController: NavHostController

    /**
     * Runs [block] on the test clock (where the app's database and repositories run) and returns its
     * result. The Compose rule drives the clock while it waits, so the main thread never blocks.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> onClock(timeoutMillis: Long = 5_000, block: suspend CoroutineScope.() -> T): T {
        val result = CoroutineScope(dispatcherRule.dispatcher).async(block = block)
        composeRule.waitUntil(timeoutMillis = timeoutMillis) { result.isCompleted }
        return result.getCompleted()
    }

    @Before
    fun setUp() {
        hiltRule.inject()
        composeRule.setContent {
            navController = rememberNavController()
            SousTheme { SousNavHost(navController = navController) }
        }
    }

    @Test
    fun `starts on Today`() {
        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.TODAY)).assertIsSelected()
    }

    @Test
    fun `switching tabs shows each tab's home`() {
        TopLevelTab.entries.forEach { tab ->
            composeRule.onNode(tab(tab)).performClick()

            composeRule.onNode(title(tab.label)).assertIsDisplayed()
            composeRule.onNode(tab(tab)).assertIsSelected()
        }
    }

    @Test
    fun `catalog opens from recipes without the bottom bar and back returns to recipes`() {
        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_open_catalog)).performClick()

        composeRule.onNode(title(R.string.title_catalog)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        composeRule.onNode(title(R.string.tab_recipes)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.RECIPES)).assertIsSelected()
    }

    @Test
    fun `Settings opens from Today without the bottom bar, links to store order, and back returns to Today`() {
        composeRule.onNodeWithContentDescription(string(R.string.settings_title)).performClick()

        composeRule.onNode(title(R.string.settings_title)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithText(string(R.string.settings_store_order)).performScrollTo().performClick()
        composeRule.onNode(title(R.string.grocery_action_reorder_categories)).assertIsDisplayed()

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNode(title(R.string.settings_title)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.TODAY)).assertIsSelected()
    }

    @Test
    fun `each tab keeps its own back stack`() {
        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_open_catalog)).performClick()

        // The bar is hidden on Catalog, so switch tabs the way the bar would.
        composeRule.runOnUiThread { navController.navigateToTab(TopLevelTab.KITCHEN) }
        composeRule.onNode(title(R.string.tab_kitchen)).assertIsDisplayed()

        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        composeRule.onNode(title(R.string.title_catalog)).assertIsDisplayed()
    }

    @Test
    fun `double tapping back on catalog returns to recipes, not today`() {
        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_open_catalog)).performClick()

        // Two taps before Catalog leaves the screen, i.e. during its exit transition.
        val onBack = composeRule.onNodeWithContentDescription(string(R.string.action_back))
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        composeRule.runOnUiThread {
            onBack()
            onBack()
        }

        composeRule.onNode(title(R.string.tab_recipes)).assertIsDisplayed()
    }

    private fun openCatalog() {
        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_open_catalog)).performClick()
    }

    @Test
    fun `new ingredient button opens New ingredient and back returns to the catalog`() {
        openCatalog()

        // The extended FAB keeps its label out of the merged tree, so click the label itself.
        composeRule.onNodeWithText(string(R.string.action_new_ingredient), useUnmergedTree = true).performClick()
        composeRule.onNode(title(R.string.title_new_ingredient)).assertIsDisplayed()

        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()
        composeRule.onNode(title(R.string.title_catalog)).assertIsDisplayed()
    }

    @Test
    fun `tapping an ingredient opens its detail`() {
        onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            catalog.addIngredient(ingredient(produce, name = "Cilantro").toModel(), listOf("coriander"))
        }
        openCatalog()

        val row = hasText("Cilantro") and hasClickAction()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(row, useUnmergedTree = false).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(row).performClick()

        // The detail screen's title is the ingredient's name once it has loaded.
        val detailTitle = hasText("Cilantro") and isHeading()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(detailTitle).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(detailTitle).assertIsDisplayed()
        // The real detail screen, not the placeholder that stood in for it.
        composeRule.onNodeWithText(string(R.string.placeholder_coming_soon)).assertDoesNotExist()
        composeRule.onNode(hasText(string(R.string.ingredient_tracking).uppercase()) and isHeading()).assertExists()
        assertEquals(
            onClock { catalog.observeCatalog().first().single().ingredients.single().id },
            navController.currentBackStackEntry?.toRoute<IngredientDetail>()?.ingredientId,
        )
    }

    private fun newRecipeButton() =
        // The extended FAB keeps its label out of the merged tree, so click the label itself.
        composeRule.onNodeWithText(string(R.string.action_new_recipe), useUnmergedTree = true)

    @Test
    fun `new recipe opens the recipe form without the bottom bar and closing returns to recipes`() {
        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        newRecipeButton().performClick()

        composeRule.onNode(title(R.string.title_new_recipe)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }
        assertEquals(RecipeForm(), navController.currentBackStackEntry?.toRoute<RecipeForm>())

        // Untouched, so it closes without asking.
        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()

        composeRule.onNode(title(R.string.tab_recipes)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.RECIPES)).assertIsSelected()
    }

    @Test
    fun `with no recipes, Today's add a recipe opens a new recipe form`() {
        val add = hasText(string(R.string.today_add_recipe)) and hasClickAction()
        waitForNode(add)
        composeRule.onNode(add).performClick()

        composeRule.onNode(title(R.string.title_new_recipe)).assertIsDisplayed()
        assertEquals(RecipeForm(), navController.currentBackStackEntry?.toRoute<RecipeForm>())
    }

    @Test
    fun `tapping a suggestion on Today opens its detail and back returns to Today`() {
        val id = onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
            val draft = RecipeDraft(
                name = "Garlic chicken",
                type = RecipeType.MAIN,
                servings = 4,
                lines = listOf(IngredientLineDraft("1 bulb garlic", garlic, 1.0, "bulb")),
            )
            (recipes.createRecipe(draft) as SaveRecipeResult.Saved).id
        }
        val card = hasText("Garlic chicken") and hasClickAction()
        // The Almost card sits below the fold of the small test screen.
        scrollTodayTo(card)
        composeRule.onNode(card).performClick()

        waitForNode(hasText("Garlic chicken") and isHeading())
        // Opened with the slot it's suggested for, today's dinner, so it can say why (#32 AC3).
        val route = navController.currentBackStackEntry?.toRoute<RecipeDetail>()
        assertEquals(id, route?.recipeId)
        assertEquals(MealType.DINNER, route?.suggestedSlot?.mealType)

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        waitForNode(title(R.string.tab_today))
        composeRule.onNode(tab(TopLevelTab.TODAY)).assertIsSelected()
    }

    /** Saves "Garlic chicken", opens it from the Recipes list and waits for its detail to load; returns its id. */
    private fun openSavedRecipe(): Long {
        val id = onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
            val draft = RecipeDraft(
                name = "Garlic chicken",
                type = RecipeType.MAIN,
                servings = 4,
                lines = listOf(IngredientLineDraft("1 bulb garlic", garlic, 1.0, "bulb")),
            )
            (recipes.createRecipe(draft) as SaveRecipeResult.Saved).id
        }
        composeRule.onNode(tab(TopLevelTab.RECIPES)).performClick()
        val row = hasText("Garlic chicken") and hasClickAction()
        waitForNode(row)
        composeRule.onNode(row).performClick()
        // Matched: the garlic is missing, so it's Almost (its lines may be below the fold).
        waitForNode(hasText(string(R.string.recipe_action_add_missing)))
        return id
    }

    private fun chooseFromMenu(@StringRes item: Int) {
        composeRule.onNodeWithContentDescription(string(R.string.recipe_form_more)).performClick()
        // The menu opens in its own window, after the screen's: Add to plan is on an Almost recipe's banner too.
        composeRule.onAllNodesWithText(string(item)).onLast().performClick()
    }

    @Test
    fun `tapping a recipe opens its detail without the bottom bar`() {
        val id = openSavedRecipe()

        assertEquals(RecipeDetail(id), navController.currentBackStackEntry?.toRoute<RecipeDetail>())
        composeRule.onNode(hasText("Garlic chicken") and isHeading()).assertIsDisplayed()
        // The line as typed, not the catalog name.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("1 bulb garlic"))
        composeRule.onNodeWithText("1 bulb garlic").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_status_missing)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }
    }

    @Test
    fun `Edit opens the form, and Back returns to the detail and then the list`() {
        val id = openSavedRecipe()

        composeRule.onNodeWithContentDescription(string(R.string.recipe_action_edit)).performClick()

        waitForNode(title(R.string.title_edit_recipe))
        assertEquals(RecipeForm(id), navController.currentBackStackEntry?.toRoute<RecipeForm>())
        waitForNode(hasText("1 bulb garlic"))

        // Untouched, so it closes without asking.
        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()
        // Matched: the garlic is missing, so it's Almost (its lines may be below the fold).
        waitForNode(hasText(string(R.string.recipe_action_add_missing)))
        assertEquals(RecipeDetail(id), navController.currentBackStackEntry?.toRoute<RecipeDetail>())

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        waitForNode(title(R.string.tab_recipes))
        composeRule.onNode(tab(TopLevelTab.RECIPES)).assertIsSelected()
    }

    @Test
    fun `saving an edit returns to the detail, which shows it`() {
        openSavedRecipe()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_action_edit)).performClick()
        waitForNode(hasSetTextAction() and hasText("Garlic chicken"))

        composeRule.onNode(hasSetTextAction() and hasText("Garlic chicken")).performTextReplacement("Roast garlic chicken")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()

        waitForNode(hasText("Roast garlic chicken") and isHeading())
        assertEquals(true, navController.currentDestination?.hasRoute<RecipeDetail>())
    }

    @Test
    fun `deleting a recipe from its detail returns to the list without it`() {
        val id = openSavedRecipe()

        chooseFromMenu(R.string.recipe_action_delete)
        waitForNode(hasText(string(R.string.recipe_delete_history)))
        composeRule.onNodeWithText(string(R.string.recipe_action_delete)).performClick()

        waitForNode(title(R.string.tab_recipes))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Garlic chicken")).fetchSemanticsNodes().isEmpty()
        }
        assertNull(onClock { recipes.getRecipeDraft(id) })
    }

    @Test
    fun `duplicating opens the copy's detail in place of the original, and Back returns to the list`() {
        val id = openSavedRecipe()

        chooseFromMenu(R.string.recipe_action_duplicate)

        waitForNode(hasText("Garlic chicken (copy)") and isHeading())
        val copyId = navController.currentBackStackEntry?.toRoute<RecipeDetail>()?.recipeId
        assertNotEquals(id, copyId)

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        waitForNode(title(R.string.tab_recipes))
        waitForNode(hasText("Garlic chicken (copy)") and hasClickAction())
        composeRule.onNode(hasText("Garlic chicken") and hasClickAction()).assertExists()
    }

    private fun addItemButton() =
        // The extended FAB keeps its label out of the merged tree, so click the label itself.
        composeRule.onNodeWithText(string(R.string.kitchen_action_add_item), useUnmergedTree = true)

    /** Waits for Today's list to load, then scrolls it to [matcher], which may start below the fold. */
    private fun scrollTodayTo(matcher: SemanticsMatcher) = composeRule.waitUntil(timeoutMillis = 5_000) {
        // The list itself, not What can I make's row of type chips, which scrolls too.
        runCatching { composeRule.onNode(hasScrollAction() and !hasTestTag(TODAY_TYPE_FILTER_TAG)).performScrollToNode(matcher) }.isSuccess
    }

    private fun waitForNode(matcher: SemanticsMatcher, timeoutMillis: Long = 5_000) = composeRule.waitUntil(timeoutMillis = timeoutMillis) {
        composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `add item opens from the kitchen without the bottom bar and closing returns to the kitchen`() {
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        addItemButton().performClick()

        composeRule.onNode(title(R.string.title_add_item)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }
        assertEquals(true, navController.currentDestination?.hasRoute<AddItem>())

        // Nothing picked, so it closes without asking.
        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()

        composeRule.onNode(title(R.string.tab_kitchen)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).assertIsSelected()
    }

    @Test
    fun `a kitchen row opens its item without the bottom bar and back returns to the kitchen`() {
        val itemId = onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
            val added = inventory.addItem(InventoryAdd(garlic, Location.PANTRY, AddQuantity.Exact(2.0, null)))
            (added as AddItemResult.Added).outcome.itemId
        }
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        val row = hasText("Garlic") and hasClickAction()
        waitForNode(row)
        composeRule.onNode(row).performClick()

        assertEquals(ItemDetail(itemId), navController.currentBackStackEntry?.toRoute<ItemDetail>())
        waitForNode(hasText("Garlic") and isHeading())
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        composeRule.onNode(title(R.string.tab_kitchen)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).assertIsSelected()
    }

    @Test
    fun `used all returns to the kitchen, whose snackbar undoes it`() {
        onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
            inventory.addItem(InventoryAdd(garlic, Location.PANTRY, AddQuantity.Exact(2.0, null)))
        }
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        val row = hasText("Garlic") and hasClickAction()
        waitForNode(row)
        composeRule.onNode(row).performClick()
        val usedAll = hasText(string(R.string.item_detail_used_all)) and hasClickAction()
        waitForNode(usedAll)
        composeRule.onNode(usedAll).performScrollTo().performClick()

        // Back on the Kitchen tab without the item, offering the undo.
        // The test ingredient keeps a minimum stocked, so it also says it's running low.
        waitForNode(hasText("Used all garlic. Garlic is running low."))
        assertEquals(true, navController.currentDestination?.hasRoute<KitchenHome>())
        composeRule.waitUntil(timeoutMillis = 5_000) { composeRule.onAllNodes(row).fetchSemanticsNodes().isEmpty() }

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()

        waitForNode(row)
        composeRule.onNodeWithText("Used all garlic", substring = true).assertDoesNotExist()
    }

    @Test
    fun `throwing out all returns to the kitchen, whose snackbar undoes it`() {
        onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
            inventory.addItem(InventoryAdd(garlic, Location.PANTRY, AddQuantity.Exact(2.0, null)))
        }
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        val row = hasText("Garlic") and hasClickAction()
        waitForNode(row)
        composeRule.onNode(row).performClick()
        val thrownOut = hasText(string(R.string.item_detail_thrown_out)) and hasClickAction()
        waitForNode(thrownOut)
        composeRule.onNode(thrownOut).performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.item_detail_reason_spoiled)).performClick()
        composeRule.onNode(hasText(string(R.string.item_detail_throw_out)) and hasClickAction()).performClick()

        // Back on the Kitchen tab without the item, offering the undo.
        waitForNode(hasText("Threw out all garlic (spoiled)", substring = true))
        assertEquals(true, navController.currentDestination?.hasRoute<KitchenHome>())
        composeRule.waitUntil(timeoutMillis = 5_000) { composeRule.onAllNodes(row).fetchSemanticsNodes().isEmpty() }

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()

        waitForNode(row)
        composeRule.onNodeWithText("Threw out all garlic", substring = true).assertDoesNotExist()
    }

    @Test
    fun `saving an item returns to the kitchen, which lists it`() {
        onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            // Through the repository, so search finds it.
            catalog.addIngredient(ingredient(produce, name = "Garlic").toModel())
        }
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        addItemButton().performClick()

        composeRule.onNode(hasSetTextAction()).performTextInput("garl")
        val row = hasText("Garlic") and hasClickAction()
        waitForNode(row)
        composeRule.onNode(row).performClick()
        val amount = hasText(string(R.string.add_item_amount)) and hasSetTextAction()
        waitForNode(amount)
        composeRule.onNode(amount).performTextInput("2")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()

        // The save runs on the database's thread before the screen closes.
        waitForNode(title(R.string.tab_kitchen))
        assertEquals(true, navController.currentDestination?.hasRoute<KitchenHome>())
        waitForNode(hasText("Garlic"))
    }

    private fun bulkAddAction() = composeRule.onNodeWithContentDescription(string(R.string.kitchen_action_bulk_add))

    @Test
    fun `bulk add opens from the kitchen without the bottom bar and closing returns to the kitchen`() {
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        bulkAddAction().performClick()

        composeRule.onNode(title(R.string.title_bulk_add)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }
        assertEquals(true, navController.currentDestination?.hasRoute<BulkAddBrowse>())

        // Nothing ticked, so it closes without asking.
        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()

        composeRule.onNode(title(R.string.tab_kitchen)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).assertIsSelected()
    }

    @Test
    fun `bulk add reviews the ticks, back keeps ticks and edits, and save all returns to the kitchen`() {
        onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            ingredientDao.insert(ingredient(produce, name = "Garlic"))
            ingredientDao.insert(ingredient(produce, name = "Onion"))
        }
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        bulkAddAction().performClick()

        val garlic = hasText("Garlic") and isToggleable()
        waitForNode(garlic)
        composeRule.onNode(garlic).performClick()
        composeRule.onNode(hasText("Onion") and isToggleable()).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.bulk_add_increase, "Onion")).performClick()
        val review = hasText(context.resources.getQuantityString(R.plurals.bulk_add_review, 2, 2))
        composeRule.onNode(review).performClick()

        // Review: edit Garlic's amount, then go back to browse.
        waitForNode(title(R.string.title_bulk_add_review))
        assertEquals(true, navController.currentDestination?.hasRoute<BulkAddReview>())
        waitForNode(hasText("Garlic"))
        composeRule.onNodeWithText("Garlic").performClick()
        val amount = hasText(string(R.string.add_item_amount)) and hasSetTextAction()
        waitForNode(amount)
        composeRule.onNode(amount).performTextReplacement("3")
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        // Browse still has both ticks, with the edited amount.
        waitForNode(title(R.string.title_bulk_add))
        composeRule.onNode(garlic).assertIsOn()
        composeRule.onNode(hasText("Onion") and isToggleable()).assertIsOn()
        composeRule.onNodeWithText("3 bulbs").assertIsDisplayed()
        composeRule.onNode(review).performClick()

        waitForNode(title(R.string.title_bulk_add_review))
        val saveAll = hasText(context.resources.getQuantityString(R.plurals.bulk_add_save_all, 2, 2))
        waitForNode(saveAll)
        composeRule.onNode(saveAll).performClick()

        // The save runs on the database's thread before the screen closes.
        waitForNode(title(R.string.tab_kitchen))
        assertEquals(true, navController.currentDestination?.hasRoute<KitchenHome>())
        waitForNode(hasText(context.resources.getQuantityString(R.plurals.kitchen_msg_bulk_added, 2, 2)))
        waitForNode(hasText("Garlic") and hasText("3 bulbs", substring = true))
        waitForNode(hasText("Onion") and hasText("2 bulbs", substring = true))

        // Bulk add is off the back stack.
        assertEquals(null, navController.currentBackStack.value.firstOrNull { it.destination.hasRoute<BulkAdd>() })
    }

    @Test
    fun `add as new opens New ingredient, and the ingredient it returns is picked`() {
        val id = onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            ingredientDao.insert(ingredient(produce, name = "Dragon fruit"))
        }
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        addItemButton().performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("lychee")
        val addAsNew = hasText(string(R.string.picker_add_as_new, "lychee"))
        waitForNode(addAsNew)
        composeRule.onNode(addAsNew).performClick()

        composeRule.onNode(title(R.string.title_new_ingredient)).assertIsDisplayed()
        assertEquals(NewIngredient("lychee"), navController.currentBackStackEntry?.toRoute<NewIngredient>())

        // As if New ingredient saved it.
        composeRule.runOnUiThread { navController.returnNewIngredient(id) }

        composeRule.onNode(title(R.string.title_add_item)).assertIsDisplayed()
        waitForNode(hasText("Dragon fruit"))
        composeRule.onNodeWithText(string(R.string.add_item_change)).assertIsDisplayed()
    }

    @Test
    fun `plan week opens the setup from the plan tab, plan opens the draft, and back returns through the setup`() {
        composeRule.onNode(tab(TopLevelTab.PLAN)).performClick()
        composeRule.onNode(hasText(string(R.string.plan_week_action)) and hasClickAction()).performClick()

        composeRule.onNode(title(R.string.plan_week_title)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        val plan = hasText(string(R.string.plan_week_plan)) and hasClickAction()
        waitForNode(plan)
        composeRule.onNode(plan).performClick()

        waitForNode(title(R.string.plan_week_draft_title))
        waitForNode(hasText(string(R.string.plan_draft_nothing_to_buy)))

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNode(title(R.string.plan_week_title)).assertIsDisplayed()

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNode(title(R.string.tab_plan)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.PLAN)).assertIsSelected()
    }

    @Test
    fun `accepting the draft returns to the plan tab, closing the setup, and reports what was added`() {
        onClock(timeoutMillis = 10_000) {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
            val draft = RecipeDraft(
                name = "Garlic chicken",
                type = RecipeType.MAIN,
                servings = 4,
                lines = listOf(IngredientLineDraft("1 bulb garlic", garlic, 1.0, "bulb")),
            )
            val saved = (recipes.createRecipe(draft) as SaveRecipeResult.Saved).id
            // The draft is built from the kitchen state: plan once it has the recipe.
            kitchen.state.first { state -> state?.snapshot?.recipe(saved) != null }
        }
        composeRule.onNode(tab(TopLevelTab.PLAN)).performClick()
        composeRule.onNode(hasText(string(R.string.plan_week_action)) and hasClickAction()).performClick()
        val plan = hasText(string(R.string.plan_week_plan)) and hasClickAction()
        waitForNode(plan)
        composeRule.onNode(plan).performClick()

        val accept = hasText(string(R.string.plan_draft_accept)) and hasClickAction() and isEnabled()
        // Building the draft and writing it run the planner off the main thread: allow for a slow machine.
        waitForNode(accept, timeoutMillis = 20_000)
        composeRule.onNode(accept).performClick()

        waitForNode(title(R.string.tab_plan), timeoutMillis = 20_000)
        composeRule.onNode(tab(TopLevelTab.PLAN)).assertIsSelected()
        waitForNode(hasText("to your plan", substring = true))
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).assertDoesNotExist()
    }

    @Test
    fun `cuisines and tags opens without the bottom bar and back returns`() {
        composeRule.runOnUiThread { navController.navigate(CuisinesAndTags) }

        composeRule.onNode(title(R.string.title_cuisines_and_tags)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
    }

    @Test
    fun `cuisines and tags opens from Settings and back returns to Settings`() {
        composeRule.onNodeWithContentDescription(string(R.string.settings_title)).performClick()
        composeRule.onNodeWithText(string(R.string.settings_cuisines_tags)).performScrollTo().performClick()

        composeRule.onNode(title(R.string.title_cuisines_and_tags)).assertIsDisplayed()
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNode(title(R.string.settings_title)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
    }

    @Test
    fun `debug builds open cuisines and tags by deep link`() {
        composeRule.runOnUiThread { navController.navigate(android.net.Uri.parse(CUISINES_AND_TAGS_DEEP_LINK)) }

        composeRule.onNode(title(R.string.title_cuisines_and_tags)).assertIsDisplayed()
    }

    @Test
    fun `debug builds open mark as cooked by deep link, and its undo shows where it returns`() {
        val id = onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
            val draft = RecipeDraft(
                name = "Garlic chicken",
                type = RecipeType.MAIN,
                servings = 4,
                lines = listOf(IngredientLineDraft("1 bulb garlic", garlic, 1.0, "bulb")),
            )
            val saved = (recipes.createRecipe(draft) as SaveRecipeResult.Saved).id
            // The review reads the kitchen state, which follows the database a moment later.
            kitchen.state.first { state -> state?.snapshot?.recipe(saved) != null }
            saved
        }
        composeRule.runOnUiThread {
            navController.navigate(android.net.Uri.parse("$MARK_COOKED_DEEP_LINK?recipeId=$id&portions=2"))
        }

        waitForNode(title(R.string.cook_title))
        assertEquals(MarkCooked(recipeId = id, portions = 2), navController.currentBackStackEntry?.toRoute<MarkCooked>())
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }
        val confirm = hasText(string(R.string.cook_confirm)) and hasClickAction()
        waitForNode(confirm)
        composeRule.onNode(confirm).performClick()

        waitForNode(hasText(string(R.string.cook_undo_msg, "Garlic chicken")))
        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) { mealCount() == 1 }

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { mealCount() == 0 }
    }

    @Test
    fun `cooked it on a recipe's detail opens the review at the chosen portions, and confirming returns to the detail with the undo`() {
        val id = openSavedRecipe()
        composeRule.onNodeWithContentDescription(string(R.string.recipe_portions_more)).performClick()
        // Cooked it sends the portions the stepper shows.
        waitForNode(hasContentDescription(context.resources.getQuantityString(R.plurals.recipe_portions_value, 5, 5)))
        val cookedIt = hasText(string(R.string.recipe_action_cooked_it)) and hasClickAction()

        // Closing the review cooks nothing and returns to the detail.
        composeRule.onNode(cookedIt).performClick()
        waitForNode(title(R.string.cook_title))
        assertEquals(MarkCooked(recipeId = id, portions = 5), navController.currentBackStackEntry?.toRoute<MarkCooked>())
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }
        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()
        waitForNode(hasText("Garlic chicken") and isHeading())
        assertEquals(RecipeDetail(id), navController.currentBackStackEntry?.toRoute<RecipeDetail>())
        assertEquals(0, mealCount())

        waitForNode(cookedIt)
        composeRule.onNode(cookedIt).performClick()
        val confirm = hasText(string(R.string.cook_confirm)) and hasClickAction()
        waitForNode(confirm)
        composeRule.onNode(confirm).performClick()

        waitForNode(hasText(string(R.string.cook_undo_msg, "Garlic chicken")))
        assertEquals(RecipeDetail(id), navController.currentBackStackEntry?.toRoute<RecipeDetail>())
        composeRule.waitUntil(timeoutMillis = 5_000) { mealCount() == 1 }

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { mealCount() == 0 }
    }

    @Test
    fun `cooked it on a Today suggestion opens the review at dinner portions, and confirming returns to Today with the undo`() {
        val id = onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
            val draft = RecipeDraft(
                name = "Garlic chicken",
                type = RecipeType.MAIN,
                servings = 4,
                lines = listOf(IngredientLineDraft("1 bulb garlic", garlic, 1.0, "bulb")),
            )
            (recipes.createRecipe(draft) as SaveRecipeResult.Saved).id
        }
        val cookedIt = hasContentDescription(string(R.string.today_cooked_it_card, "Garlic chicken")) and hasClickAction()
        // The card sits low on the small test screen, below the fold or partly under the bottom bar.
        scrollTodayTo(cookedIt)
        composeRule.onNode(cookedIt).performClick()

        waitForNode(title(R.string.cook_title))
        // Today's dinner portions, the portions the suggestions are matched at.
        assertEquals(
            MarkCooked(recipeId = id, portions = Settings.DEFAULT_DINNER_PORTIONS),
            navController.currentBackStackEntry?.toRoute<MarkCooked>(),
        )
        val confirm = hasText(string(R.string.cook_confirm)) and hasClickAction()
        waitForNode(confirm)
        composeRule.onNode(confirm).performClick()

        waitForNode(hasText(string(R.string.cook_undo_msg, "Garlic chicken")))
        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.TODAY)).assertIsSelected()
        composeRule.waitUntil(timeoutMillis = 5_000) { mealCount() == 1 }

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { mealCount() == 0 }
    }

    /** Picks tonight's dinner in Add to plan; Add meal opens for it with recipe [id] as the main, over [origin]. */
    private fun pickTonightIn(id: Long, origin: KClass<*>) {
        waitForNode(hasText(string(R.string.add_to_plan_title, "Garlic chicken")) and isHeading())
        assertEquals(AddToPlan(id), navController.currentBackStackEntry?.toRoute<AddToPlan>())
        val dinner = hasText(string(R.string.meal_type_dinner)) and hasClickAction()
        waitForNode(dinner)
        composeRule.onAllNodes(dinner)[0].performClick()

        waitForNode(title(R.string.add_meal_title))
        val tonight = SlotRef(LocalDate.now(), MealType.DINNER)
        assertEquals(AddMeal(tonight, recipeId = id), navController.currentBackStackEntry?.toRoute<AddMeal>())
        // Add meal took the picker's place, so its result goes to the screen Add to plan opened from.
        assertEquals(true, navController.previousBackStackEntry?.destination?.hasRoute(origin))
    }

    /** Saves the pre-filled meal in Add meal, leaving its leftovers for later. */
    private fun saveMeal() {
        val save = hasText(string(R.string.action_save)) and hasClickAction()
        waitForNode(hasText("Garlic chicken"))
        composeRule.onNode(save).performClick()
        val notNow = hasText(string(R.string.add_meal_not_now)) and hasClickAction()
        waitForNode(notNow)
        composeRule.onNode(notNow).performClick()
    }

    @Test
    fun `add to plan on a recipe's detail picks a slot, opens Add meal pre-filled, and saving returns to the detail with the snackbar`() {
        val id = openSavedRecipe()
        chooseFromMenu(R.string.recipe_action_add_to_plan)

        pickTonightIn(id, RecipeDetail::class)
        saveMeal()

        waitForNode(hasText(string(R.string.plan_msg_meal_added, "Garlic chicken", string(R.string.plan_ref_today_dinner))))
        assertEquals(RecipeDetail(id), navController.currentBackStackEntry?.toRoute<RecipeDetail>())
        assertEquals(1, mealCount())
    }

    @Test
    fun `closing Add meal opened from Add to plan returns to where it opened, not the picker`() {
        val id = openSavedRecipe()
        chooseFromMenu(R.string.recipe_action_add_to_plan)
        pickTonightIn(id, RecipeDetail::class)

        composeRule.onNodeWithContentDescription(string(R.string.action_close)).performClick()

        waitForNode(hasText("Garlic chicken") and isHeading())
        assertEquals(RecipeDetail(id), navController.currentBackStackEntry?.toRoute<RecipeDetail>())
        assertEquals(0, mealCount())
    }

    @Test
    fun `back from Add to plan returns to the detail`() {
        val id = openSavedRecipe()
        chooseFromMenu(R.string.recipe_action_add_to_plan)
        waitForNode(hasText(string(R.string.add_to_plan_title, "Garlic chicken")) and isHeading())

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        waitForNode(hasText("Garlic chicken") and isHeading())
        assertEquals(RecipeDetail(id), navController.currentBackStackEntry?.toRoute<RecipeDetail>())
    }

    @Test
    fun `add to plan on a Today suggestion opens Add meal pre-filled, and saving returns to Today with the snackbar`() {
        val id = onClock {
            val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
            val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
            val draft = RecipeDraft(
                name = "Garlic chicken",
                type = RecipeType.MAIN,
                servings = 4,
                lines = listOf(IngredientLineDraft("1 bulb garlic", garlic, 1.0, "bulb")),
            )
            (recipes.createRecipe(draft) as SaveRecipeResult.Saved).id
        }
        val addToPlan = hasContentDescription(string(R.string.today_add_to_plan_card, "Garlic chicken")) and hasClickAction()
        // The card sits low on the small test screen, below the fold or partly under the bottom bar.
        scrollTodayTo(addToPlan)
        composeRule.onNode(addToPlan).performClick()

        pickTonightIn(id, TodayHome::class)
        saveMeal()

        waitForNode(hasText(string(R.string.plan_msg_meal_added, "Garlic chicken", string(R.string.plan_ref_today_dinner))))
        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.TODAY)).assertIsSelected()
        assertEquals(1, mealCount())
    }

    private fun mealCount(): Int = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM meal").use {
        it.moveToFirst()
        it.getInt(0)
    }

    /** An inventory item and its catalog ingredient. */
    private data class AddedItem(val ingredientId: Long, val itemId: Long)

    /** Adds Garlic to the pantry, to use by tomorrow. */
    private fun addGarlicDueTomorrow(): AddedItem = onClock {
        val produce = categoryDao.insertAll(listOf(category("Produce"))).single()
        val garlic = ingredientDao.insert(ingredient(produce, name = "Garlic"))
        val tomorrow = java.time.LocalDate.now().plusDays(1)
        val added = inventory.addItem(InventoryAdd(garlic, Location.PANTRY, AddQuantity.Exact(2.0, null), useBy = tomorrow))
        AddedItem(garlic, (added as AddItemResult.Added).outcome.itemId)
    }

    /** Opens Use soon from the Kitchen banner; something must be due for the banner to show. */
    private fun openUseSoon() {
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        val banner = hasText("1 to use soon")
        waitForNode(banner)
        composeRule.onNode(banner).performClick()
    }

    @Test
    fun `use soon opens from the kitchen without the bottom bar and back returns to the kitchen`() {
        addGarlicDueTomorrow()
        openUseSoon()

        waitForNode(title(R.string.use_soon_title))
        assertEquals(true, navController.currentDestination?.hasRoute<UseSoon>())
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        composeRule.onNode(title(R.string.tab_kitchen)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).assertIsSelected()
    }

    @Test
    fun `an item in use soon opens its detail and back returns to use soon`() {
        val itemId = addGarlicDueTomorrow().itemId
        openUseSoon()
        val card = hasText("Garlic") and hasClickAction()
        waitForNode(card)
        composeRule.onNode(card).performClick()

        assertEquals(ItemDetail(itemId), navController.currentBackStackEntry?.toRoute<ItemDetail>())
        waitForNode(hasText("Garlic") and isHeading())

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        waitForNode(title(R.string.use_soon_title))
    }

    @Test
    fun `recipes in use soon opens the recipes using the item and back returns to use soon`() {
        val garlic = addGarlicDueTomorrow()
        openUseSoon()
        val recipes = hasText(string(R.string.use_soon_action_recipes)) and hasClickAction()
        waitForNode(recipes)
        composeRule.onNode(recipes).performClick()

        assertEquals(RecipesUsing(garlic.ingredientId), navController.currentBackStackEntry?.toRoute<RecipesUsing>())
        waitForNode(title(R.string.tab_recipes))
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        waitForNode(title(R.string.use_soon_title))
        assertEquals(true, navController.currentDestination?.hasRoute<UseSoon>())
    }

    @Test
    fun `recipes using this on an item opens the recipes using it and back returns to the item`() {
        val garlic = addGarlicDueTomorrow()
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        val row = hasText("Garlic") and hasClickAction()
        waitForNode(row)
        composeRule.onNode(row).performClick()
        val recipesUsing = hasText(string(R.string.item_detail_recipes_using)) and hasClickAction()
        waitForNode(recipesUsing)
        composeRule.onNode(recipesUsing).performScrollTo().performClick()

        assertEquals(RecipesUsing(garlic.ingredientId), navController.currentBackStackEntry?.toRoute<RecipesUsing>())
        waitForNode(title(R.string.tab_recipes))
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        waitForNode(hasText("Garlic") and isHeading())
        assertEquals(ItemDetail(garlic.itemId), navController.currentBackStackEntry?.toRoute<ItemDetail>())
    }

    @Test
    fun `used in use soon removes the item and its snackbar undoes it`() {
        addGarlicDueTomorrow()
        openUseSoon()
        val card = hasText("Garlic") and hasClickAction()
        waitForNode(card)
        composeRule.onNode(hasText(string(R.string.use_soon_action_used)) and hasClickAction()).performClick()

        waitForNode(hasText("Used all garlic", substring = true))
        composeRule.waitUntil(timeoutMillis = 5_000) { composeRule.onAllNodes(card).fetchSemanticsNodes().isEmpty() }
        composeRule.onNodeWithText(string(R.string.use_soon_empty_title)).assertIsDisplayed()

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()

        waitForNode(card)
    }

    @Test
    fun `used all from an item opened in use soon returns there with the undo`() {
        addGarlicDueTomorrow()
        openUseSoon()
        val card = hasText("Garlic") and hasClickAction()
        waitForNode(card)
        composeRule.onNode(card).performClick()
        val usedAll = hasText(string(R.string.item_detail_used_all)) and hasClickAction()
        waitForNode(usedAll)
        composeRule.onNode(usedAll).performScrollTo().performClick()

        waitForNode(hasText("Used all garlic", substring = true))
        assertEquals(true, navController.currentDestination?.hasRoute<UseSoon>())
    }

    @Test
    fun `use soon opens from the today card and back returns to today`() {
        addGarlicDueTomorrow()

        val card = hasText("1 to use soon")
        waitForNode(card)
        composeRule.onNode(card).performClick()

        waitForNode(title(R.string.use_soon_title))
        assertEquals(true, navController.currentDestination?.hasRoute<UseSoon>())

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.TODAY)).assertIsSelected()
    }

    @Test
    fun `history opens from today's top bar without the bottom bar and back returns to today`() {
        composeRule.onNodeWithContentDescription(string(R.string.history_title)).performClick()

        waitForNode(title(R.string.history_title))
        assertEquals(History(), navController.currentBackStackEntry?.toRoute<History>())
        TopLevelTab.entries.forEach { composeRule.onNode(tab(it)).assertDoesNotExist() }

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNode(title(R.string.tab_today)).assertIsDisplayed()
        composeRule.onNode(tab(TopLevelTab.TODAY)).assertIsSelected()
    }

    @Test
    fun `see all in history opens history filtered to the recipe, and back returns to the detail`() {
        val id = openSavedRecipe()
        val meals = MealFixtures(db)
        onClock {
            db.runInTransaction {
                val mealId = meals.meal(MealStatus.COOKED)
                meals.dish(mealId, id, "Garlic chicken", DishRole.MAIN, Rating.UP)
                meals.slot(mealId, LocalDate.now().minusDays(1))
            }
        }

        val seeAll = hasText(string(R.string.recipe_detail_see_all_in_history))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNode(hasScrollAction()).performScrollToNode(seeAll) }.isSuccess
        }
        composeRule.onNode(seeAll).performClick()

        waitForNode(title(R.string.history_title))
        assertEquals(History(recipeId = id), navController.currentBackStackEntry?.toRoute<History>())
        // The recipe filter is set: its chip names the recipe, next to Clear all.
        waitForNode(hasText(string(R.string.recipes_filter_clear_all)))
        composeRule.onNode(hasText(string(R.string.rating_up))).assertIsDisplayed()

        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()
        composeRule.onNode(hasText("Garlic chicken") and isHeading()).assertIsDisplayed()
    }

    // ---- Eat a portion (#43 AC2) ------------------------------------------------------------------

    /** Adds a leftover Chili of [portions] to the fridge, to use by tomorrow. */
    private fun addChili(portions: Double): Long = onClock {
        val now = java.time.Instant.now()
        db.inventoryItemDao().insert(
            InventoryItemEntity(
                kind = InventoryKind.LEFTOVER,
                ingredientId = null,
                mealId = null,
                recipeId = null,
                name = "Chili",
                location = Location.FRIDGE,
                amount = portions,
                level = null,
                useBy = java.time.LocalDate.now().plusDays(1),
                useByUserSet = false,
                addedAt = now,
                openedAt = null,
                frozenAt = null,
            ),
        )
    }

    @Test
    fun `eating the last portion of a leftover returns to the kitchen, whose snackbar undoes it`() {
        addChili(1.0)
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        val row = hasText("Chili") and hasClickAction()
        waitForNode(row)
        composeRule.onNode(row).performClick()
        val eat = hasText(string(R.string.item_detail_eat_portion)) and hasClickAction()
        waitForNode(eat)
        composeRule.onNode(eat).performScrollTo().performClick()

        waitForNode(hasText("Ate 1 portion of chili"))
        assertEquals(true, navController.currentDestination?.hasRoute<KitchenHome>())
        composeRule.waitUntil(timeoutMillis = 5_000) { composeRule.onAllNodes(row).fetchSemanticsNodes().isEmpty() }

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()

        waitForNode(row)
    }

    @Test
    fun `eating some of a leftover stays on its item and offers the undo there`() {
        addChili(3.0)
        composeRule.onNode(tab(TopLevelTab.KITCHEN)).performClick()
        val row = hasText("Chili") and hasClickAction()
        waitForNode(row)
        composeRule.onNode(row).performClick()
        val several = hasText(string(R.string.item_detail_eat_several)) and hasClickAction()
        waitForNode(several)
        composeRule.onNode(several).performScrollTo().performClick()
        composeRule.onNodeWithContentDescription(string(R.string.item_detail_eat_more)).performClick()
        composeRule.onNode(hasText(string(R.string.item_detail_eat_confirm)) and hasClickAction()).performClick()

        waitForNode(hasText("Ate 1½ portions of chili"))
        assertEquals(true, navController.currentDestination?.hasRoute<ItemDetail>())
        waitForNode(hasText("1½"))

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()

        waitForNode(hasText("3"))
    }

    @Test
    fun `eat 1 in use soon eats the last portion and its snackbar undoes it`() {
        addChili(1.0)
        openUseSoon()
        val card = hasText("Chili") and hasClickAction()
        waitForNode(card)
        composeRule.onNodeWithText(string(R.string.use_soon_action_used)).assertDoesNotExist()
        composeRule.onNode(hasText(string(R.string.use_soon_action_eat)) and hasClickAction()).performClick()

        waitForNode(hasText("Ate 1 portion of chili"))
        composeRule.waitUntil(timeoutMillis = 5_000) { composeRule.onAllNodes(card).fetchSemanticsNodes().isEmpty() }

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()

        waitForNode(card)
    }

    @Test
    fun `eat 1 on today's leftovers card eats a portion and its snackbar undoes it`() {
        addChili(2.0)
        val eat = hasContentDescription(string(R.string.today_leftovers_eat_description, "Chili"))
        waitForNode(eat)
        waitForNode(hasText("2 portions"))
        composeRule.onNode(eat).performClick()

        waitForNode(hasText("Ate 1 portion of chili"))
        waitForNode(hasText("1 portion"))
        assertEquals(true, navController.currentDestination?.hasRoute<TodayHome>())

        composeRule.onNodeWithText(string(R.string.action_undo)).performClick()

        waitForNode(hasText("2 portions"))
    }
}
