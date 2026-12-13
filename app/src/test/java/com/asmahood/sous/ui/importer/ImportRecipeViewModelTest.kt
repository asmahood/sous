package com.asmahood.sous.ui.importer

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.data.web.FakePageFetcher
import com.asmahood.sous.data.web.FetchResult
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.recipes.FakeRecipePhotos
import com.asmahood.sous.ui.recipes.FakeRecipeRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SousTestRunner::class)
class ImportRecipeViewModelTest {

    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    private val recipes = FakeRecipeRepository()
    private val fetcher = FakePageFetcher()
    private val photos = FakeRecipePhotos()
    private val store = ImportedRecipeStore()

    private val existing = RecipeSummary(7, "Tomato soup", RecipeType.MAIN)

    private fun subject(sharedText: String = "Tomato soup\n$PAGE") = ImportRecipeViewModel(
        SavedStateHandle(mapOf("sharedText" to sharedText)),
        recipes,
        fetcher,
        photos,
        store,
    )

    private fun ImportRecipeViewModel.taken(): ImportedRecipeEntry {
        val ready = state.value as? ImportState.Ready ?: throw AssertionError("not ready: ${state.value}")
        return store.take(ready.token) ?: throw AssertionError("nothing stored under ${ready.token}")
    }

    @Test
    fun `a shared page with recipe data is ready with its recipe and photo`() = runTest {
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), PAGE)
        fetcher.images[IMAGE] = FetchResult.Image(byteArrayOf(1, 2, 3))
        photos.nextImport = { "soup.jpg" }

        val vm = subject()
        advanceUntilIdle()

        val entry = vm.taken()
        assertEquals("Tomato soup", entry.recipe.name)
        assertEquals(listOf("1 onion"), entry.recipe.ingredientLines)
        assertEquals(listOf("Cook it."), entry.recipe.steps)
        assertEquals(PAGE, entry.recipe.sourceUrl)
        assertEquals("soup.jpg", entry.photoPath)
        assertEquals(listOf(1, 2, 3), photos.importedBytes.single().map { it.toInt() })
        assertEquals(listOf(PAGE), recipes.sourceUrlLookups)
    }

    @Test
    fun `it checks for a duplicate, then fetches`() = runTest {
        val gate = CompletableDeferred<Unit>()
        fetcher.pageGate = gate
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), PAGE)

        val vm = subject()
        assertEquals(ImportState.Checking, vm.state.value)
        runCurrent()
        assertEquals(ImportState.Fetching, vm.state.value)

        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value is ImportState.Ready)
    }

    @Test
    fun `a page already saved is a duplicate, and nothing is fetched`() = runTest {
        recipes.nextSourceUrlMatch = { if (it == PAGE) existing else null }

        val vm = subject()
        advanceUntilIdle()

        assertEquals(ImportState.Duplicate(existing), vm.state.value)
        assertTrue(fetcher.pageRequests.isEmpty())
    }

    @Test
    fun `import anyway after a duplicate fetches the page without checking again`() = runTest {
        recipes.nextSourceUrlMatch = { existing }
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), FINAL)

        val vm = subject()
        advanceUntilIdle()
        vm.importAnyway()
        advanceUntilIdle()

        assertEquals(FINAL, vm.taken().recipe.sourceUrl)
        assertEquals(listOf(PAGE), recipes.sourceUrlLookups)
    }

    @Test
    fun `a shortened link is saved as the final page's URL`() = runTest {
        fetcher.pages[SHORT] = FetchResult.Page(recipeHtml(), FINAL)

        val vm = subject("Look at this $SHORT")
        advanceUntilIdle()

        assertEquals(FINAL, vm.taken().recipe.sourceUrl)
        assertEquals(listOf(SHORT, FINAL), recipes.sourceUrlLookups)
    }

    @Test
    fun `a shortened link to a saved recipe's page is a duplicate after fetching`() = runTest {
        recipes.nextSourceUrlMatch = { if (it == FINAL) existing else null }
        fetcher.pages[SHORT] = FetchResult.Page(recipeHtml(), FINAL)

        val vm = subject(SHORT)
        advanceUntilIdle()

        assertEquals(ImportState.Duplicate(existing), vm.state.value)
        assertTrue(fetcher.imageRequests.isEmpty())
        assertTrue(photos.importedBytes.isEmpty())
    }

    @Test
    fun `import anyway after the final URL's duplicate uses the fetched page`() = runTest {
        recipes.nextSourceUrlMatch = { if (it == FINAL) existing else null }
        fetcher.pages[SHORT] = FetchResult.Page(recipeHtml(), FINAL)

        val vm = subject(SHORT)
        advanceUntilIdle()
        vm.importAnyway()
        advanceUntilIdle()

        assertEquals(FINAL, vm.taken().recipe.sourceUrl)
        assertEquals(listOf(SHORT), fetcher.pageRequests)
    }

    @Test
    fun `a final URL that only differs in tracking is not checked twice`() = runTest {
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), "$PAGE?utm_source=share")

        val vm = subject()
        advanceUntilIdle()

        assertTrue(vm.state.value is ImportState.Ready)
        assertEquals(listOf(PAGE), recipes.sourceUrlLookups)
    }

    @Test
    fun `a failed duplicate check still imports`() = runTest {
        recipes.nextSourceUrlMatch = { throw IllegalStateException("db") }
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), PAGE)

        val vm = subject()
        advanceUntilIdle()

        assertTrue(vm.state.value is ImportState.Ready)
    }

    @Test
    fun `offline says so, and try again imports without a second duplicate check`() = runTest {
        fetcher.pages[PAGE] = FetchResult.Offline

        val vm = subject()
        advanceUntilIdle()
        assertEquals(ImportState.Offline, vm.state.value)

        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), PAGE)
        vm.retry()
        advanceUntilIdle()

        assertTrue(vm.state.value is ImportState.Ready)
        assertEquals(listOf(PAGE), recipes.sourceUrlLookups)
        assertEquals(listOf(PAGE, PAGE), fetcher.pageRequests)
    }

    @Test
    fun `every other fetch failure is Failed`() = runTest {
        listOf(FetchResult.HttpError(404), FetchResult.TooLarge, FetchResult.NotHtml, FetchResult.Failed).forEach { result ->
            fetcher.pages[PAGE] = result

            val vm = subject()
            advanceUntilIdle()

            assertEquals("for $result", ImportState.Failed, vm.state.value)
        }
    }

    @Test
    fun `try again after Failed fetches again`() = runTest {
        fetcher.pages[PAGE] = FetchResult.HttpError(503)
        val vm = subject()
        advanceUntilIdle()

        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), PAGE)
        vm.retry()
        advanceUntilIdle()

        assertTrue(vm.state.value is ImportState.Ready)
    }

    @Test
    fun `a page without recipe data is NoRecipe, and a pasted recipe is then ready`() = runTest {
        fetcher.pages[SHORT] = FetchResult.Page("<html><head><title>Blog</title></head><body>Hi</body></html>", FINAL)

        val vm = subject(SHORT)
        advanceUntilIdle()
        assertEquals(ImportState.NoRecipe, vm.state.value)
        assertEquals(FINAL, vm.sourceUrl)

        val pasted = imported(sourceUrl = FINAL)
        vm.importPasted(pasted)

        assertEquals(ImportedRecipeEntry(pasted, null), vm.taken())
    }

    @Test
    fun `before fetching, the page URL is the shared link`() = runTest {
        fetcher.pages[PAGE] = FetchResult.Offline

        val vm = subject()
        advanceUntilIdle()

        assertEquals(PAGE, vm.sourceUrl)
    }

    @Test
    fun `a recipe without an image is ready without a photo`() = runTest {
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(image = null), PAGE)

        val vm = subject()
        advanceUntilIdle()

        assertNull(vm.taken().photoPath)
        assertTrue(fetcher.imageRequests.isEmpty())
    }

    @Test
    fun `an image that can't be fetched leaves the recipe without a photo`() = runTest {
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), PAGE)
        fetcher.images[IMAGE] = FetchResult.Offline

        val vm = subject()
        advanceUntilIdle()

        assertNull(vm.taken().photoPath)
        assertTrue(photos.importedBytes.isEmpty())
    }

    @Test
    fun `an image that can't be saved leaves the recipe without a photo`() = runTest {
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), PAGE)
        fetcher.images[IMAGE] = FetchResult.Image(byteArrayOf(9))
        photos.nextImport = { null }

        val vm = subject()
        advanceUntilIdle()

        assertNull(vm.taken().photoPath)
    }

    @Test
    fun `an image import that throws leaves the recipe without a photo`() = runTest {
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), PAGE)
        fetcher.images[IMAGE] = FetchResult.Image(byteArrayOf(9))
        photos.nextImport = { throw IllegalStateException("disk full") }

        val vm = subject()
        advanceUntilIdle()

        assertNull(vm.taken().photoPath)
    }

    @Test
    fun `text without a link is NoLink`() = runTest {
        val vm = subject("Call me about dinner")
        advanceUntilIdle()

        assertEquals(ImportState.NoLink, vm.state.value)
        assertNull(vm.sourceUrl)
        assertTrue(recipes.sourceUrlLookups.isEmpty())
        assertTrue(fetcher.pageRequests.isEmpty())
    }

    @Test
    fun `a recipe shared as text without a link is ready with a blank source`() = runTest {
        val vm = subject(
            """
            Pancakes
            Serves 4
            Ingredients
            200 g flour
            2 eggs
            Method
            1. Whisk everything together.
            2. Fry in a hot pan.
            """.trimIndent(),
        )
        advanceUntilIdle()

        val entry = vm.taken()
        assertEquals("Pancakes", entry.recipe.name)
        assertEquals(4, entry.recipe.servings)
        assertEquals(listOf("200 g flour", "2 eggs"), entry.recipe.ingredientLines)
        assertEquals(2, entry.recipe.steps.size)
        assertEquals("", entry.recipe.sourceUrl)
        assertNull(entry.photoPath)
    }

    @Test
    fun `leaving mid-fetch stops the import`() = runTest {
        val gate = CompletableDeferred<Unit>()
        fetcher.pageGate = gate
        fetcher.pages[PAGE] = FetchResult.Page(recipeHtml(), PAGE)
        val viewModelStore = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = subject() as T
        }
        val vm = ViewModelProvider(viewModelStore, factory)[ImportRecipeViewModel::class.java]
        runCurrent()
        assertEquals(ImportState.Fetching, vm.state.value)

        viewModelStore.clear()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(ImportState.Fetching, vm.state.value)
        assertTrue(fetcher.imageRequests.isEmpty())
    }

    private fun imported(sourceUrl: String) = ImportedRecipe(
        name = "Pasted",
        servings = null,
        prepMinutes = null,
        cookMinutes = null,
        totalMinutes = null,
        ingredientLines = listOf("1 egg"),
        steps = listOf("Boil it."),
        imageUrl = null,
        sourceUrl = sourceUrl,
    )

    private fun recipeHtml(image: String? = IMAGE): String {
        val imageField = image?.let { ""","image":"$it"""" }.orEmpty()
        return """
            <html><head><script type="application/ld+json">
            {"@context":"https://schema.org","@type":"Recipe","name":"Tomato soup",
             "recipeIngredient":["1 onion"],"recipeInstructions":["Cook it."]$imageField}
            </script></head><body></body></html>
        """.trimIndent()
    }

    private companion object {
        const val PAGE = "https://example.com/tomato-soup"
        const val SHORT = "https://pin.it/abc123"
        const val FINAL = "https://www.example.org/recipes/tomato-soup"
        const val IMAGE = "https://example.com/soup.jpg"
    }
}
