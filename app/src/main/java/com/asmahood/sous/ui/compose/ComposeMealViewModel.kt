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
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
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
 * A rubbed or marinated main, and each seasoned, glazed or dressed side picked (#364), gets the rub,
 * marinade, seasoning, glaze or dressing [KitchenStateRepository.observeDefaultSeasoning]
 * pre-selects, until another (or "None this time") is chosen in its seasoning picker (#14).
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

    /**
     * What each seasoning comes from: one request for a rubbed or marinated main, then one for each
     * seasoned, glazed or dressed side picked, in order; empty without a main.
     */
    private val seasoningRequests: Flow<List<SeasoningRequest>> =
        combine(kitchenState.state.filterNotNull(), slot.filterNotNull(), input) { kitchen, slot, input ->
            val snapshot = kitchen.snapshot
            val main = input.mainId?.let { snapshot.recipe(it) }?.takeIf { it.type == RecipeType.MAIN } ?: return@combine emptyList()
            val sides = input.sideIds.mapNotNull { id -> snapshot.recipe(id)?.takeIf { it.type == RecipeType.SIDE } }
            val portions = portionsOf(input, kitchen, slot)
            (listOf(main) + sides).mapNotNull { base ->
                val kind = SeasoningRules.normalise(base.type, base.seasoning).takeIf { it != Seasoning.NONE } ?: return@mapNotNull null
                val choice = when (val choice = input.seasonings[base.id] ?: SeasoningChoice.Default) {
                    // A chosen one that's gone (or no longer of the kind) falls back to the default.
                    is SeasoningChoice.Fixed ->
                        if (snapshot.recipe(choice.recipeId)?.type == SeasoningRules.pairedType(kind)) choice else SeasoningChoice.Default
                    else -> choice
                }
                SeasoningRequest(base.id, kind, portions, choice, input.pickerFor == base.id, input.suitsOnly)
            }
        }.distinctUntilChanged()

    /** Each seasoning selected and, while its picker is open, its options; empty until resolved. */
    private val seasonings: Flow<List<SeasoningResolved>> = seasoningRequests.flatMapLatest { requests ->
        if (requests.isEmpty()) flowOf(emptyList()) else combine(requests.map(::resolve)) { it.toList() }
    }.onStart { emit(emptyList()) }

    private fun resolve(request: SeasoningRequest): Flow<SeasoningResolved> {
        val selected = when (val choice = request.choice) {
            SeasoningChoice.Default -> kitchenState.observeDefaultSeasoning(request.baseId, request.portions)
            SeasoningChoice.None -> flowOf(null)
            is SeasoningChoice.Fixed -> flowOf(choice.recipeId)
        }
        val options: Flow<PickerOptions?> = when {
            !request.pickerOpen -> flowOf(null)
            !request.suitsOnly -> kitchenState.observeSeasoningOptions(request.baseId, request.portions, suitsOnly = false)
                .map { PickerOptions(false, it, it) }
            else -> combine(
                kitchenState.observeSeasoningOptions(request.baseId, request.portions, suitsOnly = true),
                kitchenState.observeSeasoningOptions(request.baseId, request.portions, suitsOnly = false),
            ) { suiting, all -> PickerOptions(true, suiting, all) }
        }
        return combine(selected, options) { id, opts -> SeasoningResolved(request, id, opts) }
    }

    val uiState: StateFlow<ComposeMealUiState> =
        combine(
            kitchenState.state,
            slot,
            tags.observeCuisines().onStart { emit(emptyList()) },
            input,
            seasonings,
        ) { kitchen, slot, cuisines, input, seasonings ->
            if (kitchen == null || slot == null) ComposeMealUiState.Loading else readyState(kitchen, slot, cuisines, input, seasonings)
        }.stateIn(viewModelScope + dispatcher, startedNowWhileSubscribed(STOP_TIMEOUT_MILLIS), ComposeMealUiState.Loading)

    // ---- Actions ----

    /** Chooses cuisine [cuisineId], or none when null; the main and sides picked stay. */
    fun onPickCuisine(cuisineId: Long?) = input.update { it.copy(cuisineId = cuisineId) }

    fun onMainQueryChange(query: String) = input.update { it.copy(mainQuery = query) }

    /**
     * Picks main [recipeId]. The sides and the seasonings start again, since those picked for
     * another main may not suit this one; the portions follow its default unless set by hand.
     */
    fun onPickMain(recipeId: Long) {
        input.update {
            it.copy(mainId = recipeId, sideIds = emptyList(), seasonings = emptyMap(), pickerFor = null)
        }
        loadDefaultPortions(recipeId)
    }

    /** Back to the mains: drops the main and what was picked for it. */
    fun onClearMain() = input.update {
        it.copy(mainId = null, sideIds = emptyList(), seasonings = emptyMap(), pickerFor = null)
    }

    /** Adds side [recipeId] to the meal, or takes it (and its seasoning choice) off if it's on. */
    fun onToggleSide(recipeId: Long) = input.update {
        when {
            it.mainId == null -> it
            recipeId in it.sideIds -> it.copy(
                sideIds = it.sideIds - recipeId,
                seasonings = it.seasonings - recipeId,
                pickerFor = it.pickerFor.takeIf { open -> open != recipeId },
            )
            else -> it.copy(sideIds = it.sideIds + recipeId)
        }
    }

    fun onPortionsChange(portions: Int) =
        input.update { it.copy(portions = portions.coerceIn(1, MAX_PORTIONS), portionsEdited = true) }

    /** Opens the seasoning picker for [baseId]: the rubbed or marinated main, or a seasoned, glazed or dressed side. */
    fun onOpenSeasoningPicker(baseId: Long) {
        val ready = uiState.value as? ComposeMealUiState.Ready ?: return
        if (ready.seasoning?.baseId != baseId && baseId !in ready.sideSeasonings) return
        input.update { it.copy(pickerFor = baseId) }
    }

    fun onDismissSeasoningPicker() = input.update { it.copy(pickerFor = null) }

    fun onSuitsOnlyChange(only: Boolean) = input.update { it.copy(suitsOnly = only) }

    /** The open picker's choice for its dish: [recipeId], or "None this time" when null. Closes the picker. */
    fun onChooseSeasoning(recipeId: Long?) = input.update {
        val baseId = it.pickerFor ?: return@update it
        it.copy(seasonings = it.seasonings + (baseId to (recipeId?.let(SeasoningChoice::Fixed) ?: SeasoningChoice.None)), pickerFor = null)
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
        seasonings: List<SeasoningResolved>,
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

        // Each seasoning resolved for the main and sides shown; while one catches up with a change, none.
        val resolvedByBase = if (main == null) {
            emptyMap()
        } else {
            seasonings.filter { it.request.baseId == main.id || sides.any { side -> side.id == it.request.baseId } }
                .associateBy { it.request.baseId }
        }
        fun selectedFor(baseId: Long): Long? = resolvedByBase[baseId]?.selectedId?.takeIf { snapshot.recipe(it) != null }
        val seasoningId = main?.let { selectedFor(it.id) }
        val sideSeasoningIds = sides.mapNotNull { side -> selectedFor(side.id)?.let { side.id to it } }.toMap()

        val composed = main?.let { ComposedMeal(it.id, sides.map { side -> side.id }, seasoningId, portions, sideSeasoningIds) }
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

        fun seasoningUiOf(base: Recipe): SeasoningUi? =
            SeasoningRules.normalise(base.type, base.seasoning).takeIf { it != Seasoning.NONE }?.let { kind ->
                val id = selectedFor(base.id)
                SeasoningUi(kind, id, id?.let { snapshot.recipe(it)?.name }, base.id)
            }
        val seasoningUi = main?.let(::seasoningUiOf)
        val sideSeasonings = sides.mapNotNull { side -> seasoningUiOf(side)?.let { side.id to it } }.toMap()
        val picker = resolvedByBase.values.firstOrNull { it.options != null }?.let { resolved ->
            val base = snapshot.recipe(resolved.request.baseId)
            seasoningPickerView(
                resolved.request.kind,
                // A side without a main protein is offered what suits vegetables (#364 AC2).
                base?.mainProtein?.takeIf { it != Protein.NONE } ?: Protein.VEGETABLES.takeIf { base?.type == RecipeType.SIDE },
                resolved.options!!.suitsOnly,
                resolved.options.suiting,
                resolved.options.all,
                selectedFor(resolved.request.baseId),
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
            sideSeasonings = sideSeasonings,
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
        /** The seasoning chosen for each base (the main or a side) by recipe id; a base not in it has the default. */
        val seasonings: Map<Long, SeasoningChoice> = emptyMap(),
        /** The base whose seasoning picker is open; null while none is. */
        val pickerFor: Long? = null,
        val suitsOnly: Boolean = true,
    )

    /** A base's seasoning: the default pick, none ("None this time"), or one chosen in the picker. */
    private sealed interface SeasoningChoice {
        data object Default : SeasoningChoice

        data object None : SeasoningChoice

        data class Fixed(val recipeId: Long) : SeasoningChoice
    }

    private data class SeasoningRequest(
        val baseId: Long,
        val kind: Seasoning,
        val portions: Int,
        val choice: SeasoningChoice,
        val pickerOpen: Boolean,
        val suitsOnly: Boolean,
    )

    private data class SeasoningResolved(val request: SeasoningRequest, val selectedId: Long?, val options: PickerOptions?)

    /** The picker's options: [suiting] the base's protein when [suitsOnly], and [all] of them. */
    private data class PickerOptions(val suitsOnly: Boolean, val suiting: List<SeasoningOption>, val all: List<SeasoningOption>)

    internal companion object {
        const val MAX_PORTIONS = 99
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
