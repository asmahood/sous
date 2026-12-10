package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.grocery.GroceryAdds
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.recipe.RecipeExtras
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.match.LineMatch
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.PresenceCheck
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.snapshot.RecipeCook
import com.asmahood.sous.engine.snapshot.RecipeHistory
import com.asmahood.sous.ui.kitchen.formatAmount
import com.asmahood.sous.ui.navigation.RecipeDetail
import com.asmahood.sous.ui.plan.MealAdded
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * One recipe, read-only (#8): its basics, cuisines and tags, each ingredient line's stock status,
 * the readiness bucket and tonight caveats, its cook history and notes, and its steps. Everything
 * follows the kitchen state, so statuses change as inventory does without leaving (#8 AC5).
 *
 * The lines are matched at the portions chosen with the portions control (#153), the recipe's own
 * servings until the user changes it. Opened from a planned meal's slot ([RecipeDetail.mealId]), it
 * starts at that meal's portions and is matched in its context: what the meal has reserved counts as
 * available, and its lines don't say it's reserved for the meal itself (#40). Scaling only changes what's shown: the saved recipe and its
 * times never change. The choice is kept in the [SavedStateHandle], so it survives rotation and
 * process death, but opening the recipe again starts back at its own servings. The menu duplicates the recipe (the screen then opens the copy) and deletes it after
 * confirming; once it's gone the state is [RecipeDetailUiState.Gone] and the screen leaves.
 *
 * An Almost recipe's Add missing to list (#33 AC2) puts what each missing or short line still needs,
 * at the chosen portions, on the grocery list as manual items for the recipe; a line's own button
 * (#26 AC4) puts that whole line there. Adding again replaces the recipe's item for the ingredient
 * rather than adding another, and the snackbar offers Undo ([groceryAdd]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecipeDetailViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val recipes: RecipeRepository,
    kitchen: KitchenStateRepository,
    tags: TagRepository,
    private val groceryAdds: GroceryAdds,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<RecipeDetail>()
    private val recipeId = route.recipeId

    /** The planned meal the recipe was opened from, whose own reservations count as available. */
    private val mealId = route.mealId

    /** The portions to match at; null for the recipe's own servings. */
    private val portions: StateFlow<Int?> = savedStateHandle.getStateFlow(PORTIONS_KEY, null)

    private val busy = MutableStateFlow(false)
    private val confirmDelete = MutableStateFlow<ConfirmDelete?>(null)

    private val _events = Channel<RecipeDetailEvent>(Channel.BUFFERED)

    /** Duplicate's copy to open, and failures for a snackbar. */
    val events: Flow<RecipeDetailEvent> = _events.receiveAsFlow()

    /** The latest add to the grocery list and its Undo. */
    val groceryAdd = GroceryAddUndo(groceryAdds, viewModelScope) {
        _events.send(RecipeDetailEvent.Failed(RecipeMenuAction.ADD_TO_LIST))
    }

    /** The match the screen shows now, for adding to the grocery list what it shows. */
    @Volatile
    private var shownMatch: RecipeMatch? = null

    private val states = kitchen.state.filterNotNull()

    /**
     * The portions shown before the user picks any: the planned meal's when opened from one still
     * planned, else the recipe's servings; null until the kitchen state has the recipe.
     */
    private val defaultPortions: Flow<Int?> = states.map { state ->
        val snapshot = state.snapshot
        snapshot.recipe(recipeId)?.let { recipe ->
            mealId?.let { id -> snapshot.plannedCookMeals().firstOrNull { it.meal.id == id }?.meal?.portions } ?: recipe.servings
        }
    }.distinctUntilChanged()

    /** The portions chosen, else the default; null until the kitchen state has the recipe. */
    private val chosenPortions: Flow<Int?> =
        combine(defaultPortions, portions) { default, chosen -> default?.let { chosen ?: it } }.distinctUntilChanged()

    /** The recipe matched at [chosenPortions], in the planned meal's context if any; null until the kitchen state has the recipe. */
    private val match: Flow<RecipeMatch?> =
        chosenPortions.flatMapLatest { p -> if (p == null) flowOf(null) else kitchen.observeMatch(recipeId, p, mealId) }

    private val history: Flow<HistoryAt> =
        states.map {
            val snapshot = it.snapshot
            HistoryAt(snapshot.historyOf(recipeId), snapshot.cooksOf(recipeId), it.today, snapshot.zone, snapshot.settings.dinnerPortions)
        }.distinctUntilChanged()

    private val labels: Flow<Pair<List<String>, List<String>>> =
        combine(tags.observeRecipeCuisines(recipeId), tags.observeRecipeTags(recipeId)) { c, t ->
            c.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER) to t.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER)
        }

    /**
     * Busy, the Delete confirmation and the chosen portions. The portions skip the match, which runs
     * off the main thread, so the control and Cooked it follow a tap at once (#190).
     */
    private val actions: Flow<Triple<Boolean, ConfirmDelete?, Int?>> = combine(busy, confirmDelete, chosenPortions, ::Triple)

    val uiState: StateFlow<RecipeDetailUiState> =
        combine(recipes.observeRecipeExtras(recipeId), match, history, labels, actions) { extras, m, h, (cuisines, tagNames), (isBusy, dialog, chosen) ->
            when {
                // The database is the truth for whether it exists; the kitchen state can lag a moment behind.
                extras == null -> RecipeDetailUiState.Gone
                m == null -> RecipeDetailUiState.Loading
                else -> RecipeDetailUiState.Loaded(
                    recipe = toView(m, extras, h, cuisines, tagNames),
                    busy = isBusy,
                    confirmDelete = dialog,
                    portions = chosen ?: m.recipe.portions,
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), RecipeDetailUiState.Loading)

    private val loaded: RecipeDetailUiState.Loaded? get() = uiState.value as? RecipeDetailUiState.Loaded

    /**
     * The portions control: match and show the recipe at [value] portions, kept within
     * 1..[MAX_PORTIONS]. The saved recipe doesn't change.
     */
    fun onPortionsChange(value: Int) {
        savedStateHandle[PORTIONS_KEY] = value.coerceIn(1, MAX_PORTIONS)
    }

    /** The menu's Duplicate: copies the recipe; the screen then opens the copy. */
    fun onDuplicate() {
        if (loaded == null) return
        run(RecipeMenuAction.DUPLICATE) {
            // Null when it's already gone; the state then turns Gone by itself.
            recipes.duplicateRecipe(recipeId)?.let { _events.send(RecipeDetailEvent.Duplicated(it)) }
        }
    }

    /**
     * Add missing to list: what each missing or short required line still needs, at the portions
     * shown, goes on the grocery list for this recipe (#33 AC2-AC3).
     */
    fun onAddMissingToList() {
        val match = shownMatch ?: return
        val needs = GroceryShortfall.of(match)
        if (needs.isEmpty()) return
        val name = match.recipe.recipe.name
        groceryAdd.add({ GroceryAddMessage.Missing(name, it.count) }) { groceryAdds.addForRecipe(recipeId, name, needs) }
    }

    /** A line's add to list: line [index] as shown, all of it, goes on the grocery list for this recipe (#26 AC4). */
    fun onAddLineToList(index: Int) {
        val match = shownMatch ?: return
        val line = match.lines.getOrNull(index) ?: return
        val need = GroceryShortfall.ofLine(line)
        val name = match.recipe.recipe.name
        groceryAdd.add({ GroceryAddMessage.Added(line.ingredient.name) }) { groceryAdds.addForRecipe(recipeId, name, listOf(need)) }
    }

    /** Add to plan planned [added] (Add meal returned here): says so in a snackbar. */
    fun onMealAdded(added: MealAdded) {
        viewModelScope.launch { _events.send(RecipeDetailEvent.Planned(added)) }
    }

    /** The menu's Delete: finds the planned days it would change, then asks to confirm. */
    fun onDelete() {
        val name = loaded?.recipe?.name ?: return
        run(RecipeMenuAction.DELETE) {
            confirmDelete.value = ConfirmDelete(name, recipes.upcomingPlannedDays(recipeId))
        }
    }

    fun onConfirmDelete() {
        if (confirmDelete.value == null) return
        confirmDelete.value = null
        // Deleted, or already gone: either way the state turns Gone and the screen leaves.
        run(RecipeMenuAction.DELETE) { recipes.deleteRecipe(recipeId) }
    }

    fun onDismissDialog() {
        confirmDelete.value = null
    }

    /** Runs [action] with the menu off, telling the screen if the database fails. */
    private fun run(which: RecipeMenuAction, action: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                action()
            } catch (e: SQLiteException) {
                _events.send(RecipeDetailEvent.Failed(which))
            } finally {
                busy.value = false
            }
        }
    }

    private data class HistoryAt(
        val history: RecipeHistory,
        val cooks: List<RecipeCook>,
        val today: LocalDate,
        val zone: ZoneId,
        val householdPortions: Int,
    )

    private fun toView(
        match: RecipeMatch,
        extras: RecipeExtras,
        at: HistoryAt,
        cuisines: List<String>,
        tagNames: List<String>,
    ): RecipeDetailView {
        shownMatch = match
        val recipe = match.recipe.recipe
        val history = at.history
        return RecipeDetailView(
            id = recipe.id,
            name = recipe.name,
            type = recipe.type,
            servings = recipe.servings,
            portions = match.recipe.portions,
            householdPortions = at.householdPortions,
            prepMinutes = recipe.prepMinutes,
            cookMinutes = recipe.cookMinutes,
            photoPath = recipe.photoPath,
            mainProtein = recipe.mainProtein?.takeIf { it != Protein.NONE },
            suits = extras.suits.sorted(),
            cuisines = cuisines,
            tags = tagNames,
            bucket = match.bucket,
            missingCount = match.missingCount,
            caveats = match.caveats.map { it.toView() },
            lastCooked = history.lastCookedOn?.let { LastCooked(it, history.latestRating) },
            cookHistory = CookHistoryView(
                timesCooked = history.timesCooked,
                entries = at.cooks.map { CookEntryView(it.mealId, it.date, it.mealType, it.portions, it.rating, it.pairedWith) },
            ),
            notes = extras.notes.map { NoteView(it.text, it.createdAt.atZone(at.zone).toLocalDate()) },
            lines = match.lines.map { it.toView(match.recipe.factor) },
            steps = extras.steps,
            today = at.today,
        )
    }

    internal companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** The most portions the control goes up to. */
        const val MAX_PORTIONS = 99

        /** Where the chosen portions are kept across rotation and process death. */
        const val PORTIONS_KEY = "portions"

    }
}

private fun TonightCaveat.toView(): CaveatView = when (this) {
    is TonightCaveat.Thaw -> CaveatView.Thaw(ingredients.map { it.name } + listOfNotNull(madeAhead?.name))
    is TonightCaveat.MarinadeWontFit -> CaveatView.MarinadeWontFit(marinateMinHours, hoursUntilDinner)
}

internal fun LineMatch.toView(factor: Double): DetailLine {
    val ingredient = ingredient
    return DetailLine(
        text = detailLineText(line, factor),
        ingredientName = ingredient.name,
        status = status.toView(ingredient),
        optional = optional,
        needsThaw = needsThaw,
        reserved = reserved.map { ReservedView(ingredient.amount(it.amount), it.date, it.mealType) },
    )
}

private fun LineStatus.toView(ingredient: Ingredient): LineStatusView = when (this) {
    is LineStatus.InStock -> LineStatusView.InStock
    is LineStatus.SlightlyShort -> LineStatusView.SlightlyShort(ingredient.amount(have), ingredient.amount(needed))
    is LineStatus.Short -> LineStatusView.Short(ingredient.amount(have), ingredient.amount(needed))
    LineStatus.Missing -> LineStatusView.Missing
    is LineStatus.Staple -> LineStatusView.Staple(level)
    is LineStatus.Present -> LineStatusView.Present(toTaste = reason == PresenceCheck.TO_TASTE)
    // Covered by a substitute; shown as in stock until the recipe view names the substitute.
    is LineStatus.Substitute -> LineStatusView.InStock
    // A rub or marinade line covered by its made-ahead batch, at the batch's level.
    is LineStatus.MadeAhead -> LineStatusView.Staple(level)
}

/**
 * How a recipe line reads at [factor] times the recipe's servings (#6 AC6: the user's own wording).
 * At the recipe's own servings it is the line exactly as typed. Scaled (#153), only the amount and
 * unit change: the scaled amount ("≈ 3 cloves", "1.5 kg") followed by the typed ingredient words and
 * note ("garlic, minced"). "To taste" lines never scale, so they stay as typed too.
 */
internal fun detailLineText(line: ScaledLine, factor: Double): String {
    val typed = line.source.line.originalText
    val display = line.display
    if (factor == 1.0 || display == null) return typed
    val parsed = IngredientLineParser.parse(typed)
    val amount = if (line.approximate) "≈ $display" else display
    val words = listOfNotNull(parsed.ingredient.takeIf { it.isNotBlank() }, parsed.prepNote).joinToString(", ")
    val optional = if (parsed.optional) " ${IngredientLineText.OPTIONAL_MARKER}" else ""
    return "$amount $words$optional".trim()
}

private fun Ingredient.amount(base: Double): String = formatAmount(base, baseUnit, eachUnitName)
