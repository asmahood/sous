package com.asmahood.sous.ai.nano

import app.cash.turbine.test
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiAvailability.Reason
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiSubstituteDraft
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import java.time.Duration
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

// Robolectric for android.util.Log; the model is a fake.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SousTestRunner::class)
class GeminiNanoProviderTest {

    private val client = FakeNanoClient()

    private fun TestScope.provider() = GeminiNanoProvider(client, backgroundScope, testScheduler.timeSource)

    private val substitutes = SubstituteRequest(
        missing = IngredientAmount("Buttermilk", 250.0, "ml"),
        recipeName = "Pancakes",
        dishRole = DishRole.MAIN,
        inStock = listOf("Milk", "Lemon", "Plain yogurt"),
    )

    private val rubs = RubRequest(
        protein = Protein.CHICKEN,
        baseCuisine = null,
        chosenCuisine = null,
        inStock = listOf("Paprika", "Garlic powder", "Olive oil"),
        avoidNames = listOf("Cajun rub"),
    )

    private fun genAi(code: Int) = GenAiException("test", null, code)

    private fun genAi(code: Int, retry: Duration) = GenAiException("test", null, code, retry)

    // Status

    @Test
    fun `it drafts substitutes and rubs only, on the phone`() = runTest {
        val provider = provider()
        assertEquals(setOf(AiTask.SUBSTITUTES, AiTask.RUBS), provider.tasks)
        assertEquals("Gemini Nano", provider.name)
        assertEquals(com.asmahood.sous.ai.AiProvider.Kind.ON_DEVICE, provider.kind)
    }

    @Test
    fun `the model's status maps to availability`() = runTest {
        val provider = provider()
        mapOf(
            FeatureStatus.AVAILABLE to AiAvailability.Available,
            FeatureStatus.DOWNLOADABLE to AiAvailability.NeedsDownload,
            FeatureStatus.UNAVAILABLE to AiAvailability.Unavailable(Reason.NotSupported),
        ).forEach { (status, expected) ->
            client.status = status
            assertEquals("status $status", expected, provider.availability().first())
        }
    }

    @Test
    fun `a status check that fails is not supported`() = runTest {
        client.statusError = IllegalStateException("no AICore")
        assertEquals(AiAvailability.Unavailable(Reason.NotSupported), provider().availability().first())
    }

    // Download

    @Test
    fun `a download reports its progress, then the model is ready`() = runTest {
        client.status = FeatureStatus.DOWNLOADABLE
        val provider = provider()
        provider.availability().test {
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
            provider.download()
            assertEquals(AiAvailability.Downloading(null), awaitItem())
            client.downloadEvents.send(DownloadStatus.DownloadStarted(1_000))
            client.downloadEvents.send(DownloadStatus.DownloadProgress(500))
            assertEquals(AiAvailability.Downloading(0.5f), awaitItem())
            client.status = FeatureStatus.AVAILABLE
            client.downloadEvents.send(DownloadStatus.DownloadCompleted)
            client.downloadEvents.close()
            assertEquals(AiAvailability.Available, awaitItem())
        }
        assertEquals(1, client.downloads)
    }

    @Test
    fun `a failed download offers the download again`() = runTest {
        client.status = FeatureStatus.DOWNLOADABLE
        val provider = provider()
        provider.availability().test {
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
            provider.download()
            assertEquals(AiAvailability.Downloading(null), awaitItem())
            client.downloadEvents.send(DownloadStatus.DownloadFailed(genAi(ErrorCode.NOT_ENOUGH_DISK_SPACE)))
            client.downloadEvents.close()
            assertEquals(AiAvailability.NeedsDownload, awaitItem())

            client.resetDownload()
            provider.download()
            assertEquals(AiAvailability.Downloading(null), awaitItem())
            client.downloadEvents.close()
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
        }
        assertEquals(2, client.downloads)
    }

    @Test
    fun `a download with no progress for three minutes offers the download again`() = runTest {
        client.status = FeatureStatus.DOWNLOADABLE
        val provider = provider()
        provider.availability().test {
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
            provider.download()
            assertEquals(AiAvailability.Downloading(null), awaitItem())
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
            assertEquals(GeminiNanoProvider.STALL_TIMEOUT.inWholeMilliseconds, testScheduler.currentTime)

            client.resetDownload()
            provider.download()
            assertEquals(AiAvailability.Downloading(null), awaitItem())
            client.downloadEvents.close()
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
        }
        assertEquals(2, client.downloads)
    }

    @Test
    fun `progress keeps a slow download going`() = runTest {
        client.status = FeatureStatus.DOWNLOADABLE
        val provider = provider()
        provider.availability().test {
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
            provider.download()
            assertEquals(AiAvailability.Downloading(null), awaitItem())
            client.downloadEvents.send(DownloadStatus.DownloadStarted(1_000))
            testScheduler.advanceTimeBy(150.seconds)
            client.downloadEvents.send(DownloadStatus.DownloadProgress(250))
            assertEquals(AiAvailability.Downloading(0.25f), awaitItem())
            testScheduler.advanceTimeBy(150.seconds)
            client.downloadEvents.send(DownloadStatus.DownloadProgress(500))
            assertEquals(AiAvailability.Downloading(0.5f), awaitItem())
            assertEquals(300_000L, testScheduler.currentTime)
            // Stalls three minutes after the last progress.
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
            assertEquals(480_000L, testScheduler.currentTime)
        }
        assertEquals(1, client.downloads)
    }

    @Test
    fun `a stalled download that finished meanwhile is ready`() = runTest {
        client.status = FeatureStatus.DOWNLOADABLE
        val provider = provider()
        provider.availability().test {
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
            provider.download()
            assertEquals(AiAvailability.Downloading(null), awaitItem())
            client.status = FeatureStatus.AVAILABLE
            assertEquals(AiAvailability.Available, awaitItem())
            assertEquals(GeminiNanoProvider.STALL_TIMEOUT.inWholeMilliseconds, testScheduler.currentTime)
        }
    }

    @Test
    fun `download does nothing unless the model needs one`() = runTest {
        val provider = provider()
        provider.download()
        client.status = FeatureStatus.UNAVAILABLE
        provider.download()
        assertEquals(0, client.downloads)
    }

    @Test
    fun `a second tap while downloading starts nothing`() = runTest {
        client.status = FeatureStatus.DOWNLOADABLE
        val provider = provider()
        provider.availability().test {
            assertEquals(AiAvailability.NeedsDownload, awaitItem())
            provider.download()
            assertEquals(AiAvailability.Downloading(null), awaitItem())
            provider.download()
            assertEquals(1, client.downloads)
            client.downloadEvents.close()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a download started elsewhere is followed`() = runTest {
        client.status = FeatureStatus.DOWNLOADING
        val provider = provider()
        provider.availability().test {
            assertEquals(AiAvailability.Downloading(null), awaitItem())
            client.downloadEvents.send(DownloadStatus.DownloadStarted(200))
            client.downloadEvents.send(DownloadStatus.DownloadProgress(50))
            assertEquals(AiAvailability.Downloading(0.25f), awaitItem())
            assertEquals(1, client.downloads)
            client.status = FeatureStatus.AVAILABLE
            client.downloadEvents.close()
            assertEquals(AiAvailability.Available, awaitItem())
        }
    }

    // Requests

    @Test
    fun `substitutes are read from the model's answer`() = runTest {
        client.answers += "```json\n{\"substitutes\": [{\"ingredient\": \"Plain yogurt\", \"ratio\": 0.75, \"note\": \"thicker\"}]}\n```"
        val result = provider().suggestSubstitutes(substitutes)
        assertEquals(AiResult.Success(listOf(AiSubstituteDraft("Plain yogurt", 0.75, "thicker"))), result)
        val prompt = client.prompts.single()
        assertTrue(prompt.text.contains("Buttermilk (250 ml)"))
        assertEquals(400, prompt.maxOutputTokens)
    }

    @Test
    fun `an answer that isn't a draft is bad output`() = runTest {
        val provider = provider()
        client.answers += "Sorry, I can't help with that."
        assertEquals(AiResult.Failed(AiFailure.BadOutput), provider.suggestSubstitutes(substitutes))
        client.answers.clear()
        client.answers += null
        assertEquals(AiResult.Failed(AiFailure.BadOutput), provider.suggestSubstitutes(substitutes))
    }

    @Test
    fun `a prompt over the window is too long and never runs`() = runTest {
        client.limit = 4000
        client.tokens = 4000 - 400 + 1
        assertEquals(AiResult.Failed(AiFailure.TooLong), provider().suggestSubstitutes(substitutes))
        assertTrue(client.prompts.isEmpty())
    }

    @Test
    fun `a prompt that just fits runs`() = runTest {
        client.limit = 4000
        client.tokens = 4000 - 400
        client.answers += """{"substitutes": []}"""
        assertEquals(AiResult.Success(emptyList<AiSubstituteDraft>()), provider().suggestSubstitutes(substitutes))
    }

    @Test
    fun `the model refusing a large request is too long`() = runTest {
        client.answers += genAi(ErrorCode.REQUEST_TOO_LARGE)
        assertEquals(AiResult.Failed(AiFailure.TooLong), provider().suggestSubstitutes(substitutes))
    }

    @Test
    fun `a busy model is retried with backoff`() = runTest {
        client.answers += genAi(ErrorCode.BUSY)
        client.answers += genAi(ErrorCode.BUSY)
        client.answers += """{"substitutes": [{"ingredient": "Milk", "ratio": 1}]}"""
        val result = provider().suggestSubstitutes(substitutes)
        assertEquals(AiResult.Success(listOf(AiSubstituteDraft("Milk", 1.0))), result)
        assertEquals(3, client.prompts.size)
        assertEquals(1_500L, testScheduler.currentTime)
    }

    @Test
    fun `a model that stays busy is busy after three retries`() = runTest {
        client.answers += genAi(ErrorCode.BUSY)
        assertEquals(AiResult.Failed(AiFailure.Busy), provider().suggestSubstitutes(substitutes))
        assertEquals(4, client.prompts.size)
        assertEquals(3_500L, testScheduler.currentTime)
    }

    @Test
    fun `a busy model's own retry delay is honoured, up to five seconds`() = runTest {
        client.answers += genAi(ErrorCode.BUSY, Duration.ofSeconds(3))
        client.answers += genAi(ErrorCode.BUSY, Duration.ofSeconds(60))
        client.answers += """{"substitutes": []}"""
        provider().suggestSubstitutes(substitutes)
        assertEquals(3_000L + 5_000L, testScheduler.currentTime)
    }

    @Test
    fun `the battery quota makes it unavailable until the retry delay passes`() = runTest {
        client.answers += genAi(ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED, Duration.ofSeconds(30))
        val provider = provider()
        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(Reason.Quota)), provider.suggestSubstitutes(substitutes))
        provider.availability().test {
            assertEquals(AiAvailability.Unavailable(Reason.Quota), awaitItem())
            assertEquals(AiAvailability.Available, awaitItem())
            assertEquals(30_000L, testScheduler.currentTime)
        }
    }

    @Test
    fun `a quota without a retry delay waits a minute`() = runTest {
        client.answers += genAi(ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED)
        val provider = provider()
        provider.suggestSubstitutes(substitutes)
        provider.availability().test {
            assertEquals(AiAvailability.Unavailable(Reason.Quota), awaitItem())
            assertEquals(AiAvailability.Available, awaitItem())
            assertEquals(60_000L, testScheduler.currentTime)
        }
    }

    @Test
    fun `errors that mean the phone can't run it are not supported`() = runTest {
        val provider = provider()
        listOf(
            ErrorCode.NOT_AVAILABLE,
            ErrorCode.NOT_SUPPORTED,
            ErrorCode.FEATURE_NOT_FOUND,
            ErrorCode.AICORE_INCOMPATIBLE,
            ErrorCode.NEEDS_SYSTEM_UPDATE,
        ).forEach { code ->
            client.answers.clear()
            client.answers += genAi(code)
            assertEquals(
                "code $code",
                AiResult.Unavailable(AiAvailability.Unavailable(Reason.NotSupported)),
                provider.suggestSubstitutes(substitutes),
            )
        }
    }

    @Test
    fun `background use and other failures are errors`() = runTest {
        val provider = provider()
        listOf(
            genAi(ErrorCode.BACKGROUND_USE_BLOCKED),
            genAi(ErrorCode.RESPONSE_GENERATION_ERROR),
            genAi(ErrorCode.UNKNOWN),
            IllegalStateException("boom"),
        ).forEach { error ->
            client.answers.clear()
            client.answers += error
            assertEquals("$error", AiResult.Failed(AiFailure.Error), provider.suggestSubstitutes(substitutes))
        }
    }

    @Test
    fun `cancellation is not mapped`() = runTest {
        client.answers += CancellationException("left the screen")
        try {
            provider().suggestSubstitutes(substitutes)
            fail("expected cancellation")
        } catch (e: CancellationException) {
            assertEquals("left the screen", e.message)
        }
    }

    @Test
    fun `rubs keep the kind asked for that the user doesn't have`() = runTest {
        client.answers += ANSWER
        val result = provider().suggestRubs(rubs) as AiResult.Success<List<AiRecipeDraft>>
        assertEquals(
            listOf("Smoky rub" to RecipeType.SPICE_RUB, "Plain rub" to RecipeType.SPICE_RUB),
            result.value.map { it.name to it.type },
        )
        assertEquals(setOf(Protein.CHICKEN), result.value.first().suits)
        assertEquals(NanoPrompts.RUBS_MAX_OUTPUT_TOKENS, client.prompts.single().maxOutputTokens)
    }

    @Test
    fun `marinades keep marinades, an untyped idea counting as one`() = runTest {
        client.answers += ANSWER
        val result = provider().suggestRubs(rubs.copy(kind = SeasoningKind.MARINADE)) as AiResult.Success<List<AiRecipeDraft>>
        assertEquals(
            listOf("Garlic oil marinade" to RecipeType.MARINADE, "Plain rub" to RecipeType.MARINADE),
            result.value.map { it.name to it.type },
        )
    }

    @Test
    fun `a side's glazes keep glazes, an untyped idea counting as one (#367)`() = runTest {
        client.answers += """{"recipes": [{"name": "Honey glaze", "type": "glaze", "ingredients": ["1 tbsp honey"]}, """ +
            """{"name": "Smoky rub", "type": "rub", "ingredients": ["1 tbsp paprika"]}, {"name": "Plain", "ingredients": ["1 tsp butter"]}]}"""
        val result = provider().suggestRubs(rubs.copy(kind = SeasoningKind.GLAZE)) as AiResult.Success<List<AiRecipeDraft>>
        assertEquals(listOf("Honey glaze" to RecipeType.GLAZE, "Plain" to RecipeType.GLAZE), result.value.map { it.name to it.type })
    }

    @Test
    fun `recipe ideas and photos are not supported`() = runTest {
        val provider = provider()
        val notSupported = AiResult.Unavailable(AiAvailability.Unavailable(Reason.NotSupported))
        assertEquals(
            notSupported,
            provider.generateRecipes(RecipeIdeasRequest(IdeaKind.SNACK, null, null, 2, emptyList(), emptyList(), emptyList())),
        )
        assertEquals(
            notSupported,
            provider.generateMeals(RecipeIdeasRequest(IdeaKind.MEAL, null, null, 2, emptyList(), emptyList(), emptyList())),
        )
        assertEquals(notSupported, provider.extractRecipeFromPhotos(PhotoExtractRequest(emptyList())))
        assertTrue(client.prompts.isEmpty())
    }

    private companion object {
        val ANSWER = """
            {"recipes": [
              {"name": "Smoky rub", "type": "rub", "ingredients": ["1 tbsp paprika"], "suits": ["chicken"]},
              {"name": "Garlic oil marinade", "type": "marinade", "ingredients": ["2 tbsp olive oil"]},
              {"name": "Roast chicken", "type": "main", "ingredients": ["1 chicken"]},
              {"name": "Plain rub", "ingredients": ["1 tsp garlic powder"]},
              {"name": "cajun rub", "type": "rub", "ingredients": ["1 tsp cayenne"]}
            ]}
        """.trimIndent()
    }
}
