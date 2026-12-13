package com.asmahood.sous.ui.importer

import android.content.Context
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.data.web.FakePageFetcher
import com.asmahood.sous.data.web.FetchResult
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.recipes.FakeRecipePhotos
import com.asmahood.sous.ui.recipes.FakeRecipeRepository
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousTestRunner::class)
class ImportRecipeScreenTest {

    @get:Rule(order = 0) val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule(order = 1) val composeRule = createComposeRule(effectContext = main.dispatcher)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val recipes = FakeRecipeRepository()
    private val fetcher = FakePageFetcher()
    private val store = ImportedRecipeStore()

    private val readyTokens = mutableListOf<String>()
    private val opened = mutableListOf<Long>()
    private var backs = 0

    private fun show(sharedText: String = "Tomato soup $PAGE") {
        val viewModel = ImportRecipeViewModel(
            SavedStateHandle(mapOf("sharedText" to sharedText)),
            recipes,
            fetcher,
            FakeRecipePhotos(),
            store,
        )
        composeRule.setContent {
            SousTheme {
                ImportRecipeScreen(
                    viewModel = viewModel,
                    onReady = { readyTokens += it },
                    onOpenExisting = { opened += it },
                    onBack = { backs++ },
                )
            }
        }
    }

    private fun text(id: Int, vararg args: Any) = composeRule.onNodeWithText(string(id, *args))

    private fun field(label: Int): SemanticsNodeInteraction =
        composeRule.onNode(hasSetTextAction() and hasText(string(label)))

    private fun readyEntry(): ImportedRecipeEntry {
        composeRule.waitForIdle()
        val token = readyTokens.singleOrNull() ?: throw AssertionError("not ready: $readyTokens")
        return store.take(token) ?: throw AssertionError("nothing stored under $token")
    }

    @Test
    fun `fetching the page shows progress`() {
        fetcher.pageGate = CompletableDeferred()
        fetcher.pages[PAGE] = FetchResult.Page(RECIPE_HTML, PAGE)

        show()

        text(R.string.import_fetching).assertExists()
        assertTrue(readyTokens.isEmpty())
    }

    @Test
    fun `a page with recipe data hands its recipe to the form`() {
        fetcher.pages[PAGE] = FetchResult.Page(RECIPE_HTML, PAGE)

        show()

        val entry = readyEntry()
        assertEquals("Tomato soup", entry.recipe.name)
        assertEquals(listOf("1 onion"), entry.recipe.ingredientLines)
        assertEquals(PAGE, entry.recipe.sourceUrl)
    }

    @Test
    fun `a duplicate offers to open the saved recipe`() {
        recipes.nextSourceUrlMatch = { RecipeSummary(7, "Grandma's soup", RecipeType.MAIN) }

        show()

        text(R.string.import_duplicate_title).assertExists()
        text(R.string.import_duplicate_body, "Grandma's soup").assertExists()
        text(R.string.import_action_open_existing).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(7L), opened)
        assertTrue(fetcher.pageRequests.isEmpty())
    }

    @Test
    fun `import anyway fetches the page despite the duplicate`() {
        recipes.nextSourceUrlMatch = { RecipeSummary(7, "Grandma's soup", RecipeType.MAIN) }
        fetcher.pages[PAGE] = FetchResult.Page(RECIPE_HTML, PAGE)
        show()

        text(R.string.import_action_import_anyway).performClick()

        assertEquals("Tomato soup", readyEntry().recipe.name)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `offline says so, and try again fetches again`() {
        fetcher.pages[PAGE] = FetchResult.Offline
        show()

        text(R.string.import_offline_title).assertExists()
        text(R.string.import_action_paste_instead).assertExists()

        fetcher.pages[PAGE] = FetchResult.Page(RECIPE_HTML, PAGE)
        text(R.string.import_action_try_again).performClick()

        assertEquals("Tomato soup", readyEntry().recipe.name)
        assertEquals(listOf(PAGE, PAGE), fetcher.pageRequests)
    }

    @Test
    fun `a failed fetch offers to paste the recipe instead`() {
        fetcher.pages[PAGE] = FetchResult.Failed
        show()

        text(R.string.import_failed_title).assertExists()
        text(R.string.import_action_try_again).assertExists()
        text(R.string.import_action_paste_instead).performClick()

        field(R.string.import_paste_ingredients_label).performTextInput("2 eggs")
        text(R.string.import_action_continue).performScrollTo().performClick()

        val recipe = readyEntry().recipe
        assertEquals(listOf("2 eggs"), recipe.ingredientLines)
        assertEquals(PAGE, recipe.sourceUrl)
    }

    @Test
    fun `a page without recipe data takes the recipe pasted line by line`() {
        fetcher.pages[PAGE] = FetchResult.Page("<html><head><title>Blog</title></head><body>Hi</body></html>", PAGE)
        show()

        text(R.string.import_no_recipe_title).assertExists()
        text(R.string.import_action_continue).assertIsNotEnabled()

        field(R.string.import_paste_ingredients_label).performTextInput("• 2 eggs\n- 1 cup milk\n\n")
        field(R.string.import_paste_steps_label).performTextInput("1. Whisk.\n2. Fry.")
        text(R.string.import_action_continue).performScrollTo().assertIsEnabled().performClick()

        val entry = readyEntry()
        assertEquals(listOf("2 eggs", "1 cup milk"), entry.recipe.ingredientLines)
        assertEquals(listOf("Whisk.", "Fry."), entry.recipe.steps)
        assertEquals(PAGE, entry.recipe.sourceUrl)
        assertEquals(null, entry.photoPath)
    }

    @Test
    fun `shared text without a link says so and offers to paste`() {
        show(sharedText = "Dinner at 7?")

        text(R.string.import_no_link_title).assertExists()
        text(R.string.import_action_paste_instead).performClick()
        field(R.string.import_paste_steps_label).performTextInput("Boil the pasta.")
        text(R.string.import_action_continue).performScrollTo().performClick()

        val recipe = readyEntry().recipe
        assertEquals(listOf("Boil the pasta."), recipe.steps)
        assertEquals("", recipe.sourceUrl)
    }

    @Test
    fun `back leaves the import`() {
        show(sharedText = "Dinner at 7?")

        composeRule.onNode(hasText(string(R.string.import_no_link_title))).assertExists()
        composeRule.onNode(hasContentDescription(string(R.string.action_back))).performClick()

        composeRule.waitForIdle()
        assertEquals(1, backs)
    }

    private companion object {
        const val PAGE = "https://example.com/tomato-soup"
        val RECIPE_HTML = """
            <html><head><script type="application/ld+json">
            {"@context":"https://schema.org","@type":"Recipe","name":"Tomato soup",
             "recipeIngredient":["1 onion"],"recipeInstructions":["Cook it."]}
            </script></head><body></body></html>
        """.trimIndent()
    }
}
