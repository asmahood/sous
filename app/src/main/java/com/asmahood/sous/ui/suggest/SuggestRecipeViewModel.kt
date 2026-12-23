package com.asmahood.sous.ui.suggest

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.gemini.GeminiAccount
import com.asmahood.sous.ai.trackWait
import com.asmahood.sous.ai.unavailableMessage
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.recipes.DraftLine
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Where Suggest something new was chosen (#49 AC1, AC2): the [type] to start with (a main, side, snack or dessert),
 * the [portions] (null for the household's dinner portions) and the ingredients ideas [mustUse]:
 * the ingredient searched for, or the use-soon item.
 */
data class SuggestStart(
    val type: RecipeType = RecipeType.MAIN,
    val portions: Int? = null,
    val mustUse: List<String> = emptyList(),
)

/** The Suggest something new sheet (#49 AC2-AC7). */
sealed interface SuggestRecipeSheet {

    /**
     * The constraints (#49 AC2): [type] (main, side, snack or dessert), a [cuisine] among [cuisines] (null for any),
     * [maxMinutes] (null for any), [portions], and the ingredients ideas [mustUse], more of them to
     * pick from [inStock].
     */
    data class Setup(
        val type: RecipeType,
        val cuisines: List<String>,
        val cuisine: String?,
        val maxMinutes: Int?,
        val portions: Int,
        val mustUse: List<String>,
        val inStock: List<String>,
    ) : SuggestRecipeSheet {
        /** In-stock ingredients not picked yet, to add. */
        val canAdd: List<String> get() = inStock.filter { name -> mustUse.none { it.equals(name, ignoreCase = true) } }
    }

    /**
     * The request is running; [model] answers, null if unknown; [hint] says how long to expect or
     * that it's slow or retrying (#349). Cancel goes back to [Setup].
     */
    data class Asking(val model: String?, val hint: AiWaitHint = AiWaitHint.CLOUD) : SuggestRecipeSheet

    /** Up to 3 ideas (#49 AC4); open one for its ingredients and steps. */
    data class Ideas(val ideas: List<RecipeIdeaView>) : SuggestRecipeSheet

    /** One idea opened ([index] in the list): its ingredients with their stock status, steps, and Save. */
    data class Idea(val index: Int, val idea: RecipeIdeaView) : SuggestRecipeSheet

    /** AI answered with nothing new; Try again. */
    data object NoIdeas : SuggestRecipeSheet

    /** The request gave nothing usable; Try again. */
    data object Failed : SuggestRecipeSheet

    /** AI can't run now, for [reason] (a string resource), null when there's no better word for it. */
    data class Unavailable(val reason: Int?) : SuggestRecipeSheet
}

/** One idea as shown: the app's [bucket] and [missing] names, and its [lines] with their stock status. */
data class RecipeIdeaView(
    val name: String,
    val description: String?,
    val minutes: Int?,
    val portions: Int,
    val bucket: Bucket,
    val missing: List<String>,
    val lines: List<DraftLine>,
    val steps: List<String>,
)

/**
 * Runs the Suggest something new sheet (#49 AC1-AC7) for What can I make, an ingredient search and a
 * use-soon item.
 *
 * [open] shows the constraints for a [SuggestStart]; Suggest asks [AiRecipeIdeas] and shows the
 * request running, then the ideas, none, or what went wrong. When the cloud AI is waiting for its
 * one-time data notice ([AiAvailability.NeedsConsent]), Suggest shows the notice instead ([notice]):
 * Turn on accepts it ([GeminiAccount.setAccepted]) and asks; Not now sends nothing. Cancel stops the
 * request and goes back to the constraints; dismissing the sheet (Discard) stops it too. Try again
 * asks again with the same constraints. Save puts the idea in [ImportedRecipeStore] as a main or
 * side with source AI, its time, portions and a catalog cuisine (AI's when it's one, else the one
 * picked), closes the sheet and emits the token on [openForm] for the recipe form (#319 path).
 */
@HiltViewModel
class SuggestRecipeViewModel @Inject constructor(
    private val ideas: AiRecipeIdeas,
    private val tags: TagRepository,
    private val settings: SettingsRepository,
    private val store: ImportedRecipeStore,
    private val gemini: GeminiAccount,
) : ViewModel() {

    /** Whether Suggest something new shows: AI can run, or can once the cloud notice is accepted. */
    val available: StateFlow<Boolean> =
        ideas.availability()
            .map { it == AiAvailability.Available || it == AiAvailability.NeedsConsent }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    private val _sheet = MutableStateFlow<SuggestRecipeSheet?>(null)

    /** The sheet, while it's open. */
    val sheet: StateFlow<SuggestRecipeSheet?> = _sheet.asStateFlow()

    private val _notice = MutableStateFlow(false)

    /** Whether the cloud AI's one-time data notice is showing over the sheet. */
    val notice: StateFlow<Boolean> = _notice.asStateFlow()

    private val _openForm = Channel<String>(Channel.BUFFERED)

    /** Emits an [ImportedRecipeStore] token when an idea is saved: open the recipe form with it. */
    val openForm: Flow<String> = _openForm.receiveAsFlow()

    private var setup: SuggestRecipeSheet.Setup? = null
    private var found: List<RecipeIdea> = emptyList()
    private var asked: IdeaAsk? = null

    /** What a saved idea saves as: a meal idea's main (#398 shim) or the snack or dessert asked for. */
    private var savedType: RecipeType = RecipeType.MAIN
    private var job: Job? = null

    /** Opens the constraints for [start]. */
    fun open(start: SuggestStart) {
        job?.cancel()
        found = emptyList()
        _notice.value = false
        job = viewModelScope.launch {
            val cuisines = orEmpty { tags.observeCuisines().first().map { it.name } }
            val inStock = orEmpty { ideas.inStockNames() }
            val portions = start.portions ?: settings.settings.first().dinnerPortions
            val shown = SuggestRecipeSheet.Setup(
                type = start.type.takeIf { it in TYPES } ?: RecipeType.MAIN,
                cuisines = cuisines,
                cuisine = null,
                maxMinutes = null,
                portions = portions.coerceIn(1, MAX_PORTIONS),
                mustUse = start.mustUse.distinctBy { it.lowercase() },
                inStock = inStock,
            )
            setup = shown
            _sheet.value = shown
        }
    }

    fun onTypeChange(type: RecipeType) = updateSetup { it.copy(type = type) }

    fun onCuisineChange(cuisine: String?) = updateSetup { it.copy(cuisine = cuisine) }

    fun onMaxMinutesChange(minutes: Int?) = updateSetup { it.copy(maxMinutes = minutes) }

    fun onPortionsChange(portions: Int) = updateSetup { it.copy(portions = portions.coerceIn(1, MAX_PORTIONS)) }

    fun onAddMustUse(name: String) = updateSetup { setup ->
        if (setup.mustUse.any { it.equals(name, ignoreCase = true) }) setup else setup.copy(mustUse = setup.mustUse + name)
    }

    fun onRemoveMustUse(name: String) = updateSetup { setup -> setup.copy(mustUse = setup.mustUse.filterNot { it == name }) }

    private fun updateSetup(change: (SuggestRecipeSheet.Setup) -> SuggestRecipeSheet.Setup) {
        val current = _sheet.value as? SuggestRecipeSheet.Setup ?: return
        val changed = change(current)
        setup = changed
        _sheet.value = changed
    }

    /** Suggest, and Try again: asks with the constraints as picked, or shows the notice first. */
    fun onSuggest() {
        val picked = setup ?: return
        job?.cancel()
        job = viewModelScope.launch {
            if (ideas.availability().first() == AiAvailability.NeedsConsent) {
                _sheet.value = picked
                _notice.value = true
            } else {
                ask(picked)
            }
        }
    }

    /** Turn on in the notice: accepts it (remembered, as in Settings > AI) and asks. */
    fun onNoticeAccept() {
        val picked = setup ?: return
        _notice.value = false
        job?.cancel()
        job = viewModelScope.launch {
            gemini.setAccepted(true)
            ask(picked)
        }
    }

    /** Not now in the notice: nothing is sent; back to the constraints. */
    fun onNoticeDismiss() {
        _notice.value = false
        _sheet.value = setup
    }

    private suspend fun ask(picked: SuggestRecipeSheet.Setup) {
        found = emptyList()
        _sheet.value = SuggestRecipeSheet.Asking(model = null)
        val start = AiWait(orNull { ideas.answeringModel().first() }, cloud = true)
        // Until the meal sheet (#399): Main and Side both ask for a meal and show its main.
        val kind = when (picked.type) {
            RecipeType.SNACK -> IdeaKind.SNACK
            RecipeType.DESSERT -> IdeaKind.DESSERT
            else -> IdeaKind.MEAL
        }
        val ask = IdeaAsk(
            kind = kind,
            cuisine = picked.cuisine,
            maxMinutes = picked.maxMinutes,
            portions = picked.portions,
            mustUse = picked.mustUse,
        )
        asked = ask
        savedType = if (kind == IdeaKind.MEAL) RecipeType.MAIN else picked.type
        val result = orNull {
            trackWait(start, ::showWait) { if (kind == IdeaKind.MEAL) ideas.suggestMeals(ask).mains() else ideas.suggest(ask) }
        }
        _sheet.value = when (result) {
            is AiResult.Success -> {
                found = result.value
                if (result.value.isEmpty()) SuggestRecipeSheet.NoIdeas else SuggestRecipeSheet.Ideas(result.value.map { it.toView() })
            }
            is AiResult.Unavailable -> if (result.availability == AiAvailability.NeedsConsent) {
                _notice.value = true
                picked
            } else {
                SuggestRecipeSheet.Unavailable(result.availability.unavailableMessage())
            }
            is AiResult.Failed, null -> SuggestRecipeSheet.Failed
        }
    }

    /** Shows [wait] while the request is still showing as running. */
    private fun showWait(wait: AiWait) {
        _sheet.update { (it as? SuggestRecipeSheet.Asking)?.copy(model = wait.model ?: it.model, hint = wait.hint) ?: it }
    }

    /** The running request's Cancel, and Change on the ideas: back to the constraints. */
    fun onCancel() {
        job?.cancel()
        job = null
        _sheet.value = setup
    }

    /** Opens idea [index]: its ingredients and steps. */
    fun onOpenIdea(index: Int) {
        val idea = found.getOrNull(index) ?: return
        _sheet.value = SuggestRecipeSheet.Idea(index, idea.toView())
    }

    /** Back from an idea to the list. */
    fun onBackToIdeas() {
        if (found.isNotEmpty()) _sheet.value = SuggestRecipeSheet.Ideas(found.map { it.toView() })
    }

    /** Discard, Close, or the sheet dismissed: stops a running request and closes it. */
    fun onDismiss() {
        job?.cancel()
        job = null
        found = emptyList()
        _notice.value = false
        _sheet.value = null
    }

    /** Save on idea [index] (#49 AC6): to the recipe form, as its type (main, side, snack or dessert) with source AI. */
    fun onSave(index: Int) {
        val idea = found.getOrNull(index) ?: return
        val ask = asked ?: return
        val draft = idea.draft
        val cuisine = setup?.cuisines.orEmpty().firstOrNull { it.equals(draft.cuisine?.trim(), ignoreCase = true) } ?: ask.cuisine
        val recipe = ImportedRecipe(
            name = draft.name,
            servings = draft.portions ?: ask.portions,
            prepMinutes = draft.prepMinutes?.takeIf { it > 0 },
            cookMinutes = draft.cookMinutes?.takeIf { it > 0 },
            totalMinutes = draft.minutes?.takeIf { it > 0 },
            ingredientLines = draft.ingredientLines,
            steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
            imageUrl = null,
            sourceUrl = "",
            component = draft.component,
        )
        val token = store.put(
            ImportedRecipeEntry(recipe = recipe, photoPath = null, type = savedType, cuisine = cuisine, source = RecipeSource.AI),
        )
        onDismiss()
        _openForm.trySend(token)
    }

    /** Each meal idea's main, as the single-recipe sheet shows it (#398 shim until #399). */
    private fun AiResult<List<MealIdea>>.mains(): AiResult<List<RecipeIdea>> = when (this) {
        is AiResult.Success -> AiResult.Success(
            value.map { RecipeIdea(it.main.draft, it.main.lines, it.main.missing, Matcher.bucketOf(it.main.missing.size), it.why) },
        )
        is AiResult.Failed -> this
        is AiResult.Unavailable -> this
    }

    private fun RecipeIdea.toView(): RecipeIdeaView = RecipeIdeaView(
        name = draft.name,
        description = draft.description?.trim()?.takeIf { it.isNotEmpty() },
        minutes = draft.totalMinutes()?.takeIf { it > 0 },
        portions = draft.portions ?: asked?.portions ?: 1,
        bucket = bucket,
        missing = missing,
        lines = lines,
        steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
    )

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun <T> orEmpty(block: suspend () -> List<T>): List<T> = orNull(block) ?: emptyList()

    companion object {
        /** The types the sheet offers, in order (#371). */
        val TYPES: List<RecipeType> = listOf(RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT)

        /** Max time choices, in minutes (#49 AC2). */
        val MAX_MINUTES = listOf(20, 30, 45, 60)

        /** The most portions the stepper goes to. */
        const val MAX_PORTIONS = 12

        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
