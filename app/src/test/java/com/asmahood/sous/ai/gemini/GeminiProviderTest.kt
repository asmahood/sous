package com.asmahood.sous.ai.gemini

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiAvailability.Reason
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.ExistingRecipe
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.AiProgress
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.chatgpt.ChatGptPrompts
import com.asmahood.sous.ai.AiCookPlanLine
import com.asmahood.sous.ai.CookPlanDish
import com.asmahood.sous.ai.CookPlanRequest
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.ChatCard
import com.asmahood.sous.ai.ChatReply
import com.asmahood.sous.ai.ChatRequest
import com.asmahood.sous.ai.ChatTurn
import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.KitchenContext
import com.asmahood.sous.ai.KitchenRecipe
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
        kind = IdeaKind.SNACK,
        cuisine = "Greek",
        maxMinutes = 30,
        portions = 2,
        mustUse = listOf("Spinach"),
        inventory = listOf(InventoryLine("Spinach", 200.0, "g", useSoon = true), InventoryLine("Feta")),
        existing = listOf(ExistingRecipe("Spanakopita", "Greek")),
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
    fun `meal ideas go with the meals schema, at most three come back (#398)`() = test { gemini ->
        val four = (1..4).joinToString { """{"main": {"name": "Meal $it", "ingredients": ["200 g rice"]}}""" }
        client.reply("""{"meals": [$four]}""")

        val result = gemini.generateMeals(ideas.copy(kind = IdeaKind.MEAL))

        assertEquals(listOf("Meal 1", "Meal 2", "Meal 3"), (result as AiResult.Success).value.map { it.main.name })
        val call = client.calls.single()
        assertEquals(GeminiShape.MEALS, call.shape)
        assertTrue(call.prompt.text.contains("whole meals"))
        assertTrue(call.prompt.text.contains("Spanakopita (Greek)"))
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
    fun `a cooking plan uses its own schema and the shared prompt`() = test { gemini ->
        client.reply("""{"lines": [{"minutes_before": 30, "dish": "D1", "text": "Start the stew."}]}""")
        val request = CookPlanRequest(listOf(CookPlanDish("D1", "Stew", DishRole.MAIN, emptyList(), emptyList(), 10, 20)), minutesUntilEat = 30)

        val result = gemini.cookPlan(request)

        assertEquals(AiResult.Success(listOf(AiCookPlanLine(30, "D1", "Start the stew."))), result)
        val call = client.calls.single()
        assertEquals(GeminiShape.COOK_PLAN, call.shape)
        assertEquals(GeminiModel.FLASH_LITE_3_5, call.model)
        assertEquals(ChatGptPrompts.cookPlan(request).text, call.prompt.text)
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
    fun `recipe ideas, substitutes and rubs start with 3_5 Flash Lite, photos with 3_8 Flash`() = test { gemini ->
        client.reply(recipesJson("A"))
            .reply("""{"substitutes": [{"for": "1 cup", "parts": [{"ingredient": "Milk", "amount": "1 cup"}]}]}""")
            .reply(recipesJson("Herb rub", type = "rub"))
            .reply(recipesJson("Pancakes"))

        gemini.generateRecipes(ideas)
        gemini.suggestSubstitutes(substitutes)
        gemini.suggestRubs(RubRequest(Protein.CHICKEN, null, null, listOf("Thyme"), avoidNames = emptyList()))
        gemini.extractRecipeFromPhotos(PhotoExtractRequest(listOf(byteArrayOf(1))))

        assertEquals(
            listOf(GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_3_8),
            client.models,
        )
        assertEquals(GeminiUsage(answeredBy = GeminiModel.FLASH_3_8), gemini.usage.first())
    }

    @Test
    fun `each chain holds every model, Flash Lite first except for photos`() {
        val lite = listOf(GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_1, GeminiModel.FLASH_3_8)
        assertEquals(lite, GeminiProvider.CHAINS[AiTask.RECIPES])
        assertEquals(lite, GeminiProvider.CHAINS[AiTask.SUBSTITUTES])
        assertEquals(lite, GeminiProvider.CHAINS[AiTask.RUBS])
        assertEquals(lite, GeminiProvider.CHAINS[AiTask.COOK_PLAN])
        assertEquals(
            listOf(GeminiModel.FLASH_3_8, GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_1),
            GeminiProvider.CHAINS[AiTask.PHOTO_EXTRACT],
        )
    }

    @Test
    fun `a daily limit moves the same request on to the next model at once`() = test { gemini ->
        client.fail(GeminiException.Kind.QUOTA_DAILY).reply(recipesJson("Pancakes"))
        val started = currentTime

        val result = gemini.extractRecipeFromPhotos(PhotoExtractRequest(listOf(byteArrayOf(1))))

        assertEquals("Pancakes", (result as AiResult.Success).value.name)
        assertEquals(listOf(GeminiModel.FLASH_3_8, GeminiModel.FLASH_LITE_3_5), client.models)
        assertEquals(0L, currentTime - started)
        assertEquals(AiAvailability.Available, gemini.now())
        assertEquals(GeminiUsage(GeminiModel.FLASH_LITE_3_5, listOf(GeminiModel.FLASH_3_8)), gemini.usage.first())
    }

    @Test
    fun `a model out for the day is skipped until midnight Pacific`() = test { gemini ->
        client.fail(GeminiException.Kind.QUOTA_DAILY).reply(recipesJson("A"))
        gemini.extractRecipeFromPhotos(PhotoExtractRequest(listOf(byteArrayOf(1))))

        advanceTimeBy(11.hours + 59.minutes)
        client.reply(recipesJson("B"))
        gemini.extractRecipeFromPhotos(PhotoExtractRequest(listOf(byteArrayOf(1))))
        assertEquals(GeminiModel.FLASH_LITE_3_5, client.models.last())
        assertEquals(listOf(GeminiModel.FLASH_3_8), gemini.usage.first().dailyLimited)

        advanceTimeBy(2.minutes)
        assertEquals(emptyList<GeminiModel>(), gemini.usage.first().dailyLimited)
        client.reply(recipesJson("C"))
        gemini.extractRecipeFromPhotos(PhotoExtractRequest(listOf(byteArrayOf(1))))
        assertEquals(GeminiModel.FLASH_3_8, client.models.last())
        assertEquals(4, client.calls.size)
    }

    @Test
    fun `a per-minute limit moves on and skips that model for a minute`() = test { gemini ->
        client.fail(GeminiException.Kind.QUOTA).reply(recipesJson("A"))
        assertTrue(gemini.generateRecipes(ideas) is AiResult.Success)
        assertEquals(listOf(GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_1), client.models)
        assertEquals(GeminiUsage(answeredBy = GeminiModel.FLASH_LITE_3_1), gemini.usage.first())

        client.reply(recipesJson("B"))
        gemini.generateRecipes(ideas)
        assertEquals(GeminiModel.FLASH_LITE_3_1, client.models.last())

        advanceTimeBy(GeminiProvider.QUOTA_WAIT + 1.seconds)
        client.reply(recipesJson("C"))
        gemini.generateRecipes(ideas)
        assertEquals(GeminiModel.FLASH_LITE_3_5, client.models.last())
    }

    @Test
    fun `with every model out it is Quota until the first one resets`() = test { gemini ->
        client.fail(GeminiException.Kind.QUOTA_DAILY).fail(GeminiException.Kind.QUOTA_DAILY).fail(GeminiException.Kind.QUOTA)

        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(Reason.Quota)), gemini.generateRecipes(ideas))
        assertEquals(GeminiProvider.CHAINS[AiTask.RECIPES], client.models)
        assertEquals(AiAvailability.Unavailable(Reason.Quota), gemini.now())

        // Nothing is asked while every model is held.
        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(Reason.Quota)), gemini.suggestSubstitutes(substitutes))
        assertEquals(3, client.calls.size)

        // 3.8 Flash's per-minute limit ends first; the Flash Lite models stay out for the day.
        advanceTimeBy(GeminiProvider.QUOTA_WAIT + 1.seconds)
        assertEquals(AiAvailability.Available, gemini.now())
        client.reply(recipesJson("A"))
        assertTrue(gemini.generateRecipes(ideas) is AiResult.Success)
        assertEquals(GeminiModel.FLASH_3_8, client.models.last())
        assertEquals(
            GeminiUsage(GeminiModel.FLASH_3_8, listOf(GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_1)),
            gemini.usage.first(),
        )
    }

    @Test
    fun `every model out for the day holds until midnight Pacific`() = test { gemini ->
        repeat(3) { client.fail(GeminiException.Kind.QUOTA_DAILY) }

        gemini.generateRecipes(ideas)
        advanceTimeBy(11.hours + 59.minutes)
        assertEquals(AiAvailability.Unavailable(Reason.Quota), gemini.now())
        advanceTimeBy(2.minutes)
        assertEquals(AiAvailability.Available, gemini.now())
        assertEquals(GeminiUsage(), gemini.usage.first())
    }

    @Test
    fun `setting up again forgets the limits and the last model`() = test { gemini ->
        repeat(3) { client.fail(GeminiException.Kind.QUOTA_DAILY) }
        gemini.generateRecipes(ideas)

        gemini.setUp(TEST_CONFIG.copy(projectId = "sous-other"))

        assertEquals(AiAvailability.Available, gemini.now())
        assertEquals(GeminiUsage(), gemini.usage.first())
    }

    @Test
    fun `a busy service is tried once more, and the retry is reported`() = test { gemini ->
        client.fail(GeminiException.Kind.BUSY).reply(recipesJson("A"))
        var retries = 0
        val result = withContext(AiProgress(onCalling = {}, onRetrying = { retries++ })) { gemini.generateRecipes(ideas) }
        assertTrue(result is AiResult.Success)
        assertEquals(listOf(GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_5), client.models)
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
    fun `a busy model after a limit still gets only one retry in the request`() = test { gemini ->
        client.fail(GeminiException.Kind.QUOTA_DAILY).fail(GeminiException.Kind.BUSY).fail(GeminiException.Kind.BUSY)

        assertEquals(AiResult.Failed(AiFailure.Busy), gemini.generateRecipes(ideas))
        assertEquals(listOf(GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_1, GeminiModel.FLASH_LITE_3_1), client.models)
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

    // ---- Chat (#354) ----

    private val kitchen = KitchenContext(
        inStock = listOf(InventoryLine("Spinach", 200.0, "g", useSoon = true)),
        recipes = listOf(KitchenRecipe("Fried Rice", RecipeType.MAIN, missing = 0)),
        seasonings = emptyList(),
        cuisines = listOf("Chinese"),
    )

    private val chat = ChatRequest(
        listOf(ChatTurn.user("Something Chinese?"), ChatTurn.assistant("Fried rice?"), ChatTurn.user("Quicker?")),
        kitchen,
    )

    @Test
    fun `chat sends the conversation with the kitchen in the instructions and fits the cards`() = test { gemini ->
        client.reply("""{"text": "Yes.", "cards": [{"kind": "my_recipe", "name": "fried rice"}, {"kind": "my_recipe", "name": "Unknown"}]}""")

        assertEquals(AiResult.Success(ChatReply("Yes.", listOf(ChatCard.MyRecipe("Fried Rice")))), gemini.chat(chat))

        val call = client.calls.single()
        assertEquals(GeminiShape.CHAT, call.shape)
        assertEquals(GeminiModel.FLASH_LITE_3_5, call.model)
        assertEquals("Quicker?", call.prompt.text)
        assertEquals(chat.turns.dropLast(1), call.prompt.history)
        assertTrue(call.prompt.instructions.contains("- Spinach (200 g), use soon"))
    }

    @Test
    fun `chat runs the Flash Lite chain and moves on at a usage limit`() = test { gemini ->
        assertEquals(listOf(GeminiModel.FLASH_LITE_3_5, GeminiModel.FLASH_LITE_3_1, GeminiModel.FLASH_3_8), GeminiProvider.CHAINS[AiTask.CHAT])
        client.fail(GeminiException.Kind.QUOTA_DAILY).fail(GeminiException.Kind.QUOTA).reply("""{"text": "Hi."}""")

        assertEquals(AiResult.Success(ChatReply("Hi.")), gemini.chat(chat))
        assertEquals(GeminiProvider.CHAINS[AiTask.CHAT], client.models)
    }

    @Test
    fun `a declined question comes back as text with no cards, and unreadable output is bad output`() = test { gemini ->
        client.reply("""{"text": "I can only help with cooking. Fancy a quick dinner idea?", "cards": []}""").reply("{}")

        assertEquals(AiResult.Success(ChatReply("I can only help with cooking. Fancy a quick dinner idea?")), gemini.chat(chat))
        assertEquals(AiResult.Failed(AiFailure.BadOutput), gemini.chat(chat))
    }
}
