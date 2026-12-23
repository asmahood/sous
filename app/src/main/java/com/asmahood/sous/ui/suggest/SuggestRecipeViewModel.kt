package com.asmahood.sous.ui.suggest

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.SidesWanted
import com.asmahood.sous.ai.gemini.GeminiAccount
import com.asmahood.sous.ai.trackWait
import com.asmahood.sous.ai.unavailableMessage
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.SeasoningIdea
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
 * Where Suggest something new was chosen (#49 AC1, AC2, #399): the [kind] to start with (a meal,
 * snack or dessert; null for the one last asked for, else a meal, #406), the [portions] (null for the household's dinner portions) and the ingredients
 * ideas [mustUse]: the ingredient searched for, or the use-soon item.
 */
data class SuggestStart(
    val kind: IdeaKind? = null,
    val portions: Int? = null,
    val mustUse: List<String> = emptyList(),
)

/** The Suggest something new sheet (#49 AC2-AC7, #399). */
sealed interface SuggestRecipeSheet {

    /**
     * The constraints (#49 AC2, #399): [kind] (meal, snack or dessert), for a meal how many [sides],
     * a [cuisine] among [cuisines] (null for any), [maxMinutes] (null for any; a meal's whole time),
     * [portions], and the ingredients ideas [mustUse], more of them to pick from [inStock].
     */
    data class Setup(
        val kind: IdeaKind,
        val cuisines: List<String>,
        val cuisine: String?,
        val maxMinutes: Int?,
        val portions: Int,
        val mustUse: List<String>,
        val inStock: List<String>,
        val sides: SidesWanted = SidesWanted.ANY,
    ) : SuggestRecipeSheet {
        /** In-stock ingredients not picked yet, to add. */
        val canAdd: List<String> get() = inStock.filter { name -> mustUse.none { it.equals(name, ignoreCase = true) } }
    }

    /**
     * The request is running; [model] answers, null if unknown; [hint] says how long to expect or
     * that it's slow or retrying (#349). Cancel goes back to [Setup].
     */
    data class Asking(val model: String?, val hint: AiWaitHint = AiWaitHint.CLOUD) : SuggestRecipeSheet

    /** Up to 3 meal ideas (#399), fewest missing first; open one for its dishes and actions. */
    data class Meals(val meals: List<MealIdeaView>) : SuggestRecipeSheet

    /**
     * One meal idea opened ([index] in the list): its dishes, and Cook now, Add to plan, Save
     * recipes only and Add missing to grocery. [busy] while saving or adding; [groceryAdded] the
     * items Add missing put on the list, once it has; [failed] when saving or adding didn't work.
     */
    data class Meal(
        val index: Int,
        val meal: MealIdeaView,
        val busy: Boolean = false,
        val groceryAdded: Int? = null,
        val failed: Boolean = false,
    ) : SuggestRecipeSheet

    /**
     * A meal idea's new dishes saved (#399): what was saved ([dishes], with what was left out), then
     * [next]: Done, Cook now or Pick a day. [canContinue] is false when the main couldn't be saved.
     */
    data class Saved(val dishes: List<SavedDish>, val next: SavedNext, val canContinue: Boolean) : SuggestRecipeSheet

    /** Snack or dessert: up to 3 ideas (#49 AC4); open one for its ingredients and steps. */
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

/** What follows a meal idea's save (#399): nothing more, cooking it now, or planning it. */
enum class SavedNext { DONE, COOK, PLAN }

/** What a meal idea's action asks for once its dishes are saved (#399). */
sealed interface MealAction {
    /** Cook [mainId] with [sideIds] at [portions] now: Compose a meal, to cook now. */
    data class Cook(val mainId: Long, val sideIds: List<Long>, val portions: Int) : MealAction

    /** Plan [mainId] with [sideIds] at [portions]: the day and slot picker. */
    data class Plan(val mainId: Long, val sideIds: List<Long>, val portions: Int) : MealAction

    /** Edit saved recipe [recipeId] in the recipe form. */
    data class Edit(val recipeId: Long) : MealAction
}

/**
 * A meal idea as shown (#399): its [name] (the main's), [why] it fits, its time ([minutes]: the
 * longest dish), [portions], the app's [bucket] and [missing] names for the whole meal, and its
 * [dishes], main first; [noSide] when no side survived.
 */
data class MealIdeaView(
    val name: String,
    val why: String?,
    val minutes: Int?,
    val portions: Int,
    val bucket: Bucket,
    val missing: List<String>,
    val dishes: List<DishView>,
    val noSide: Boolean,
)

/**
 * A dish of a meal idea as shown (#399): its [name], whether it's the [main] and the user's own
 * ([yours]) or new, AI's [reason] for a side, its [description], [minutes], [missing] names, its
 * seasoning ([seasoning]'s name, of [seasoningKind], [seasoningNew] when it saves as a trial) and a
 * new marinated main's [marinateHours]; a new dish's [lines] and [steps], and a new seasoning's
 * [seasoningLines]. Nothing a new dish [leftOut] is saved.
 */
data class DishView(
    val name: String,
    val main: Boolean,
    val yours: Boolean,
    val reason: String? = null,
    val description: String? = null,
    val minutes: Int? = null,
    val missing: List<String> = emptyList(),
    val seasoning: String? = null,
    val seasoningKind: SeasoningKind? = null,
    val seasoningNew: Boolean = false,
    val marinateHours: Double? = null,
    val lines: List<DraftLine> = emptyList(),
    val steps: List<String> = emptyList(),
    val seasoningLines: List<DraftLine> = emptyList(),
    val leftOut: List<String> = emptyList(),
)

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
 * Runs the Suggest something new sheet (#49 AC1-AC7, #399) for What can I make, an ingredient
 * search and a use-soon item.
 *
 * [open] shows the constraints for a [SuggestStart]; Suggest asks [AiRecipeIdeas] (whole meals for
 * Meal, else snacks or desserts) and shows the request running, then the ideas, none, or what went
 * wrong. When the cloud AI is waiting for its one-time data notice ([AiAvailability.NeedsConsent]),
 * Suggest shows the notice instead ([notice]): Turn on accepts it ([GeminiAccount.setAccepted]) and
 * asks; Not now sends nothing. Cancel stops the request and goes back to the constraints;
 * dismissing the sheet (Discard) stops it too. Try again asks again with the same constraints.
 *
 * A snack or dessert's Save puts the idea in [ImportedRecipeStore] with source AI, its time,
 * portions and a catalog cuisine (AI's when it's one, else the one picked), closes the sheet and
 * emits the token on [openForm] for the recipe form (#319 path).
 *
 * A meal idea's Cook now, Add to plan and Save recipes only save its new dishes directly with
 * [SuggestedMeals] (once per idea: choosing again reuses them) and show what was saved
 * ([SuggestRecipeSheet.Saved]); Cook now and Pick a day there close the sheet and emit the meal on
 * [mealActions], as does Edit on a saved dish. Add missing to grocery saves nothing.
 */
@HiltViewModel
class SuggestRecipeViewModel @Inject constructor(
    private val ideas: AiRecipeIdeas,
    private val meals: SuggestedMeals,
    private val tags: TagRepository,
    private val settings: SettingsRepository,
    private val store: ImportedRecipeStore,
    private val gemini: GeminiAccount,
    private val memory: SuggestMemory,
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

    /** Emits an [ImportedRecipeStore] token when a snack or dessert idea is saved: open the recipe form with it. */
    val openForm: Flow<String> = _openForm.receiveAsFlow()

    private val _mealActions = Channel<MealAction>(Channel.BUFFERED)

    /** Emits where a saved meal idea goes next: cook it, plan it, or edit one of its recipes. */
    val mealActions: Flow<MealAction> = _mealActions.receiveAsFlow()

    private var setup: SuggestRecipeSheet.Setup? = null
    private var found: List<RecipeIdea> = emptyList()
    private var foundMeals: List<MealIdea> = emptyList()
    private var asked: IdeaAsk? = null

    /** Each meal idea's save, by index, once saved: choosing another action reuses it. */
    private val savedMeals = mutableMapOf<Int, SavedMeal>()

    /** The meal idea whose save is showing, by index. */
    private var savedIndex: Int? = null
    private var job: Job? = null

    /** Opens the constraints for [start]. */
    fun open(start: SuggestStart) {
        job?.cancel()
        clearFound()
        _notice.value = false
        job = viewModelScope.launch {
            val cuisines = orEmpty { tags.observeCuisines().first().map { it.name } }
            val inStock = orEmpty { ideas.inStockNames() }
            val portions = start.portions ?: settings.settings.first().dinnerPortions
            // The last picks this session (#406); a cuisine since deleted is Any.
            val shown = SuggestRecipeSheet.Setup(
                kind = start.kind ?: memory.kind ?: IdeaKind.MEAL,
                cuisines = cuisines,
                cuisine = memory.cuisine?.let { last -> cuisines.firstOrNull { it.equals(last, ignoreCase = true) } },
                sides = memory.sides ?: SidesWanted.ANY,
                maxMinutes = null,
                portions = portions.coerceIn(1, MAX_PORTIONS),
                mustUse = start.mustUse.distinctBy { it.lowercase() },
                inStock = inStock,
            )
            setup = shown
            _sheet.value = shown
        }
    }

    fun onKindChange(kind: IdeaKind) = updateSetup { it.copy(kind = kind) }

    fun onSidesChange(sides: SidesWanted) = updateSetup { it.copy(sides = sides) }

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
        clearFound()
        _sheet.value = SuggestRecipeSheet.Asking(model = null)
        val start = AiWait(orNull { ideas.answeringModel().first() }, cloud = true)
        val ask = IdeaAsk(
            kind = picked.kind,
            cuisine = picked.cuisine,
            maxMinutes = picked.maxMinutes,
            portions = picked.portions,
            mustUse = picked.mustUse,
            sides = picked.sides,
        )
        asked = ask
        memory.kind = ask.kind
        memory.cuisine = ask.cuisine
        memory.sides = ask.sides
        val shown: SuggestRecipeSheet? = if (ask.kind == IdeaKind.MEAL) {
            when (val result = orNull { trackWait(start, ::showWait) { ideas.suggestMeals(ask) } }) {
                is AiResult.Success -> {
                    foundMeals = result.value
                    if (result.value.isEmpty()) SuggestRecipeSheet.NoIdeas else SuggestRecipeSheet.Meals(result.value.map { it.toView() })
                }
                is AiResult.Unavailable -> unavailable(result, picked)
                is AiResult.Failed, null -> SuggestRecipeSheet.Failed
            }
        } else {
            when (val result = orNull { trackWait(start, ::showWait) { ideas.suggest(ask) } }) {
                is AiResult.Success -> {
                    found = result.value
                    if (result.value.isEmpty()) SuggestRecipeSheet.NoIdeas else SuggestRecipeSheet.Ideas(result.value.map { it.toView() })
                }
                is AiResult.Unavailable -> unavailable(result, picked)
                is AiResult.Failed, null -> SuggestRecipeSheet.Failed
            }
        }
        _sheet.value = shown
    }

    private fun unavailable(result: AiResult.Unavailable, picked: SuggestRecipeSheet.Setup): SuggestRecipeSheet =
        if (result.availability == AiAvailability.NeedsConsent) {
            _notice.value = true
            picked
        } else {
            SuggestRecipeSheet.Unavailable(result.availability.unavailableMessage())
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

    /** Opens idea [index]: a snack or dessert's ingredients and steps, or a meal's dishes and actions. */
    fun onOpenIdea(index: Int) {
        foundMeals.getOrNull(index)?.let { meal ->
            _sheet.value = SuggestRecipeSheet.Meal(index, meal.toView())
            return
        }
        val idea = found.getOrNull(index) ?: return
        _sheet.value = SuggestRecipeSheet.Idea(index, idea.toView())
    }

    /** Back from an idea to the list. */
    fun onBackToIdeas() {
        if (job?.isActive == true && _sheet.value.let { it is SuggestRecipeSheet.Meal && it.busy }) return
        when {
            foundMeals.isNotEmpty() -> _sheet.value = SuggestRecipeSheet.Meals(foundMeals.map { it.toView() })
            found.isNotEmpty() -> _sheet.value = SuggestRecipeSheet.Ideas(found.map { it.toView() })
        }
    }

    /** Discard, Close, Done, or the sheet dismissed: stops a running request and closes it. */
    fun onDismiss() {
        job?.cancel()
        job = null
        clearFound()
        _notice.value = false
        _sheet.value = null
    }

    private fun clearFound() {
        found = emptyList()
        foundMeals = emptyList()
        savedMeals.clear()
        savedIndex = null
    }

    /** Save on snack or dessert idea [index] (#49 AC6): to the recipe form, as its type with source AI. */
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
        val type = draft.type ?: if (ask.kind == IdeaKind.SNACK) RecipeType.SNACK else RecipeType.DESSERT
        val token = store.put(
            ImportedRecipeEntry(recipe = recipe, photoPath = null, type = type, cuisine = cuisine, source = RecipeSource.AI),
        )
        onDismiss()
        _openForm.trySend(token)
    }

    /** The open meal idea's Cook now (#399): saves its new dishes, then shows them with Cook now. */
    fun onCookMeal() = saveMeal(SavedNext.COOK)

    /** The open meal idea's Add to plan: saves its new dishes, then shows them with Pick a day. */
    fun onPlanMeal() = saveMeal(SavedNext.PLAN)

    /** The open meal idea's Save recipes only: saves its new dishes and shows them. */
    fun onSaveMeal() = saveMeal(SavedNext.DONE)

    private fun saveMeal(next: SavedNext) {
        val open = _sheet.value as? SuggestRecipeSheet.Meal ?: return
        if (open.busy) return
        val idea = foundMeals.getOrNull(open.index) ?: return
        val ask = asked ?: return
        savedMeals[open.index]?.let { saved ->
            showSaved(open.index, saved, next)
            return
        }
        _sheet.value = open.copy(busy = true, failed = false)
        job = viewModelScope.launch {
            val saved = orNull { meals.save(idea, ask) }
            if (saved == null) {
                _sheet.update { (it as? SuggestRecipeSheet.Meal)?.copy(busy = false, failed = true) ?: it }
                return@launch
            }
            savedMeals[open.index] = saved
            showSaved(open.index, saved, next)
        }
    }

    private fun showSaved(index: Int, saved: SavedMeal, next: SavedNext) {
        savedIndex = index
        _sheet.value = SuggestRecipeSheet.Saved(saved.dishes, next, canContinue = saved.mainId != null)
    }

    /** Cook now or Pick a day on the saved list: closes the sheet and emits the meal. */
    fun onContinue() {
        val shown = _sheet.value as? SuggestRecipeSheet.Saved ?: return
        val saved = savedIndex?.let { savedMeals[it] } ?: return
        val mainId = saved.mainId ?: return
        val action = when (shown.next) {
            SavedNext.COOK -> MealAction.Cook(mainId, saved.sideIds, saved.portions)
            SavedNext.PLAN -> MealAction.Plan(mainId, saved.sideIds, saved.portions)
            SavedNext.DONE -> null
        }
        onDismiss()
        action?.let { _mealActions.trySend(it) }
    }

    /** Back on the saved list: the meal idea again. */
    fun onBackToMeal() {
        val index = savedIndex ?: return
        val meal = foundMeals.getOrNull(index) ?: return
        _sheet.value = SuggestRecipeSheet.Meal(index, meal.toView())
    }

    /** Edit on a saved dish: the recipe form for [recipeId]; the sheet stays for when the form closes. */
    fun onEditRecipe(recipeId: Long) {
        _mealActions.trySend(MealAction.Edit(recipeId))
    }

    /** The open meal idea's Add missing to grocery: adds what it's missing, saving nothing. */
    fun onAddMissing() {
        val open = _sheet.value as? SuggestRecipeSheet.Meal ?: return
        if (open.busy || open.groceryAdded != null) return
        val idea = foundMeals.getOrNull(open.index) ?: return
        val ask = asked ?: return
        _sheet.value = open.copy(busy = true, failed = false)
        job = viewModelScope.launch {
            val added = orNull { meals.addMissing(idea, ask) }
            _sheet.update { shown ->
                (shown as? SuggestRecipeSheet.Meal)?.copy(busy = false, groceryAdded = added, failed = added == null) ?: shown
            }
        }
    }

    private fun MealIdea.toView(): MealIdeaView {
        val portions = asked?.portions ?: 1
        val dishes = listOf(main.toView(main = true, reason = null)) + sides.map { side ->
            when (side) {
                is MealSide.New -> side.dish.toView(main = false, reason = side.reason)
                is MealSide.Yours -> DishView(
                    name = side.name,
                    main = false,
                    yours = true,
                    reason = side.reason?.takeIf { it.isNotEmpty() },
                    minutes = side.minutes?.takeIf { it > 0 },
                    missing = side.missing,
                    seasoning = side.seasoningName,
                )
            }
        }
        return MealIdeaView(
            name = main.name,
            why = why?.takeIf { it.isNotEmpty() },
            minutes = dishes.mapNotNull { it.minutes }.maxOrNull(),
            portions = portions,
            bucket = bucket,
            missing = missing,
            dishes = dishes,
            noSide = noSide,
        )
    }

    private fun NewDish.toView(main: Boolean, reason: String?): DishView {
        val seasoningIdea = seasoning?.idea
        return DishView(
            name = name,
            main = main,
            yours = false,
            reason = reason?.takeIf { it.isNotEmpty() },
            description = draft.description?.trim()?.takeIf { it.isNotEmpty() },
            minutes = draft.totalMinutes()?.takeIf { it > 0 },
            missing = missing,
            seasoning = seasoningIdea?.name,
            seasoningKind = seasoning?.kind,
            seasoningNew = seasoningIdea is SeasoningIdea.New,
            marinateHours = marinateHours,
            lines = lines,
            steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
            seasoningLines = (seasoningIdea as? SeasoningIdea.New)?.lines.orEmpty(),
            leftOut = leftOut,
        )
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
        /** The kinds the sheet offers, in order (#399). */
        val KINDS: List<IdeaKind> = listOf(IdeaKind.MEAL, IdeaKind.SNACK, IdeaKind.DESSERT)

        /** Max time choices, in minutes (#49 AC2). */
        val MAX_MINUTES = listOf(20, 30, 45, 60)

        /** The most portions the stepper goes to. */
        const val MAX_PORTIONS = 12

        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
