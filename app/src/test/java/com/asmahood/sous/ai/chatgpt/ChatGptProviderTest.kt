package com.asmahood.sous.ai.chatgpt

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.ChatCard
import com.asmahood.sous.ai.ChatReply
import com.asmahood.sous.ai.ChatRequest
import com.asmahood.sous.ai.ChatTurn
import com.asmahood.sous.ai.IngredientAmount
import com.asmahood.sous.ai.InventoryLine
import com.asmahood.sous.ai.KitchenContext
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.RubRequest
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.net.UnknownHostException
import java.time.Instant
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(SousTestRunner::class)
class ChatGptProviderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val http = FakeChatGptHttp()
    private val network = FakeNetworkMonitor()
    private val clock = MutableClock(Instant.ofEpochSecond(1_000_000))
    private val store by lazy { testStore(folder.newFolder("chatgpt")) }
    private val settings = FakeSettingsRepository(Settings())

    private val substitutes = SubstituteRequest(
        missing = IngredientAmount("Buttermilk", 1.0, "cup"),
        recipeName = "Pancakes",
        dishRole = DishRole.MAIN,
        inStock = listOf("Milk", "Lemon"),
    )

    private val responses = "${Siwc.API}/responses"
    private val models = "${Siwc.API}/models"

    /** Runs [block] with a provider; [signedIn] saves a session first. */
    private fun test(signedIn: Boolean = true, block: suspend TestScope.(ChatGptProvider) -> Unit) = runTest {
        if (signedIn) {
            store.saveClient(ChatGptClient("urn:uuid:1", "oaiapp_1"))
            store.saveSession(ChatGptSession("at-1", "rt-1", null, expiresAt = 1_000_000 + 3600))
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val appScope = CoroutineScope(SupervisorJob() + dispatcher)
        val auth = ChatGptAuth(store, http, IdTokenVerifier { "{}" }, FakeSignInHost(), { FakeListener() }, appScope, dispatcher, clock)
        val provider = ChatGptProvider(auth, http, network, testTimeSource, clock, settings)
        try {
            auth.state.first { it != SignInState.Loading }
            block(provider)
        } finally {
            appScope.cancel()
        }
    }

    private fun listModels(body: String = """{"models":[{"slug":"gpt-hidden","visibility":"hide"},{"slug":"gpt-a","visibility":"list"},{"slug":"gpt-b"}]}""") =
        http.on("GET", models, body = body)

    /** A streamed answer of [text] in two deltas, completed by [served]. */
    private fun answer(text: String, served: String = "gpt-served", times: Int? = null) {
        val half = text.length / 2
        val events = listOf(
            """{"type":"response.created","response":{"model":"gpt-a"}}""",
            """{"type":"response.output_text.delta","delta":${JsonPrimitive(text.substring(0, half))}}""",
            """{"type":"response.output_text.delta","delta":${JsonPrimitive(text.substring(half))}}""",
            """{"type":"response.completed","response":{"model":"$served","usage":{"output_tokens":5}}}""",
        )
        http.on("POST", responses, body = events.joinToString("") { "event: x\ndata: $it\n\n" }, times = times)
    }

    private val substitutesJson =
        """{"substitutes":[{"for":"1 cup","parts":[{"ingredient":"Milk","amount":"1 cup"},{"ingredient":"Lemon","amount":"1"}]}]}"""

    private fun sentBody(index: Int = 0): JsonObject = Json.parseToJsonElement(http.requestsTo(responses)[index].body!!).jsonObject

    @Test
    fun `signed out is not signed in, without any request`() = test(signedIn = false) { provider ->
        assertEquals(AiAvailability.Unavailable(AiAvailability.Reason.NotSignedIn), provider.availability().first())
        assertEquals(AiResult.Unavailable(AiAvailability.Unavailable(AiAvailability.Reason.NotSignedIn)), provider.suggestSubstitutes(substitutes))
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun `signed in and online is available, offline is offline`() = test { provider ->
        assertEquals(AiAvailability.Available, provider.availability().first())
        network.online.value = false
        assertEquals(AiAvailability.Unavailable(AiAvailability.Reason.Offline), provider.availability().first())
    }

    @Test
    fun `a request streams from the first listed model without storing, and records the served model`() = test { provider ->
        listModels()
        answer(substitutesJson)

        val result = provider.suggestSubstitutes(substitutes)

        assertTrue(result is AiResult.Success && result.value.single().parts.size == 2)
        val sent = http.requestsTo(responses).single()
        assertEquals("text/event-stream", sent.accept)
        assertEquals("at-1", sent.bearer)
        val body = sentBody()
        assertEquals("gpt-a", body["model"]!!.jsonPrimitive.content)
        assertFalse(body["store"]!!.jsonPrimitive.boolean)
        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        assertEquals(ChatGptPrompts.INSTRUCTIONS, body["instructions"]!!.jsonPrimitive.content)
        assertTrue(body["input"] is JsonArray)
        listOf("temperature", "max_output_tokens", "previous_response_id").forEach { assertFalse(it, body.containsKey(it)) }
        assertEquals(ModelUse("gpt-a", "gpt-served"), provider.lastModel.value)
    }

    @Test
    fun `the model list is fetched once`() = test { provider ->
        listModels()
        answer(substitutesJson)

        provider.suggestSubstitutes(substitutes)
        provider.suggestSubstitutes(substitutes)

        assertEquals(1, http.requestsTo(models).size)
        assertEquals(2, http.requestsTo(responses).size)
    }

    @Test
    fun `rubs keep the kind asked for and recipe ideas are at most three`() = test { provider ->
        listModels()
        answer(
            """{"recipes":[{"name":"Smoky rub","type":"rub","ingredients":["1 tsp paprika"]},""" +
                """{"name":"Lemon marinade","type":"marinade","ingredients":["1 lemon"]}]}""",
            times = 1,
        )
        val rubs = provider.suggestRubs(RubRequest(Protein.CHICKEN, null, null, listOf("Paprika"), avoidNames = emptyList()))
        assertEquals(listOf("Smoky rub"), (rubs as AiResult.Success).value.map { it.name })

        val four = (1..4).joinToString(",") { """{"name":"Idea $it","type":"main","ingredients":["1 egg"]}""" }
        answer("""{"recipes":[$four]}""")
        val ideas = provider.generateRecipes(
            RecipeIdeasRequest(
                kind = IdeaKind.SNACK, cuisine = null, maxMinutes = 30, portions = 2, mustUse = listOf("Spinach"),
                inventory = listOf(InventoryLine("Spinach", useSoon = true)), existing = emptyList(),
            ),
        )
        assertEquals(3, (ideas as AiResult.Success).value.size)
        assertTrue(sentBody(1).toString().contains("Spinach, use soon"))
    }

    @Test
    fun `meal ideas are read in the meals shape, at most three (#398)`() = test { provider ->
        listModels()
        val four = (1..4).joinToString(",") { """{"main":{"name":"Meal $it","ingredients":["1 egg"]},"sides":[{"existing":"S1"}]}""" }
        answer("""{"meals":[$four]}""")
        val meals = provider.generateMeals(
            RecipeIdeasRequest(
                kind = IdeaKind.MEAL, cuisine = "Korean", maxMinutes = null, portions = 2, mustUse = emptyList(),
                inventory = emptyList(), existing = emptyList(),
            ),
        )
        assertEquals(listOf("Meal 1", "Meal 2", "Meal 3"), (meals as AiResult.Success).value.map { it.main.name })
        assertTrue(sentBody().toString().contains("whole meals"))
    }

    @Test
    fun `photos go as images to the first model that takes them`() = test { provider ->
        listModels(
            """{"models":[{"slug":"gpt-text","visibility":"list","input_modalities":["text"]},""" +
                """{"slug":"gpt-vision","visibility":"list","input_modalities":["text","image"]}]}""",
        )
        answer("""{"recipes":[{"name":"Scones","type":"side","ingredients":["2 cups flour"]}]}""")

        val result = provider.extractRecipeFromPhotos(PhotoExtractRequest(listOf(byteArrayOf(1, 2, 3))))

        assertEquals("Scones", (result as AiResult.Success).value.name)
        val body = sentBody()
        assertEquals("gpt-vision", body["model"]!!.jsonPrimitive.content)
        val content = body["input"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals("input_image", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("data:image/jpeg;base64,AQID", content[1].jsonObject["image_url"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a usage limit is quota until it resets`() = test { provider ->
        listModels()
        http.on(
            "POST", responses, status = 429, times = 1,
            body = """{"error":{"code":"subscription_sharing_usage_limit_exceeded","resets_in_seconds":600}}""",
        )

        val result = provider.suggestSubstitutes(substitutes)

        val quota = AiAvailability.Unavailable(AiAvailability.Reason.Quota)
        assertEquals(AiResult.Unavailable(quota), result)
        assertEquals(quota, provider.availability().first())
        advanceTimeBy(10.minutes + 1.minutes)
        assertEquals(AiAvailability.Available, provider.availability().first())
    }

    @Test
    fun `a usage limit mid-stream is quota`() = test { provider ->
        listModels()
        http.on(
            "POST", responses,
            body = "data: {\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\"usage_limit_reached\"}}}\n\n",
        )

        assertEquals(
            AiResult.Unavailable(AiAvailability.Unavailable(AiAvailability.Reason.Quota)),
            provider.suggestSubstitutes(substitutes),
        )
    }

    @Test
    fun `a refused token is refreshed and the request tried once more`() = test { provider ->
        listModels()
        http.on("POST", responses, status = 401, times = 1)
        http.on("POST", Siwc.TOKEN, body = tokenBody(access = "at-2", refresh = "rt-2"))
        answer(substitutesJson)

        assertTrue(provider.suggestSubstitutes(substitutes) is AiResult.Success)
        assertEquals(listOf("at-1", "at-2"), http.requestsTo(responses).map { it.bearer })
    }

    @Test
    fun `a token refused twice signs out`() = test { provider ->
        listModels()
        http.on("POST", responses, status = 401)
        http.on("POST", Siwc.TOKEN, body = tokenBody(access = "at-2"))

        assertEquals(
            AiResult.Unavailable(AiAvailability.Unavailable(AiAvailability.Reason.NotSignedIn)),
            provider.suggestSubstitutes(substitutes),
        )
        assertEquals(SignInState.SignedOut, provider.signIn.value)
    }

    @Test
    fun `no connection is offline`() = test { provider ->
        http.on("GET", models, throws = UnknownHostException())

        assertEquals(
            AiResult.Unavailable(AiAvailability.Unavailable(AiAvailability.Reason.Offline)),
            provider.suggestSubstitutes(substitutes),
        )
    }

    @Test
    fun `a server error is retried once, then busy`() = test { provider ->
        listModels()
        http.on("POST", responses, status = 503, times = 1)
        answer(substitutesJson, times = 1)
        assertTrue(provider.suggestSubstitutes(substitutes) is AiResult.Success)

        http.on("POST", responses, status = 500)
        assertEquals(AiResult.Failed(AiFailure.Busy), provider.suggestSubstitutes(substitutes))
    }

    @Test
    fun `too long and unreadable answers are failures the router understands`() = test { provider ->
        listModels()
        http.on("POST", responses, status = 400, times = 1, body = """{"error":{"code":"context_length_exceeded"}}""")
        assertEquals(AiResult.Failed(AiFailure.TooLong), provider.suggestSubstitutes(substitutes))

        answer("Sorry, I can't help with that.")
        assertEquals(AiResult.Failed(AiFailure.BadOutput), provider.suggestSubstitutes(substitutes))
    }

    @Test
    fun `sign out clears the quota and the model list`() = test { provider ->
        listModels()
        answer(substitutesJson)
        provider.suggestSubstitutes(substitutes)
        http.on("POST", Siwc.REVOKE)

        provider.signOut()

        assertEquals(AiAvailability.Unavailable(AiAvailability.Reason.NotSignedIn), provider.availability().first())
        assertEquals(1, http.requestsTo(Siwc.REVOKE).size)
        assertNull(provider.models.value)
    }

    /** Two general models: gpt-top is preferred and reasons from "low"; gpt-quick reasons from "minimal". */
    private val rankedModels =
        """{"models":[{"slug":"gpt-quick","priority":3,"supported_reasoning_levels":[{"effort":"minimal"},{"effort":"low"}],"input_modalities":["text"]},""" +
            """{"slug":"gpt-top","priority":1,"supported_reasoning_levels":[{"effort":"low"},{"effort":"high"}],"input_modalities":["text","image"]}]}"""

    private val ideasRequest = RecipeIdeasRequest(
        kind = IdeaKind.SNACK, cuisine = null, maxMinutes = 30, portions = 2, mustUse = emptyList(),
        inventory = listOf(InventoryLine("Spinach", useSoon = true)), existing = emptyList(),
    )

    private fun JsonObject.effort(): String? = (this["reasoning"] as? JsonObject)?.get("effort")?.jsonPrimitive?.content

    @Test
    fun `automatic asks for the least reasoning on short tasks and the model's default on recipe ideas`() = test { provider ->
        listModels(rankedModels)
        answer(substitutesJson, times = 1)
        answer("""{"recipes":[{"name":"Idea","type":"main","ingredients":["1 egg"]}]}""")

        provider.suggestSubstitutes(substitutes)
        provider.generateRecipes(ideasRequest)

        assertEquals("gpt-quick", sentBody(0)["model"]!!.jsonPrimitive.content)
        assertEquals("minimal", sentBody(0).effort())
        assertEquals("gpt-top", sentBody(1)["model"]!!.jsonPrimitive.content)
        assertFalse(sentBody(1).containsKey("reasoning"))
    }

    @Test
    fun `a chosen model is used, at its own least reasoning for short tasks`() = test { provider ->
        settings.setChatGptModel("gpt-top")
        listModels(rankedModels)
        answer(substitutesJson)

        provider.suggestSubstitutes(substitutes)

        assertEquals("gpt-top", sentBody()["model"]!!.jsonPrimitive.content)
        assertEquals("low", sentBody().effort())
        assertEquals("gpt-top", provider.lastModel.value?.requested)
    }

    @Test
    fun `a chosen model the plan no longer lists falls back to Automatic`() = test { provider ->
        settings.setChatGptModel("gpt-gone")
        listModels(rankedModels)
        answer("""{"recipes":[{"name":"Idea","type":"main","ingredients":["1 egg"]}]}""")

        provider.generateRecipes(ideasRequest)

        assertEquals("gpt-top", sentBody()["model"]!!.jsonPrimitive.content)
        assertEquals("gpt-gone", settings.settings.value.chatGptModel)
    }

    @Test
    fun `a chosen model that can't read images isn't used for photos`() = test { provider ->
        settings.setChatGptModel("gpt-quick")
        listModels(rankedModels)
        answer("""{"recipes":[{"name":"Scones","type":"side","ingredients":["2 cups flour"]}]}""")

        provider.extractRecipeFromPhotos(PhotoExtractRequest(listOf(byteArrayOf(1, 2, 3))))

        assertEquals("gpt-top", sentBody()["model"]!!.jsonPrimitive.content)
    }

    @Test
    fun `refused reasoning is sent again without it, and not sent from then on`() = test { provider ->
        listModels(rankedModels)
        http.on(
            "POST", responses, status = 400, times = 1,
            body = """{"error":{"code":"unsupported_parameter","param":"reasoning.effort","message":"Unsupported parameter: 'reasoning.effort'."}}""",
        )
        answer(substitutesJson)

        assertTrue(provider.suggestSubstitutes(substitutes) is AiResult.Success)
        assertTrue(provider.suggestSubstitutes(substitutes) is AiResult.Success)

        assertEquals("minimal", sentBody(0).effort())
        assertFalse(sentBody(1).containsKey("reasoning"))
        assertFalse(sentBody(2).containsKey("reasoning"))
        assertEquals(3, http.requestsTo(responses).size)
    }

    @Test
    fun `a request without reasoning isn't retried on a bad request`() = test { provider ->
        listModels()
        http.on("POST", responses, status = 400, body = """{"error":{"code":"invalid_request","message":"reasoning is bad"}}""")

        assertEquals(AiResult.Failed(AiFailure.Error), provider.suggestSubstitutes(substitutes))
        assertEquals(1, http.requestsTo(responses).size)
    }

    @Test
    fun `refreshing the models fetches the list again`() = test { provider ->
        listModels(rankedModels)

        assertTrue(provider.refreshModels())
        assertTrue(provider.refreshModels())

        assertEquals(2, http.requestsTo(models).size)
        assertEquals(listOf("gpt-quick", "gpt-top"), provider.models.value?.map { it.slug })
    }

    @Test
    fun `a failed refresh says so`() = test { provider ->
        http.on("GET", models, status = 500)

        assertFalse(provider.refreshModels())
        assertNull(provider.models.value)
    }

    // ---- Chat (#354) ----

    private val chat = ChatRequest(
        listOf(ChatTurn.user("Something Chinese?"), ChatTurn.assistant("Fried rice?"), ChatTurn.user("Quicker?")),
        KitchenContext(
            inStock = listOf(InventoryLine("Spinach", 200.0, "g", useSoon = true)),
            recipes = emptyList(),
            seasonings = emptyList(),
            cuisines = listOf("Chinese"),
        ),
    )

    @Test
    fun `chat sends the earlier turns as user and assistant messages, at the least reasoning`() = test { provider ->
        listModels(rankedModels)
        answer("""{"text": "Try this.", "cards": [{"kind": "compose", "cuisine": "chinese"}]}""")

        val result = provider.chat(chat)

        assertEquals(AiResult.Success(ChatReply("Try this.", listOf(ChatCard.Compose("Chinese")))), result)
        val body = sentBody()
        assertEquals("gpt-quick", body["model"]!!.jsonPrimitive.content)
        assertEquals("minimal", body.effort())
        assertFalse(body["store"]!!.jsonPrimitive.boolean)
        assertTrue(body["instructions"]!!.jsonPrimitive.content.contains("- Spinach (200 g), use soon"))
        val input = body["input"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("user", "assistant", "user"), input.map { it["role"]!!.jsonPrimitive.content })
        val contents = input.map { it["content"]!!.jsonArray.single().jsonObject }
        assertEquals(listOf("input_text", "output_text", "input_text"), contents.map { it["type"]!!.jsonPrimitive.content })
        assertEquals(listOf("Something Chinese?", "Fried rice?", "Quicker?"), contents.map { it["text"]!!.jsonPrimitive.content })
    }

    @Test
    fun `a chat reply in prose is the text, and a blank one is bad output`() = test { provider ->
        listModels(rankedModels)
        answer("I can only help with cooking. Fancy a quick dinner idea?", times = 1)
        answer(" ")

        assertEquals(AiResult.Success(ChatReply("I can only help with cooking. Fancy a quick dinner idea?")), provider.chat(chat))
        assertEquals(AiResult.Failed(AiFailure.BadOutput), provider.chat(chat))
    }
}
