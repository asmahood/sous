package com.asmahood.sous.ai

import com.asmahood.sous.data.settings.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** A provider and whether it can run now, for Settings. */
data class AiProviderStatus(val provider: AiProvider, val availability: AiAvailability)

/**
 * The one way into AI. Checks the AI switch, picks a provider for each task and falls back to the
 * next when one can't answer.
 *
 * - **Off:** with AI off in Settings every task is [AiAvailability.Reason.Off] and no provider is called.
 * - **Order:** the providers that support the task, on-device first (private and free), then the
 *   preferred cloud AI from Settings, then any other cloud provider.
 * - **Fallback:** a provider that isn't [AiAvailability.Available] is skipped without being called
 *   (so one awaiting a download or its data notice never sees the request). A provider that is
 *   unavailable, too short for the request, busy or erroring hands over to the next. Output that
 *   can't be read ([AiFailure.BadOutput]) is returned as it is: the feature offers Try again, and
 *   the request doesn't quietly go to another provider.
 * - **Progress:** each provider called is reported to the caller's [AiProgress], if any, so a sheet
 *   can say which model is answering after a fallback.
 * - **Reasons:** when nothing can run, the result is the most actionable state among the providers
 *   (see [rank]); with no provider for the task it's [AiAvailability.Reason.NotSupported].
 */
@Singleton
class AiRouter @Inject constructor(
    settings: SettingsRepository,
    providers: Set<@JvmSuppressWildcards AiProvider>,
) {

    private val installed: Set<AiProvider> = providers

    private val enabled: Flow<Boolean> = settings.settings.map { it.aiEnabled }.distinctUntilChanged()

    /** The providers in the order they're tried, following the preferred cloud AI setting. */
    private val ordered: Flow<List<AiProvider>> = settings.settings
        .map { it.preferredCloudAi }
        .distinctUntilChanged()
        .map { preferred -> order(installed, preferred) }

    /** Every provider with its availability, in the order they're tried, whatever the switch says. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun providers(): Flow<List<AiProviderStatus>> = ordered.flatMapLatest { statuses(it) }

    /** Whether [task] can run now, and if not, why. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun availability(task: AiTask): Flow<AiAvailability> = enabled.flatMapLatest { on ->
        if (!on) {
            flowOf(OFF)
        } else {
            statuses(installed.filter { task in it.tasks }).map { list -> best(list.map { it.availability }) }
        }
    }.distinctUntilChanged()

    /** Starts [provider]'s model download (from its Settings row). */
    suspend fun download(provider: AiProvider) = provider.download()

    suspend fun suggestSubstitutes(request: SubstituteRequest): AiResult<List<AiSubstituteDraft>> =
        route(AiTask.SUBSTITUTES) { it.suggestSubstitutes(request) }

    suspend fun suggestRubs(request: RubRequest): AiResult<List<AiRecipeDraft>> =
        route(AiTask.RUBS) { it.suggestRubs(request) }

    suspend fun suggestSeasonings(request: SeasoningIdeasRequest): AiResult<List<AiSeasoningOption>> =
        route(AiTask.SEASONING_IDEAS) { it.suggestSeasonings(request) }

    suspend fun generateRecipes(request: RecipeIdeasRequest): AiResult<List<AiRecipeDraft>> =
        route(AiTask.RECIPES) { it.generateRecipes(request) }

    /** Meal ideas (#398), from the providers that do recipe ideas. */
    suspend fun generateMeals(request: RecipeIdeasRequest): AiResult<List<AiMealDraft>> =
        route(AiTask.RECIPES) { it.generateMeals(request) }

    suspend fun extractRecipeFromPhotos(request: PhotoExtractRequest): AiResult<AiRecipeDraft> =
        route(AiTask.PHOTO_EXTRACT) { it.extractRecipeFromPhotos(request) }

    /** One chat reply, from the cloud providers in the usual order (the on-device model has no chat). */
    suspend fun chat(request: ChatRequest): AiResult<ChatReply> =
        route(AiTask.CHAT) { it.chat(request) }

    /** A cooking plan for a meal (#396), from the cloud providers in the usual order. */
    suspend fun cookPlan(request: CookPlanRequest): AiResult<List<AiCookPlanLine>> =
        route(AiTask.COOK_PLAN) { it.cookPlan(request) }

    private suspend fun <T> route(task: AiTask, call: suspend (AiProvider) -> AiResult<T>): AiResult<T> {
        if (!enabled.first()) return AiResult.Unavailable(OFF)
        val outcomes = mutableListOf<AiResult<T>>()
        for (provider in ordered.first().filter { task in it.tasks }) {
            val availability = provider.availability().first()
            val outcome = if (availability != AiAvailability.Available) {
                AiResult.Unavailable(availability)
            } else {
                AiProgress.calling(provider)
                try {
                    call(provider)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AiResult.Failed(AiFailure.Error)
                }
            }
            if (!outcome.fallsBack) return outcome
            outcomes += outcome
        }
        return outcomes.maxByOrNull { it.closeness } ?: AiResult.Unavailable(NOT_SUPPORTED)
    }

    /**
     * How close an outcome that fell back came to working: a provider that ran and failed beats
     * one that couldn't run; among those that couldn't, the most actionable state wins.
     */
    private val AiResult<*>.closeness: Int
        get() = when (this) {
            is AiResult.Failed -> Int.MAX_VALUE
            is AiResult.Unavailable -> availability.rank
            is AiResult.Success -> Int.MAX_VALUE
        }

    private fun statuses(list: List<AiProvider>): Flow<List<AiProviderStatus>> =
        if (list.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(list.map { provider -> provider.availability().map { AiProviderStatus(provider, it) } }) { it.toList() }
        }

    private fun best(availabilities: List<AiAvailability>): AiAvailability =
        availabilities.maxByOrNull { it.rank } ?: AiAvailability.Unavailable(AiAvailability.Reason.NotSupported)

    internal companion object {
        /** On-device first, then [preferred], then the other cloud providers. */
        fun order(providers: Collection<AiProvider>, preferred: CloudAi): List<AiProvider> =
            providers.sortedWith(
                compareBy<AiProvider> { it.kind.ordinal }.thenBy { if (it.cloud == preferred) 0 else 1 },
            )

        private val OFF = AiAvailability.Unavailable(AiAvailability.Reason.Off)
        private val NOT_SUPPORTED = AiAvailability.Unavailable(AiAvailability.Reason.NotSupported)
    }
}
