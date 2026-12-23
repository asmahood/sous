package com.asmahood.sous.ai

import kotlinx.coroutines.flow.Flow

/**
 * One AI backend: the on-device model or a cloud model. Features never call a provider directly;
 * they go through [AiRouter], which checks the AI switch, picks a provider per task and falls back.
 *
 * Providers return drafts only and never write to the database. Calls come from the foreground UI
 * (the on-device model refuses background use). A task outside [tasks] is never routed here.
 *
 * Map provider errors onto [AiAvailability] and [AiFailure]: a model to download is
 * [AiAvailability.NeedsDownload] / [AiAvailability.Downloading]; a cloud provider whose data notice
 * hasn't been accepted is [AiAvailability.NeedsConsent]; no network or an exhausted quota is
 * [AiResult.Unavailable] with [AiAvailability.Reason.Offline] or [AiAvailability.Reason.Quota]; a
 * prompt over the window is [AiFailure.TooLong]; output the parser can't read is
 * [AiFailure.BadOutput].
 */
interface AiProvider {

    /** The model's name as shown in Settings ("Gemini Nano"). */
    val name: String

    val kind: Kind

    /** Which cloud AI this is, for the preferred cloud AI setting; null for on-device providers. */
    val cloud: CloudAi? get() = null

    /** The tasks this provider can run. */
    val tasks: Set<AiTask>

    /** Whether this provider can run now; emits again when that changes. */
    fun availability(): Flow<AiAvailability>

    /** Starts the model download when [availability] is [AiAvailability.NeedsDownload]; otherwise does nothing. */
    suspend fun download()

    suspend fun suggestSubstitutes(request: SubstituteRequest): AiResult<List<AiSubstituteDraft>>

    suspend fun suggestRubs(request: RubRequest): AiResult<List<AiRecipeDraft>>

    /** Snack or dessert ideas (#49, #398). */
    suspend fun generateRecipes(request: RecipeIdeasRequest): AiResult<List<AiRecipeDraft>>

    /** Meal ideas (#398), under [AiTask.RECIPES]: only the cloud providers answer. */
    suspend fun generateMeals(request: RecipeIdeasRequest): AiResult<List<AiMealDraft>> =
        AiResult.Unavailable(AiAvailability.Unavailable(AiAvailability.Reason.NotSupported))

    /** Seasoning options for a dish (#390). Only providers with [AiTask.SEASONING_IDEAS] in [tasks] answer. */
    suspend fun suggestSeasonings(request: SeasoningIdeasRequest): AiResult<List<AiSeasoningOption>> =
        AiResult.Unavailable(AiAvailability.Unavailable(AiAvailability.Reason.NotSupported))

    suspend fun extractRecipeFromPhotos(request: PhotoExtractRequest): AiResult<AiRecipeDraft>

    /** One chat reply (#354). Only providers with [AiTask.CHAT] in [tasks] answer; the rest aren't routed it. */
    suspend fun chat(request: ChatRequest): AiResult<ChatReply> =
        AiResult.Unavailable(AiAvailability.Unavailable(AiAvailability.Reason.NotSupported))

    /** A cooking plan for a meal (#396). Only providers with [AiTask.COOK_PLAN] in [tasks] answer. */
    suspend fun cookPlan(request: CookPlanRequest): AiResult<List<AiCookPlanLine>> =
        AiResult.Unavailable(AiAvailability.Unavailable(AiAvailability.Reason.NotSupported))

    /** Where the model runs. On-device providers are tried first: private and free. */
    enum class Kind { ON_DEVICE, CLOUD }
}

/** The cloud AIs the user can prefer in Settings. Gemini is the default (#341); ChatGPT is optional (#346). */
enum class CloudAi { GEMINI, CHATGPT }
