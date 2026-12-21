package com.asmahood.sous.ui.history

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.cook.CookRepository
import com.asmahood.sous.data.cook.DeleteCookResult
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.rating.RateResult
import com.asmahood.sous.data.rating.RatingRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.baseOf
import com.asmahood.sous.engine.snapshot.CookSession
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Duration
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The History screen (#46 AC3, #44 AC4): every cooked meal from the shared kitchen state, newest
 * first, narrowed by recipe, cuisine and protein filters kept in [SavedStateHandle]; each main
 * and side can be rated, re-rated or cleared, and each cook deleted (#46 AC4), restoring its
 * inventory when it was marked cooked within [CookRepository.RESTORE_WINDOW].
 *
 * Opened as [com.asmahood.sous.ui.navigation.History] with a `recipeId`, that recipe is the
 * first pick of the recipe filter.
 */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    kitchenState: KitchenStateRepository,
    tags: TagRepository,
    private val ratings: RatingRepository,
    private val cooks: CookRepository,
    private val clock: Clock,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    init {
        // Only the first time: later picks, and a restore after process death, win.
        val recipeId = savedStateHandle.get<Long>(ARG_RECIPE_ID)
        if (recipeId != null && !savedStateHandle.contains(KEY_RECIPES)) {
            savedStateHandle[KEY_RECIPES] = longArrayOf(recipeId)
        }
    }

    private val filters: Flow<HistoryFilters> = combine(
        savedStateHandle.getStateFlow(KEY_RECIPES, LongArray(0)),
        savedStateHandle.getStateFlow(KEY_CUISINES, LongArray(0)),
        savedStateHandle.getStateFlow(KEY_PROTEINS, emptyArray<String>()),
    ) { recipeIds, cuisineIds, proteins ->
        HistoryFilters(
            recipeIds = recipeIds.toSet(),
            cuisineIds = cuisineIds.toSet(),
            proteins = Protein.entries.filterTo(LinkedHashSet()) { it.name in proteins },
        )
    }

    private val snapshots: Flow<KitchenSnapshot> =
        kitchenState.state.filterNotNull().map { it.snapshot }.distinctUntilChanged()

    val uiState: StateFlow<HistoryUiState> = combine(
        snapshots,
        // Cuisine names only feed the cuisine filter; don't hold the list back for them.
        tags.observeCuisines().onStart { emit(emptyList()) },
        filters,
    ) { snapshot, cuisines, filters -> toUiState(snapshot, cuisines, filters) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), HistoryUiState.Loading)

    private val _messages = Channel<HistoryMessage>(Channel.BUFFERED)

    /** Failures for a snackbar. */
    val messages: Flow<HistoryMessage> = _messages.receiveAsFlow()

    private val _deleteDialog = MutableStateFlow<DeleteDialog?>(null)

    /** The delete confirmation on screen, if any. */
    val deleteDialog: StateFlow<DeleteDialog?> = _deleteDialog.asStateFlow()

    private var deleting = false

    /**
     * Asks to delete cook [mealId]: opens the confirmation, offering to restore its inventory when
     * it was marked cooked less than [CookRepository.RESTORE_WINDOW] ago.
     */
    fun requestDelete(mealId: Long) {
        val cookedAt = (uiState.value as? HistoryUiState.Loaded)?.entries?.find { it.mealId == mealId }?.cookedAt
        val canRestore = cookedAt != null && Duration.between(cookedAt, clock.instant()) < CookRepository.RESTORE_WINDOW
        _deleteDialog.value = DeleteDialog(mealId, canRestore)
    }

    /**
     * Deletes the cook in the open confirmation, restoring its inventory when [restore] and it's
     * on offer. Should the window have passed meanwhile, the confirmation stays open without the
     * offer; the list updates from the kitchen state.
     */
    fun confirmDelete(restore: Boolean) {
        val dialog = _deleteDialog.value ?: return
        if (deleting) return
        deleting = true
        viewModelScope.launch {
            val result = try {
                cooks.deleteCook(dialog.mealId, restore && dialog.canRestore)
            } finally {
                deleting = false
            }
            when (result) {
                is DeleteCookResult.Deleted -> {
                    _deleteDialog.value = null
                    _messages.send(
                        when {
                            result.leftAsIs > 0 -> HistoryMessage.DELETED_PARTLY_RESTORED
                            result.restored > 0 -> HistoryMessage.DELETED_RESTORED
                            else -> HistoryMessage.DELETED
                        },
                    )
                }
                DeleteCookResult.RestoreExpired -> _deleteDialog.value = dialog.copy(canRestore = false, expired = true)
                DeleteCookResult.NotFound -> {
                    _deleteDialog.value = null
                    _messages.send(HistoryMessage.COOK_GONE)
                }
            }
        }
    }

    /** Closes the delete confirmation without deleting. */
    fun dismissDelete() {
        _deleteDialog.value = null
    }

    /** Replaces every filter with [filters]; [HistoryFilters] with nothing set clears them all. */
    fun onFiltersChange(filters: HistoryFilters) {
        savedStateHandle[KEY_RECIPES] = filters.recipeIds.toLongArray()
        savedStateHandle[KEY_CUISINES] = filters.cuisineIds.toLongArray()
        savedStateHandle[KEY_PROTEINS] = filters.proteins.map { it.name }.toTypedArray()
    }

    /** Rates dish [dishId] of cook [mealId]; null clears its rating. The list updates from the kitchen state. */
    fun rate(mealId: Long, dishId: Long, rating: Rating?) {
        viewModelScope.launch {
            when (ratings.rate(mealId, mapOf(dishId to rating))) {
                RateResult.Saved -> Unit
                RateResult.MealNotFound, RateResult.NotCooked -> _messages.send(HistoryMessage.COOK_GONE)
            }
        }
    }

    private fun toUiState(snapshot: KitchenSnapshot, cuisines: List<Cuisine>, chosen: HistoryFilters): HistoryUiState.Loaded {
        val sessions = snapshot.cookSessions
        val facts = sessions.associate { it.mealId to factsOf(it, snapshot) }
        val options = HistoryFilterOptions(
            recipes = facts.values.flatMapTo(HashSet()) { it.recipeIds }
                .mapNotNull { id -> snapshot.recipe(id)?.let { HistoryOption(id, it.name) } }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            cuisines = facts.values.flatMapTo(HashSet()) { it.cuisineIds }.let { used ->
                cuisines.filter { it.id in used }.map { HistoryOption(it.id, it.name) }
                    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            },
            proteins = facts.values.flatMapTo(HashSet()) { it.proteins }.sorted(),
        )
        // Drop choices no longer on offer (a recipe deleted since), as the Recipes tab does.
        val filters = HistoryFilters(
            recipeIds = chosen.recipeIds.filterTo(LinkedHashSet()) { id -> options.recipes.any { it.id == id } },
            cuisineIds = chosen.cuisineIds.filterTo(LinkedHashSet()) { id -> options.cuisines.any { it.id == id } },
            proteins = chosen.proteins.filterTo(LinkedHashSet()) { it in options.proteins },
        )
        return HistoryUiState.Loaded(
            entries = sessions.filter { filters.matches(facts.getValue(it.mealId)) }.map { it.toView() },
            totalCooks = sessions.size,
            filters = filters,
            options = options,
        )
    }

    private fun factsOf(session: CookSession, snapshot: KitchenSnapshot): CookFacts {
        val recipes = session.dishes.mapNotNull { it.recipeId }
        val main = session.dishes.filter { it.role == DishRole.MAIN }.ifEmpty { session.dishes }.mapNotNull { it.recipeId }
        return CookFacts(
            recipeIds = recipes.toSet(),
            cuisineIds = main.flatMapTo(HashSet()) { snapshot.cuisinesOf(it) },
            proteins = main.mapNotNullTo(HashSet()) { snapshot.recipe(it)?.mainProtein },
        )
    }

    private fun CookSession.toView() = HistoryEntryView(
        mealId = mealId,
        date = date,
        cookedAt = cookedAt,
        mealType = mealType,
        portions = portions,
        dishes = dishes.map { dish ->
            val base = if (dish.role == DishRole.SEASONING) baseOf(dish, dishes)?.id else null
            HistoryDishView(dish.id, dish.recipeId, dish.recipeName, dish.role, dish.rating, base)
        },
        substitutions = usedSubstitutes(substitutions),
    )

    internal companion object {
        const val KEY_RECIPES = "filter_recipes"
        const val KEY_CUISINES = "filter_cuisines"
        const val KEY_PROTEINS = "filter_proteins"

        /** [com.asmahood.sous.ui.navigation.History]'s argument. */
        const val ARG_RECIPE_ID = "recipeId"
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
