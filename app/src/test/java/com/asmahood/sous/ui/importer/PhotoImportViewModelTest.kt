package com.asmahood.sous.ui.importer

import android.net.Uri
import app.cash.turbine.test
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProvider
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.DraftField
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.gemini.FakeGeminiAccount
import com.asmahood.sous.ai.gemini.GeminiState
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.importer.UnsureField
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.importer.PhotoImportSheet.PageProblem
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import com.asmahood.sous.ui.recipes.FakeRecipePhotos
import com.asmahood.sous.ui.tags.FakeTagRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Import from photos (#17 AC1, AC3, AC5): pages, reading, the notice, failure, and the form. */
@RunWith(SousTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PhotoImportViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    private val provider = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD, tasks = setOf(AiTask.PHOTO_EXTRACT))
    private val photos = FakeRecipePhotos()
    private val tags = FakeTagRepository()
    private val store = ImportedRecipeStore()
    private val gemini = FakeGeminiAccount(GeminiState.SetUp(accepted = true))

    private val viewModel by lazy {
        PhotoImportViewModel(AiRouter(FakeSettingsRepository(Settings()), setOf(provider)), photos, tags, store, gemini)
    }

    private val uri1 = Uri.parse("content://media/1")
    private val uri2 = Uri.parse("content://media/2")

    @Before
    fun setUp() {
        tags.cuisines.tryEmit(listOf(Cuisine(1, "Irish")))
        provider.photoRecipe = AiResult.Success(
            AiRecipeDraft(
                name = "Stew",
                type = RecipeType.MAIN,
                minutes = 90,
                portions = 4,
                ingredientLines = listOf("500 g beef", "2 onions"),
                steps = listOf("Simmer."),
                cuisine = "Irish",
                confidence = mapOf(DraftField.PORTIONS to 0.2),
                lineConfidence = listOf(0.9, 0.1),
            ),
        )
    }

    private val pages get() = (viewModel.sheet.value as PhotoImportSheet.Pages).pages

    private fun TestScope.openWithPages(vararg uris: Uri) {
        viewModel.open()
        viewModel.onPagesPicked(uris.toList())
        advanceUntilIdle()
    }

    @Test
    fun `photo import shows when AI can read photos or once the notice is accepted, not otherwise`() = runTest(main.dispatcher) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.available.collect {} }
        advanceUntilIdle()
        assertTrue(viewModel.available.value)

        provider.availability.value = AiAvailability.NeedsConsent
        advanceUntilIdle()
        assertTrue(viewModel.available.value)

        provider.availability.value = AiAvailability.Unavailable(AiAvailability.Reason.Off)
        advanceUntilIdle()
        assertFalse(viewModel.available.value)
    }

    @Test
    fun `pages are read as they're picked or taken, in order, and can be removed`() = runTest(main.dispatcher) {
        openWithPages(uri1, uri2)
        viewModel.onPageTaken(true)
        advanceUntilIdle()

        assertEquals(listOf(uri1, uri2), photos.readPages)
        assertEquals(1, photos.captureReads)
        assertEquals(listOf(1, 2, 3), pages.map { it.single().toInt() })

        viewModel.onRemovePage(1)

        assertEquals(listOf(1, 3), pages.map { it.single().toInt() })
    }

    @Test
    fun `a cancelled capture is discarded and adds nothing`() = runTest(main.dispatcher) {
        viewModel.open()
        viewModel.onPageTaken(false)
        advanceUntilIdle()

        assertEquals(1, photos.captureDiscards)
        assertTrue(pages.isEmpty())
    }

    @Test
    fun `no more than six pages are kept`() = runTest(main.dispatcher) {
        openWithPages(*Array(4) { Uri.parse("content://media/a$it") })
        viewModel.onPagesPicked(List(4) { Uri.parse("content://media/b$it") })
        advanceUntilIdle()

        val sheet = viewModel.sheet.value as PhotoImportSheet.Pages
        assertEquals(PhotoImportSheet.MAX_PAGES, sheet.pages.size)
        assertEquals(0, sheet.room)
    }

    @Test
    fun `a photo that can't be read says so and the rest are kept`() = runTest(main.dispatcher) {
        openWithPages(uri1)
        photos.nextPage = { null }
        viewModel.onPagesPicked(listOf(uri2))
        advanceUntilIdle()

        val sheet = viewModel.sheet.value as PhotoImportSheet.Pages
        assertEquals(1, sheet.pages.size)
        assertEquals(PageProblem.UNREADABLE, sheet.problem)
    }

    @Test
    fun `no camera app says so`() = runTest(main.dispatcher) {
        viewModel.open()

        viewModel.onCameraUnavailable()

        assertEquals(PageProblem.NO_CAMERA, (viewModel.sheet.value as PhotoImportSheet.Pages).problem)
    }

    @Test
    fun `a recipe read opens the form as AI, with the pages and what AI was unsure of`() = runTest(main.dispatcher) {
        openWithPages(uri1, uri2)
        val sent = pages

        viewModel.openForm.test {
            viewModel.onRead()
            advanceUntilIdle()

            val entry = checkNotNull(store.take(awaitItem()))
            assertEquals(sent, (provider.requests.single() as PhotoExtractRequest).pages)
            assertEquals("Stew", entry.recipe.name)
            assertEquals(RecipeSource.AI, entry.source)
            assertEquals("Irish", entry.cuisine)
            assertEquals(sent, entry.pages)
            assertEquals(setOf(UnsureField.SERVINGS), entry.unsure)
            assertEquals(setOf(1), entry.unsureLines)
        }
        assertNull(viewModel.sheet.value)
    }

    @Test
    fun `reading shows the model answering, and Cancel goes back to the pages`() = runTest(main.dispatcher) {
        openWithPages(uri1)
        provider.gate = CompletableDeferred()

        viewModel.onRead()
        runCurrent()
        assertEquals(PhotoImportSheet.Asking("Gemini", AiWaitHint.CLOUD), viewModel.sheet.value)

        advanceTimeBy(AiWait.SLOW_AFTER)
        runCurrent()
        assertEquals(PhotoImportSheet.Asking("Gemini", AiWaitHint.SLOW), viewModel.sheet.value)

        viewModel.onCancel()
        advanceUntilIdle()

        assertEquals(1, provider.cancelled)
        assertEquals(1, pages.size)
    }

    @Test
    fun `the data notice shows first, Not now sends nothing, Turn on accepts and reads`() = runTest(main.dispatcher) {
        // The provider follows the notice, as Gemini does.
        gemini.state.value = GeminiState.SetUp(accepted = false)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            gemini.state.collect { state ->
                provider.availability.value =
                    if ((state as GeminiState.SetUp).accepted) AiAvailability.Available else AiAvailability.NeedsConsent
            }
        }
        openWithPages(uri1)

        viewModel.onRead()
        advanceUntilIdle()
        assertTrue(viewModel.notice.value)
        viewModel.onNoticeDismiss()
        assertFalse(viewModel.notice.value)
        assertTrue(provider.requests.isEmpty())
        assertEquals(1, pages.size)

        viewModel.onRead()
        advanceUntilIdle()
        viewModel.openForm.test {
            viewModel.onNoticeAccept()
            advanceUntilIdle()

            awaitItem()
        }
        assertEquals(GeminiState.SetUp(accepted = true), gemini.state.value)
        assertEquals(1, provider.requests.size)
    }

    @Test
    fun `a failed read offers Try again, which reads again`() = runTest(main.dispatcher) {
        openWithPages(uri1)
        val recipe = provider.photoRecipe
        provider.photoRecipe = AiResult.Failed(AiFailure.BadOutput)

        viewModel.onRead()
        advanceUntilIdle()
        assertEquals(PhotoImportSheet.Failed, viewModel.sheet.value)

        provider.photoRecipe = recipe
        viewModel.openForm.test {
            viewModel.onRead()
            advanceUntilIdle()
            awaitItem()
        }
        assertEquals(2, provider.requests.size)
    }

    @Test
    fun `AI unavailable says why`() = runTest(main.dispatcher) {
        openWithPages(uri1)
        provider.availability.value = AiAvailability.Unavailable(AiAvailability.Reason.Offline)

        viewModel.onRead()
        advanceUntilIdle()

        assertEquals(PhotoImportSheet.Unavailable(R.string.ai_unavailable_offline), viewModel.sheet.value)
    }

    @Test
    fun `Enter it myself opens an empty form with the pages`() = runTest(main.dispatcher) {
        openWithPages(uri1)
        provider.photoRecipe = AiResult.Failed(AiFailure.Error)
        viewModel.onRead()
        advanceUntilIdle()

        viewModel.openForm.test {
            viewModel.onEnterManually()

            val entry = checkNotNull(store.take(awaitItem()))
            assertEquals("", entry.recipe.name)
            assertNull(entry.source)
            assertEquals(1, entry.pages.size)
        }
        assertNull(viewModel.sheet.value)
    }

    @Test
    fun `dismissing stops a read and drops the pages`() = runTest(main.dispatcher) {
        openWithPages(uri1)
        provider.gate = CompletableDeferred()
        viewModel.onRead()
        advanceUntilIdle()

        viewModel.onDismiss()
        advanceUntilIdle()

        assertNull(viewModel.sheet.value)
        assertEquals(1, provider.cancelled)
        viewModel.open()
        assertTrue(pages.isEmpty())
    }
}
