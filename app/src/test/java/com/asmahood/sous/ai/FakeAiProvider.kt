package com.asmahood.sous.ai

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * An [AiProvider] for tests: its [availability] is set directly, each task answers with the result
 * scripted for it (or throws [throwing]), and every request it receives is recorded in [requests].
 */
class FakeAiProvider(
    override val name: String = "Fake",
    override val kind: AiProvider.Kind = AiProvider.Kind.ON_DEVICE,
    override val tasks: Set<AiTask> = AiTask.entries.toSet(),
    initial: AiAvailability = AiAvailability.Available,
    override val cloud: CloudAi? = null,
) : AiProvider {

    val availability = MutableStateFlow(initial)

    var substitutes: AiResult<List<AiSubstituteDraft>> = AiResult.Success(emptyList())
    var rubs: AiResult<List<AiRecipeDraft>> = AiResult.Success(emptyList())
    var recipes: AiResult<List<AiRecipeDraft>> = AiResult.Success(emptyList())
    var meals: AiResult<List<AiMealDraft>> = AiResult.Success(emptyList())
    var photoRecipe: AiResult<AiRecipeDraft> = AiResult.Failed(AiFailure.BadOutput)
    var chatReply: AiResult<ChatReply> = AiResult.Success(ChatReply("Hello"))
    var seasonings: AiResult<List<AiSeasoningOption>> = AiResult.Success(emptyList())
    var cookPlanLines: AiResult<List<AiCookPlanLine>> = AiResult.Success(emptyList())

    /** When set, every task throws this instead of answering. */
    var throwing: Exception? = null

    /** The requests received, in order. */
    val requests = mutableListOf<Any>()

    /** When set, every task waits for it before answering, as a slow model would. */
    var gate: CompletableDeferred<Unit>? = null

    /** When set, every task waits this long and then reports a retry ([AiProgress.retrying]), as a cloud provider would, before [gate]. */
    var retryAfter: Duration? = null

    /** How many requests were cancelled while waiting at [gate]. */
    var cancelled = 0
        private set

    var downloads = 0
        private set

    override fun availability() = availability

    override suspend fun download() {
        downloads++
    }

    override suspend fun suggestSubstitutes(request: SubstituteRequest) = answer(request, substitutes)

    override suspend fun suggestRubs(request: RubRequest) = answer(request, rubs)

    override suspend fun generateRecipes(request: RecipeIdeasRequest) = answer(request, recipes)

    override suspend fun generateMeals(request: RecipeIdeasRequest) = answer(request, meals)

    override suspend fun extractRecipeFromPhotos(request: PhotoExtractRequest) = answer(request, photoRecipe)

    override suspend fun chat(request: ChatRequest) = answer(request, chatReply)

    override suspend fun suggestSeasonings(request: SeasoningIdeasRequest) = answer(request, seasonings)

    override suspend fun cookPlan(request: CookPlanRequest) = answer(request, cookPlanLines)

    private suspend fun <T> answer(request: Any, result: T): T {
        requests += request
        retryAfter?.let {
            delay(it)
            AiProgress.retrying()
        }
        gate?.let { waiting ->
            try {
                waiting.await()
            } catch (e: CancellationException) {
                cancelled++
                throw e
            }
        }
        throwing?.let { throw it }
        return result
    }
}
