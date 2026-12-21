package com.asmahood.sous.ai.gemini

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiAvailability.Reason
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiProgress
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.chatgpt.FakeNetworkMonitor
import com.asmahood.sous.ai.chatgpt.JvmCipher
import com.asmahood.sous.ai.chatgpt.MutableClock
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.testTimeSource
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SousTestRunner::class)
class GeminiProviderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val client = FakeGeminiClient()
    private val network = FakeNetworkMonitor()

    /** 2026-12-20 20:00 UTC = 12:00 Pacific, so the daily limit resets in 12 hours. */
    private val clock = MutableClock(Instant.parse("2026-12-20T20:00:00Z"))
    private val dir by lazy { folder.newFolder("gemini") }
    private val cipher = JvmCipher()
    private val store by lazy { GeminiStore(dir, cipher) }

    private val ideas = RecipeIdeasRequest(
        type = RecipeType.MAIN,
        cuisine = "Greek",
        maxMinutes = 30,
        portions = 2,
        mustUse = listOf("Spinach"),
        inventory = listOf(InventoryLine("Spinach", 200.0, "g", useSoon = true), InventoryLine("Feta")),
        avoidNames = listOf("Spanakopita"),
    )

    private val substitutes = SubstituteRequest(
        missing = IngredientAmount("Buttermilk", 1.0, "cup"),
        recipeName = "Pancakes",
        dishRole = DishRole.MAIN,
        inStock = listOf("Milk", "Lemon"),
    )

    private fun recipesJson(vararg names: String, type: String = "main") =
        """{"recipes": [${names.joinToString { """{"name": "$it", "type": "$type", "ingredients": ["200 g spinach"]}""" }}]}"""

    /** Runs [block] with a provider over [store]; [setup] is saved first. */
    private fun test(setup: GeminiSetup? = GeminiSetup(TEST_CONFIG, accepted = true), block: suspend TestScope.(GeminiProvider) -> Unit) =
        runTest {
            setup?.let(store::write)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val appScope = CoroutineScope(SupervisorJob() + dispatcher)
            val provider = GeminiProvider(store, client, network, testTimeSource, clock, appScope, dispatcher)
            try {
                provider.state.first { it != GeminiState.Loading }
                block(provider)
            } finally {
                appScope.cancel()
            }
        }

    private suspend fun GeminiProvider.now() = availability().first()

    @Test
    fun `it is the Gemini cloud AI for every task`() = test { gemini ->
        assertEquals(CloudAi.GEMINI, gemini.cloud)
        assertEquals(AiTask.entries.toSet(), gemini.tasks)
    }

    @Test
    fun `not set up, it is unavailable for that reason and never called`() = test(setup = null) { gemini ->
        assertEquals(GeminiState.NotSetUp, gemini.state.value)
        assertEquals(AiAvailability.Unavailable(Reason.NotSetUp), gemini.now())
        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(Reason.NotSetUp)), gemini.generateRecipes(ideas))
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun `set up but not turned on, it needs consent and sends nothing`() = test(GeminiSetup(TEST_CONFIG)) { gemini ->
        assertEquals(AiAvailability.NeedsConsent, gemini.now())
        assertEquals(AiResult.Unavailable(AiAvailability.NeedsConsent), gemini.generateRecipes(ideas))
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun `accepting is remembered and setting up again keeps it`() = test(GeminiSetup(TEST_CONFIG)) { gemini ->
        gemini.setAccepted(true)
        assertEquals(AiAvailability.Available, gemini.now())
        assertEquals(GeminiSetup(TEST_CONFIG, accepted = true), store.read())

        gemini.setUp(TEST_CONFIG.copy(projectId = "sous-other"))
        assertEquals(GeminiState.SetUp(accepted = true), gemini.state.value)
        assertEquals(GeminiSetup(TEST_CONFIG.copy(projectId = "sous-other"), accepted = true), store.read())

        gemini.setAccepted(false)
        assertEquals(AiAvailability.NeedsConsent, gemini.now())
    }

    @Test
    fun `remove deletes the setup and the consent`() = test { gemini ->
        gemini.remove()
        assertEquals(GeminiState.NotSetUp, gemini.state.value)
        assertEquals(null, store.read())
        assertEquals(1, client.resets)
        assertEquals(null, gemini.appCheckSecret())
    }

    @Test
    fun `the App Check secret comes from the client once set up`() = test { gemini ->
        assertEquals("debug-secret-1", gemini.appCheckSecret())
    }

    @Test
    fun `recipe ideas go with the recipes schema, at most three come back`() = test { gemini ->
        client.reply(recipesJson("A", "B", "C", "D"))

        val result = gemini.generateRecipes(ideas)

        assertEquals(listOf("A", "B", "C"), (result as AiResult.Success).value.map { it.name })
        val call = client.calls.single()
        assertEquals(GeminiShape.RECIPES, call.shape)
        assertEquals(TEST_CONFIG, call.config)
        assertTrue(call.prompt.text.contains("Spinach (200 g), use soon"))
        assertTrue(call.prompt.text.contains("Spanakopita"))
        assertTrue(call.prompt.images.isEmpty())
    }

    @Test
    fun `photos go as images and the first recipe is read`() = test { gemini ->
        client.reply(recipesJson("Pancakes"))
        val page = byteArrayOf(1, 2, 3)

        val result = gemini.extractRecipeFromPhotos(PhotoExtractRequest(listOf(page)))

        assertEquals("Pancakes", (result as AiResult.Success).value.name)
        assertEquals(listOf(page), client.calls.single().prompt.images)
        assertEquals(GeminiShape.RECIPES, client.calls.single().shape)
    }

    @Test
    fun `substitutes use their own schema`() = test { gemini ->
        client.reply("""{"substitutes": [{"for": "1 cup", "parts": [{"ingredient": "Milk", "amount": "1 cup"}]}]}""")

        val result = gemini.suggestSubstitutes(substitutes)

        assertEquals("Milk", (result as AiResult.Success).value.single().parts.single().ingredientName)
        assertEquals(GeminiShape.SUBSTITUTES, client.calls.single().shape)
    }

    @Test
    fun `rubs keep only the kind asked for`() = test { gemini ->
        client.reply("""{"recipes": [{"name": "Herb rub", "type": "rub", "ingredients": ["1 tsp thyme"]},
            {"name": "Lemon marinade", "type": "marinade", "ingredients": ["1 lemon"]}]}""")
        val request = RubRequest(Protein.CHICKEN, null, null, listOf("Thyme"), avoidNames = emptyList())

        val result = gemini.suggestRubs(request)

        assertEquals(listOf("Herb rub"), (result as AiResult.Success).value.map { it.name })
    }

    @Test
    fun `offline, it says so without calling`() = test { gemini ->
        network.online.value = false
        assertEquals(AiAvailability.Unavailable(Reason.Offline), gemini.now())
        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(Reason.Offline)), gemini.generateRecipes(ideas))
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun `a lost connection mid-request is offline`() = test { gemini ->
        client.fail(GeminiException.Kind.OFFLINE)
        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(Reason.Offline)), gemini.generateRecipes(ideas))
    }

    @Test
    fun `a per-minute limit holds for a minute`() = test { gemini ->
        client.fail(GeminiException.Kind.QUOTA)

        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(Reason.Quota)), gemini.generateRecipes(ideas))
        assertEquals(AiAvailability.Unavailable(Reason.Quota), gemini.now())
        advanceTimeBy(GeminiProvider.QUOTA_WAIT + 1.seconds)
        assertEquals(AiAvailability.Available, gemini.now())
    }

    @Test
    fun `a daily limit holds until midnight Pacific`() = test { gemini ->
        client.fail(GeminiException.Kind.QUOTA_DAILY)

        gemini.generateRecipes(ideas)
        advanceTimeBy(11.hours + 59.minutes)
        assertEquals(AiAvailability.Unavailable(Reason.Quota), gemini.now())
        advanceTimeBy(2.minutes)
        assertEquals(AiAvailability.Available, gemini.now())
    }

    @Test
    fun `a busy service is tried once more, and the retry is reported`() = test { gemini ->
        client.fail(GeminiException.Kind.BUSY).reply(recipesJson("A"))
        var retries = 0
        val result = withContext(AiProgress(onCalling = {}, onRetrying = { retries++ })) { gemini.generateRecipes(ideas) }
        assertTrue(result is AiResult.Success)
        assertEquals(2, client.calls.size)
        assertEquals(1, retries)
    }

    @Test
    fun `a stuck first attempt stops at the attempt timeout and the retry answers`() = test { gemini ->
        client.hang().reply(recipesJson("A"))
        var retries = 0
        val started = currentTime

        val result = withContext(AiProgress(onCalling = {}, onRetrying = { retries++ })) { gemini.generateRecipes(ideas) }

        assertTrue(result is AiResult.Success)
        assertEquals(2, client.calls.size)
        assertEquals(1, retries)
        assertEquals((GeminiProvider.ATTEMPT_TIMEOUT + GeminiProvider.BUSY_RETRY_DELAY).inWholeMilliseconds, currentTime - started)
    }

    @Test
    fun `two stuck attempts are Busy after the bounded wait of about 2 minutes`() = test { gemini ->
        client.hang().hang()
        val started = currentTime

        assertEquals(AiResult.Failed(AiFailure.Busy), gemini.generateRecipes(ideas))
        assertEquals(GeminiProvider.MAX_WAIT.inWholeMilliseconds, currentTime - started)
        assertTrue(GeminiProvider.MAX_WAIT <= 2.minutes + 1.seconds)
        assertEquals(2, client.calls.size)
    }

    @Test
    fun `a slow answer inside the attempt timeout isn't cut short`() = test { gemini ->
        client.replyAfter(GeminiProvider.ATTEMPT_TIMEOUT - 1.seconds, recipesJson("A"))

        assertTrue(gemini.generateRecipes(ideas) is AiResult.Success)
        assertEquals(1, client.calls.size)
    }

    @Test
    fun `busy twice is Busy`() = test { gemini ->
        client.fail(GeminiException.Kind.BUSY).fail(GeminiException.Kind.BUSY)
        assertEquals(AiResult.Failed(AiFailure.Busy), gemini.generateRecipes(ideas))
    }

    @Test
    fun `a refused App Check is remembered for the Settings row until set up again`() = test { gemini ->
        client.fail(GeminiException.Kind.APP_CHECK_REFUSED)

        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(Reason.NotSetUp)), gemini.generateRecipes(ideas))
        assertEquals(GeminiState.SetUp(accepted = true, problem = GeminiProblem.APP_CHECK_REFUSED), gemini.state.value)
        assertEquals(AiAvailability.Unavailable(Reason.NotSetUp), gemini.now())

        gemini.setUp(TEST_CONFIG)
        assertEquals(AiAvailability.Available, gemini.now())
    }

    @Test
    fun `a refused key and a disabled API are setup problems too`() = test { gemini ->
        client.fail(GeminiException.Kind.KEY_REFUSED)
        gemini.generateRecipes(ideas)
        assertEquals(GeminiProblem.KEY_REFUSED, (gemini.state.value as GeminiState.SetUp).problem)

        gemini.setUp(TEST_CONFIG)
        client.fail(GeminiException.Kind.NOT_ENABLED)
        gemini.generateRecipes(ideas)
        assertEquals(GeminiProblem.NOT_ENABLED, (gemini.state.value as GeminiState.SetUp).problem)
    }

    @Test
    fun `other failures map onto the router's`() = test { gemini ->
        client.fail(GeminiException.Kind.BAD_REPLY).fail(GeminiException.Kind.TOO_LONG)
            .fail(GeminiException.Kind.LOCATION).fail(GeminiException.Kind.OTHER).reply("no json here")

        assertEquals(AiResult.Failed(AiFailure.BadOutput), gemini.generateRecipes(ideas))
        assertEquals(AiResult.Failed(AiFailure.TooLong), gemini.generateRecipes(ideas))
        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(Reason.NotSupported)), gemini.generateRecipes(ideas))
        assertEquals(AiResult.Failed(AiFailure.Error), gemini.generateRecipes(ideas))
        assertEquals(AiResult.Failed(AiFailure.BadOutput), gemini.generateRecipes(ideas))
    }
}
