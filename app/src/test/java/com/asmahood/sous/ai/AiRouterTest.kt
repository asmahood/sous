package com.asmahood.sous.ai

import app.cash.turbine.test
import com.asmahood.sous.ai.AiAvailability.Reason
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class AiRouterTest {

    private val settings = FakeSettingsRepository(Settings())

    private val nano = FakeAiProvider(
        name = "Nano",
        kind = AiProvider.Kind.ON_DEVICE,
        tasks = setOf(AiTask.SUBSTITUTES, AiTask.RUBS),
    )
    private val cloud = FakeAiProvider(name = "Cloud", kind = AiProvider.Kind.CLOUD)

    private fun router(vararg providers: AiProvider) = AiRouter(settings, providers.toSet())

    private val request = SubstituteRequest(
        missing = IngredientAmount("Sour cream", 120.0, "g"),
        recipeName = "Chili",
        dishRole = DishRole.MAIN,
        inStock = listOf("Greek yogurt", "Lime"),
    )

    private val ideas = RecipeIdeasRequest(
        type = RecipeType.MAIN,
        cuisine = null,
        maxMinutes = 30,
        portions = 2,
        mustUse = emptyList(),
        inventory = listOf(InventoryLine("Spinach", 200.0, "g", useSoon = true)),
        avoidNames = emptyList(),
    )

    private val yogurt = AiSubstituteDraft("Greek yogurt", 1.0, "less rich")

    private fun unavailable(reason: Reason) = AiAvailability.Unavailable(reason)

    // ---- Selection and fallback ----

    @Test
    fun `on-device runs first, whatever the order providers come in`() = runTest {
        nano.substitutes = AiResult.Success(listOf(yogurt))

        val result = router(cloud, nano).suggestSubstitutes(request)

        assertEquals(AiResult.Success(listOf(yogurt)), result)
        assertEquals(listOf<Any>(request), nano.requests)
        assertTrue(cloud.requests.isEmpty())
    }

    @Test
    fun `the preferred cloud AI is tried first after on-device, and the other one after it`() = runTest {
        val gemini = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD, cloud = CloudAi.GEMINI)
        val chatGpt = FakeAiProvider(name = "ChatGPT", kind = AiProvider.Kind.CLOUD, cloud = CloudAi.CHATGPT)
        val router = router(chatGpt, gemini, nano)

        router.generateRecipes(ideas)
        assertEquals(1, gemini.requests.size)
        assertTrue(chatGpt.requests.isEmpty())
        assertEquals(listOf("Nano", "Gemini", "ChatGPT"), router.providers().first().map { it.provider.name })

        settings.setPreferredCloudAi(CloudAi.CHATGPT)
        router.generateRecipes(ideas)
        assertEquals(1, chatGpt.requests.size)
        assertEquals(listOf("Nano", "ChatGPT", "Gemini"), router.providers().first().map { it.provider.name })

        chatGpt.availability.value = unavailable(Reason.NotSignedIn)
        router.generateRecipes(ideas)
        assertEquals(2, gemini.requests.size)
    }

    @Test
    fun `ChatGPT as the only cloud AI is used whatever the preference`() = runTest {
        val chatGpt = FakeAiProvider(name = "ChatGPT", kind = AiProvider.Kind.CLOUD, cloud = CloudAi.CHATGPT)

        val result = router(nano, chatGpt).generateRecipes(ideas)

        assertEquals(AiResult.Success(emptyList<AiRecipeDraft>()), result)
        assertEquals(listOf<Any>(ideas), chatGpt.requests)
    }

    @Test
    fun `a task on-device can't do goes to the cloud`() = runTest {
        val result = router(nano, cloud).generateRecipes(ideas)

        assertEquals(AiResult.Success(emptyList<AiRecipeDraft>()), result)
        assertTrue(nano.requests.isEmpty())
        assertEquals(listOf<Any>(ideas), cloud.requests)
    }

    @Test
    fun `chat skips the on-device model and follows the preferred cloud AI`() = runTest {
        val gemini = FakeAiProvider(name = "Gemini", kind = AiProvider.Kind.CLOUD, cloud = CloudAi.GEMINI)
        val chatGpt = FakeAiProvider(name = "ChatGPT", kind = AiProvider.Kind.CLOUD, cloud = CloudAi.CHATGPT)
        val router = router(nano, chatGpt, gemini)
        val chat = ChatRequest(listOf(ChatTurn.user("What can I cook?")), KitchenContext(emptyList(), emptyList(), emptyList(), emptyList()))

        assertEquals(AiResult.Success(ChatReply("Hello")), router.chat(chat))
        assertTrue(nano.requests.isEmpty())
        assertEquals(listOf<Any>(chat), gemini.requests)

        settings.setPreferredCloudAi(CloudAi.CHATGPT)
        router.chat(chat)
        assertEquals(listOf<Any>(chat), chatGpt.requests)
    }

    @Test
    fun `chat with only the on-device model is not supported`() = runTest {
        val router = router(nano)
        val chat = ChatRequest(listOf(ChatTurn.user("Hi")), KitchenContext(emptyList(), emptyList(), emptyList(), emptyList()))

        assertEquals(unavailable(Reason.NotSupported), router.availability(AiTask.CHAT).first())
        assertEquals(AiResult.Unavailable(unavailable(Reason.NotSupported)), router.chat(chat))
        assertTrue(nano.requests.isEmpty())
    }

    @Test
    fun `a provider that isn't ready is skipped without being called`() = runTest {
        listOf(AiAvailability.NeedsDownload, AiAvailability.Downloading(0.5f), AiAvailability.NeedsConsent, unavailable(Reason.Quota))
            .forEach { state ->
                nano.availability.value = state
                nano.requests.clear()
                cloud.substitutes = AiResult.Success(listOf(yogurt))

                assertEquals(AiResult.Success(listOf(yogurt)), router(nano, cloud).suggestSubstitutes(request))
                assertTrue("$state", nano.requests.isEmpty())
            }
    }

    @Test
    fun `falls back when a provider can't answer`() = runTest {
        cloud.substitutes = AiResult.Success(listOf(yogurt))
        listOf(
            AiResult.Unavailable(unavailable(Reason.Quota)),
            AiResult.Failed(AiFailure.TooLong),
            AiResult.Failed(AiFailure.Busy),
            AiResult.Failed(AiFailure.Error),
        ).forEach { outcome ->
            nano.substitutes = outcome

            assertEquals("after $outcome", AiResult.Success(listOf(yogurt)), router(nano, cloud).suggestSubstitutes(request))
        }
    }

    @Test
    fun `falls back when a provider throws`() = runTest {
        nano.throwing = IllegalStateException("model crashed")
        cloud.substitutes = AiResult.Success(listOf(yogurt))

        assertEquals(AiResult.Success(listOf(yogurt)), router(nano, cloud).suggestSubstitutes(request))
    }

    @Test
    fun `each provider called is reported, so the sheet names the one answering after a fallback`() = runTest {
        val offline = FakeAiProvider(name = "Offline", kind = AiProvider.Kind.CLOUD, initial = unavailable(Reason.Offline))
        nano.substitutes = AiResult.Failed(AiFailure.Busy)
        cloud.substitutes = AiResult.Success(listOf(yogurt))
        val called = mutableListOf<String>()

        val result = withContext(AiProgress(onCalling = { called += it.name }, onRetrying = {})) {
            router(nano, offline, cloud).suggestSubstitutes(request)
        }

        assertEquals(AiResult.Success(listOf(yogurt)), result)
        assertEquals(listOf("Nano", "Cloud"), called)
    }

    @Test
    fun `cancellation isn't swallowed`() = runTest {
        nano.throwing = CancellationException("left the screen")

        val error = runCatching { router(nano, cloud).suggestSubstitutes(request) }.exceptionOrNull()

        assertTrue(error is CancellationException)
        assertTrue(cloud.requests.isEmpty())
    }

    @Test
    fun `bad output is returned without falling back`() = runTest {
        nano.substitutes = AiResult.Failed(AiFailure.BadOutput)

        assertEquals(AiResult.Failed(AiFailure.BadOutput), router(nano, cloud).suggestSubstitutes(request))
        assertTrue(cloud.requests.isEmpty())
    }

    @Test
    fun `when every provider fails, the closest outcome is returned`() = runTest {
        nano.substitutes = AiResult.Failed(AiFailure.TooLong)
        cloud.availability.value = unavailable(Reason.Offline)

        assertEquals(AiResult.Failed(AiFailure.TooLong), router(nano, cloud).suggestSubstitutes(request))

        nano.availability.value = unavailable(Reason.NotSupported)
        assertEquals(AiResult.Unavailable(unavailable(Reason.Offline)), router(nano, cloud).suggestSubstitutes(request))
    }

    @Test
    fun `no provider for the task is not supported`() = runTest {
        assertEquals(AiResult.Unavailable(unavailable(Reason.NotSupported)), router(nano).generateRecipes(ideas))
        assertEquals(AiResult.Unavailable(unavailable(Reason.NotSupported)), router().suggestSubstitutes(request))
    }

    @Test
    fun `with AI off nothing is called`() = runTest {
        settings.setAiEnabled(false)
        val router = router(nano, cloud)

        assertEquals(AiResult.Unavailable(unavailable(Reason.Off)), router.suggestSubstitutes(request))
        assertEquals(AiResult.Unavailable(unavailable(Reason.Off)), router.suggestRubs(RubRequest(null, null, null, emptyList(), emptyList())))
        assertEquals(AiResult.Unavailable(unavailable(Reason.Off)), router.generateRecipes(ideas))
        assertEquals(AiResult.Unavailable(unavailable(Reason.Off)), router.extractRecipeFromPhotos(PhotoExtractRequest(emptyList())))
        assertTrue(nano.requests.isEmpty())
        assertTrue(cloud.requests.isEmpty())
    }

    // ---- Availability ----

    @Test
    fun `available when the first provider that can is ready`() = runTest {
        nano.availability.value = unavailable(Reason.Quota)

        assertEquals(AiAvailability.Available, router(nano, cloud).availability(AiTask.SUBSTITUTES).first())
    }

    @Test
    fun `availability reports the most actionable reason`() = runTest {
        suspend fun reported(nanoState: AiAvailability, cloudState: AiAvailability): AiAvailability {
            nano.availability.value = nanoState
            cloud.availability.value = cloudState
            return router(nano, cloud).availability(AiTask.SUBSTITUTES).first()
        }

        assertEquals(AiAvailability.Downloading(0.2f), reported(AiAvailability.Downloading(0.2f), unavailable(Reason.Offline)))
        assertEquals(AiAvailability.NeedsDownload, reported(AiAvailability.NeedsDownload, AiAvailability.NeedsConsent))
        assertEquals(AiAvailability.NeedsConsent, reported(unavailable(Reason.NotSupported), AiAvailability.NeedsConsent))
        assertEquals(unavailable(Reason.Offline), reported(unavailable(Reason.NotSupported), unavailable(Reason.Offline)))
        assertEquals(unavailable(Reason.Offline), reported(unavailable(Reason.Quota), unavailable(Reason.Offline)))
        assertEquals(unavailable(Reason.Quota), reported(unavailable(Reason.Quota), unavailable(Reason.NotSignedIn)))
        assertEquals(unavailable(Reason.NotSignedIn), reported(unavailable(Reason.NotSupported), unavailable(Reason.NotSignedIn)))
        assertEquals(unavailable(Reason.NotSetUp), reported(unavailable(Reason.NotSignedIn), unavailable(Reason.NotSetUp)))
        assertEquals(unavailable(Reason.Quota), reported(unavailable(Reason.Quota), unavailable(Reason.NotSetUp)))
    }

    @Test
    fun `availability with no provider for the task is not supported`() = runTest {
        assertEquals(unavailable(Reason.NotSupported), router(nano).availability(AiTask.PHOTO_EXTRACT).first())
        assertEquals(unavailable(Reason.NotSupported), router().availability(AiTask.SUBSTITUTES).first())
    }

    @Test
    fun `availability follows the switch and the providers`() = runTest {
        router(nano).availability(AiTask.SUBSTITUTES).test {
            assertEquals(AiAvailability.Available, awaitItem())

            settings.setAiEnabled(false)
            assertEquals(unavailable(Reason.Off), awaitItem())

            nano.availability.value = AiAvailability.NeedsDownload
            expectNoEvents()

            settings.settings.update { it.copy(aiEnabled = true) }
            assertEquals(AiAvailability.NeedsDownload, awaitItem())

            nano.availability.value = AiAvailability.Downloading(0.5f)
            assertEquals(AiAvailability.Downloading(0.5f), awaitItem())
        }
    }

    @Test
    fun `providers lists each with its status, on-device first`() = runTest {
        cloud.availability.value = AiAvailability.NeedsConsent

        assertEquals(
            listOf(AiProviderStatus(nano, AiAvailability.Available), AiProviderStatus(cloud, AiAvailability.NeedsConsent)),
            router(cloud, nano).providers().first(),
        )
        assertEquals(emptyList<AiProviderStatus>(), router().providers().first())
    }

    @Test
    fun `download passes through to the provider`() = runTest {
        router(nano).download(nano)

        assertEquals(1, nano.downloads)
    }
}
