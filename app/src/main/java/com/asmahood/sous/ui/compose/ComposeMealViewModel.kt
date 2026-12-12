package com.asmahood.sous.ui.compose

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.cook.defaultCookMealType
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.compose.ComposedMeal
import com.asmahood.sous.engine.compose.MealComposer
import com.asmahood.sous.engine.compose.SideSuggester
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.pairing.SeasoningOption
import com.asmahood.sous.engine.score.Reasons
import com.asmahood.sous.ui.navigation.ComposeMeal
import com.asmahood.sous.ui.recipes.seasoningPickerView
import com.asmahood.sous.ui.suggest.toReasonUi
import com.asmahood.sous.ui.today.startedNowWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * Compose a meal (#34 AC1-AC5) from [route]: a main, its sides and its rub or marinade, all at one
 * portion count, with the meal's combined bucket.
 *
 * Start from a cuisine ("Italian night"), whose mains are listed best first
 * ([MealComposer.mains]), or from a main (every main is listed without a cuisine; the route can
 * pre-pick one). The sides for the main come from [SideSuggester.suggest]: those of the chosen
 * cuisine when there is one, else of the main's own cuisines, plus untagged sides that go with
 * anything. A cuisine changed after the main was picked keeps the main (flagged when it isn't of
 * that cuisine) and the sides picked, and re-filters the suggestions.
 *
 * A rubbed or marinated main gets the rub or marinade
 * [KitchenStateRepository.observeDefaultSeasoning] pre-selects, until another (or "None this
 * time") is chosen in the seasoning picker (#14).
 *
 * The portions follow the main's default ([PlanRepository.defaultPortions]; the slot's before a
 * main is picked) until they're changed by hand. The combined bucket is [MealComposer.match] of the
 * meal, recomputed on every kitchen change.
 *
 * The slot is the route's; without one (or if it has passed), today's, lunch or dinner by
 * [defaultCookMealType] when the kitchen state first arrives.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class ComposeMealViewModel internal constructor(
    private val route: ComposeMeal,
    private val kitchenState: KitchenStateRepository,
    tags: TagRepository,
    private val plan: PlanRepository,
    dispatcher: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(
        savedStateHandle: SavedStateHandle,
        kitchenState: KitchenStateRepository,
        tags: TagRepository,
        plan: PlanRepository,
        @DefaultDispatcher dispatcher: CoroutineDispatcher,
    ) : this(savedStateHandle.toRoute<ComposeMeal>(), kitchenState, tags, plan, dispatcher)

    private val input = MutableStateFlow(
        Input(cuisineId = route.cuisineId, mainId = route.mainId),
    )

    /** The meal's slot, fixed from the first kitchen state so it doesn't change while composing. */
    private val slot: StateFlow<SlotRef?> = flow {
        val kitchen = kitchenState.state.filterNotNull().first()
        emit(slotFor(kitchen))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        route.mainId?.let(::loadDefaultPortions)
    }

    /** What the rub or marinade comes from, for a rubbed or marinated main; null otherwise. */
    private val seasoningRequest: Flow<SeasoningRequest?> =
        combine(kitchenState.state.filterNotNull(), slot.filterNotNull(), input) { kitchen, slot, input ->
            val mainId = input.mainId ?: return@combine null
            val kind = kitchen.snapshot.recipe(mainId)?.seasoning?.takeIf { it != Seasoning.NONE } ?: return@combine null
            val choice = when (val choice = input.seasoning) {
                // A chosen rub or marinade that's gone (or no longer one) falls back to the default.
                is SeasoningChoice.Fixed ->
                    if (kitchen.snapshot.recipe(choice.recipeId)?.type == kind.seasoningType) choice else SeasoningChoice.Default
                else -> choice
            }
            SeasoningRequest(mainId, kind, portionsOf(input, kitchen, slot), choice, input.pickerOpen, input.suitsOnly)
        }.distinctUntilChanged()

    /** The rub or marinade selected and, while the picker is open, its options. */
    private val seasoning: Flow<SeasoningResolved?> = seasoningRequest.flatMapLatest { request ->
        if (request == null) return@flatMapLatest flowOf(null)
        val selected = when (val choice = request.choice) {
            SeasoningChoice.Default -> kitchenState.observeDefaultSeasoning(request.mainId, request.portions)
            SeasoningChoice.None -> flowOf(null)
            is SeasoningChoice.Fixed -> flowOf(choice.recipeId)
        }
        val options: Flow<PickerOptions?> = when {
            !request.pickerOpen -> flowOf(null)
            !request.suitsOnly -> kitchenState.observeSeasoningOptions(request.mainId, request.portions, suitsOnly = false)
                .map { PickerOptions(false, it, it) }
            else -> combine(
                kitchenState.observeSeasoningOptions(request.mainId, request.portions, suitsOnly = true),
                kitchenState.observeSeasoningOptions(request.mainId, request.portions, suitsOnly = false),
            ) { suiting, all -> PickerOptions(true, suiting, all) }
        }
        combine(selected, options) { id, opts -> SeasoningResolved(request, id, opts) }
    }.onStart { emit(null) }

    val uiState: StateFlow<ComposeMealUiState> =
        combine(
            kitchenState.state,
            slot,
            tags.observeCuisines().onStart { emit(emptyList()) },
            input,
            seasoning,
        ) { kitchen, slot, cuisines, input, seasoning ->
            if (kitchen == null || slot == null) ComposeMealUiState.Loading else readyState(kitchen, slot, cuisines, input, seasoning)
        }.stateIn(viewModelScope + dispatcher, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), ComposeMealUiState.Loading)

    // ---- Actions ----

    /** Chooses cuisine [cuisineId], or none when null; the main and sides picked stay. */
    fun onPickCuisine(cuisineId: Long?) = input.update { it.copy(cuisineId = cuisineId) }

    fun onMainQueryChange(query: String) = input.update { it.copy(mainQuery = query) }

    /**
     * Picks main [recipeId]. The sides and the rub or marinade start again, since those picked for
     * another main may not suit this one; the portions follow its default unless set by hand.
     */
    fun onPickMain(recipeId: Long) {
        input.update {
            it.copy(mainId = recipeId, sideIds = emptyList(), seasoning = SeasoningChoice.Default, pickerOpen = false)
        }
        loadDefaultPortions(recipeId)
    }

    /** Back to the mains: drops the main and what was picked for it. */
    fun onClearMain() = input.update {
        it.copy(mainId = null, sideIds = emptyList(), seasoning = SeasoningChoice.Default, pickerOpen = false)
    }

    /** Adds side [recipeId] to the meal, or takes it off if it's on. */
    fun onToggleSide(recipeId: Long) = input.update {
        when {
            it.mainId == null -> it
            recipeId in it.sideIds -> it.copy(sideIds = it.sideIds - recipeId)
            else -> it.copy(sideIds = it.sideIds + recipeId)
        }
    }

    fun onPortionsChange(portions: Int) =
        input.update { it.copy(portions = portions.coerceIn(1, MAX_PORTIONS), portionsEdited = true) }

    /** Opens the seasoning picker, for a rubbed or marinated main. */
    fun onOpenSeasoningPicker() {
        if ((uiState.value as? ComposeMealUiState.Ready)?.seasoning == null) return
        input.update { it.copy(pickerOpen = true) }
    }

    fun onDismissSeasoningPicker() = input.update { it.copy(pickerOpen = false) }

    fun onSuitsOnlyChange(only: Boolean) = input.update { it.copy(suitsOnly = only) }

    /** The picker's choice: rub or marinade [recipeId], or "None this time" when null. Closes the picker. */
    fun onChooseSeasoning(recipeId: Long?) = input.update {
        it.copy(seasoning = recipeId?.let(SeasoningChoice::Fixed) ?: SeasoningChoice.None, pickerOpen = false)
    }

    private fun loadDefaultPortions(mainId: Long) {
        viewModelScope.launch {
            val slot = slot.filterNotNull().first()
            val portions = plan.defaultPortions(slot.mealType, mainId) ?: return@launch
            input.update { if (it.portionsEdited || it.mainId != mainId) it else it.copy(portions = portions) }
        }
    }

    // ---- State ----

    private fun slotFor(kitchen: KitchenState): SlotRef {
        val snapshot = kitchen.snapshot
        return route.slot?.takeIf { !it.date.isBefore(snapshot.today) }
            ?: SlotRef(snapshot.today, defaultCookMealType(snapshot.currentTime, snapshot.settings.dinnerTime))
    }

    private fun readyState(
        kitchen: KitchenState,
        slot: SlotRef,
        cuisines: List<Cuisine>,
        input: Input,
        seasoning: SeasoningResolved?,
    ): ComposeMealUiState.Ready {
        val snapshot = kitchen.snapshot
        val portions = portionsOf(input, kitchen, slot)
        val main = input.mainId?.let { snapshot.recipe(it) }?.takeIf { it.type == RecipeType.MAIN }
        val cuisineIds = input.cuisineId?.let(::setOf)

        val mains = if (main != null) {
            emptyList()
        } else {
            MealComposer.mains(snapshot, kitchen.simulation, input.cuisineId, slot.date, slot.mealType, portions)
                .filter { it.match.recipe.recipe.name.contains(input.mainQuery.trim(), ignoreCase = true) }
                .map { scored ->
                    val recipe = scored.match.recipe.recipe
                    MainOptionUi(
                        id = recipe.id,
                        name = recipe.name,
                        bucket = scored.match.bucket,
                        reasons = Reasons.of(scored, snapshot, slot.date).top().toReasonUi(kitchen, slot.date),
                    )
                }
        }

        val suggestions = main?.let {
            SideSuggester.suggest(snapshot, it.id, slot.date, slot.mealType, portions, cuisineIds)
        }.orEmpty()
        val sides = if (main == null) emptyList() else input.sideIds.mapNotNull { id -> snapshot.recipe(id)?.takeIf { it.type == RecipeType.SIDE } }

        // The rub or marinade resolved for this main; while it catches up with a new main, none.
        val resolved = seasoning?.takeIf { main != null && it.request.mainId == main.id }
        val seasoningId = resolved?.selectedId?.takeIf { snapshot.recipe(it) != null }

        val composed = main?.let { ComposedMeal(it.id, sides.map { side -> side.id }, seasoningId, portions) }
        // A slot that passed while composing can't be matched (the plan simulation skips it).
        val match = composed?.takeIf { !slot.date.isBefore(snapshot.today) }?.let { MealComposer.match(snapshot, it, slot.date, slot.mealType) }
        val dishBuckets = match?.dishes?.associate { it.recipe.recipe.id to it.bucket }.orEmpty()

        val suggestionsById = suggestions.associateBy { it.recipe.id }
        val sideFilter = cuisineIds ?: main?.let { snapshot.cuisinesOf(it.id) }.orEmpty()
        val chosenSides = sides.map { side ->
            SideOptionUi(
                id = side.id,
                name = side.name,
                bucket = dishBuckets[side.id] ?: suggestionsById[side.id]?.scored?.match?.bucket,
                sharesCuisine = suggestionsById[side.id]?.sharesCuisine
                    ?: (snapshot.cuisinesOf(side.id) intersect sideFilter).isNotEmpty(),
            )
        }
        val chosenIds = sides.mapTo(HashSet()) { it.id }
        val suggestedSides = suggestions.filter { it.recipe.id !in chosenIds }.map {
            SideOptionUi(it.recipe.id, it.recipe.name, it.scored.match.bucket, it.sharesCuisine)
        }

        val seasoningUi = main?.seasoning?.takeIf { it != Seasoning.NONE }?.let { kind ->
            SeasoningUi(kind, seasoningId, seasoningId?.let { snapshot.recipe(it)?.name })
        }
        val picker = resolved?.options?.let { options ->
            seasoningPickerView(
                resolved.request.kind,
                main?.mainProtein?.takeIf { it != Protein.NONE },
                options.suitsOnly,
                options.suiting,
                options.all,
                seasoningId,
            )
        }

        return ComposeMealUiState.Ready(
            slot = slot,
            today = snapshot.today,
            cuisines = cuisines.map { CuisineUi(it.id, it.name, it.id == input.cuisineId) },
            cuisineId = input.cuisineId,
            mainQuery = input.mainQuery,
            mains = mains,
            main = main?.let { ComposedDishUi(it.id, it.name, dishBuckets[it.id]) },
            mainOffCuisine = main != null && input.cuisineId != null && input.cuisineId !in snapshot.cuisinesOf(main.id),
            chosenSides = chosenSides,
            suggestedSides = suggestedSides,
            seasoning = seasoningUi,
            seasoningPicker = picker,
            portions = portions,
            combined = match?.let { m ->
                CombinedBucketUi(
                    bucket = m.bucket,
                    missing = m.missingIngredientIds.mapNotNull { snapshot.ingredient(it)?.name }.sortedWith(String.CASE_INSENSITIVE_ORDER),
                )
            },
            composed = composed,
        )
    }

    /** The meal's portions: as set (or the main's default), else what the slot eats. */
    private fun portionsOf(input: Input, kitchen: KitchenState, slot: SlotRef): Int =
        (input.portions ?: kitchen.snapshot.portionsFor(slot.date, slot.mealType)).coerceIn(1, MAX_PORTIONS)

    /** What's been picked; [portions] null until the main's default loads or they're set. */
    private data class Input(
        val cuisineId: Long?,
        val mainId: Long?,
        val sideIds: List<Long> = emptyList(),
        val mainQuery: String = "",
        val portions: Int? = null,
        val portionsEdited: Boolean = false,
        val seasoning: SeasoningChoice = SeasoningChoice.Default,
        val pickerOpen: Boolean = false,
        val suitsOnly: Boolean = true,
    )

    /** The rub or marinade: the default pick, none ("None this time"), or one chosen in the picker. */
    private sealed interface SeasoningChoice {
        data object Default : SeasoningChoice

        data object None : SeasoningChoice

        data class Fixed(val recipeId: Long) : SeasoningChoice
    }

    private data class SeasoningRequest(
        val mainId: Long,
        val kind: Seasoning,
        val portions: Int,
        val choice: SeasoningChoice,
        val pickerOpen: Boolean,
        val suitsOnly: Boolean,
    )

    private data class SeasoningResolved(val request: SeasoningRequest, val selectedId: Long?, val options: PickerOptions?)

    /** The picker's options: [suiting] the main's protein when [suitsOnly], and [all] of them. */
    private data class PickerOptions(val suitsOnly: Boolean, val suiting: List<SeasoningOption>, val all: List<SeasoningOption>)

    internal companion object {
        const val MAX_PORTIONS = 99
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

private val Seasoning.seasoningType: RecipeType?
    get() = when (this) {
        Seasoning.RUBBED -> RecipeType.SPICE_RUB
        Seasoning.MARINATED -> RecipeType.MARINADE
        Seasoning.NONE -> null
    }
