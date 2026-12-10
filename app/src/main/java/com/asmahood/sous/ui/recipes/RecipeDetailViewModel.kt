package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.grocery.GroceryAdds
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SetSubstitutionResult
import com.asmahood.sous.data.recipe.RecipeExtras
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.match.LineMatch
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.PresenceCheck
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.match.SubstitutePart
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.SubstituteOption
import com.asmahood.sous.engine.snapshot.RecipeCook
import com.asmahood.sous.engine.snapshot.RecipeHistory
import com.asmahood.sous.engine.substitution.SubstituteChoice
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.Plurals
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.ui.history.usedSubstitutes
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
 *
 * A line an in-stock substitute covers says so, with the substitute's amounts and note (#30 AC2),
 * and can switch to another substitute in stock or back to the original (#30 AC3). Opened from a
 * planned meal, the switch is saved to the meal ([PlanRepository.setSubstitution]), so the plan,
 * the grocery list and the cook review follow it; otherwise it is kept here, like the portions, and
 * passed to the match. A line using the original by choice offers the substitute back when one is in
 * stock: that is found by matching once more with those lines picking a substitute.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecipeDetailViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val recipes: RecipeRepository,
    kitchen: KitchenStateRepository,
    tags: TagRepository,
    private val groceryAdds: GroceryAdds,
    private val plans: PlanRepository,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<RecipeDetail>()
    private val recipeId = route.recipeId

    /** The planned meal the recipe was opened from, whose own reservations count as available. */
    private val mealId = route.mealId

    /** The portions to match at; null for the recipe's own servings. */
    private val portions: StateFlow<Int?> = savedStateHandle.getStateFlow(PORTIONS_KEY, null)

    /** The substitutes chosen here, off the plan: recipe line id to substitution id, null for the original. */
    private val chosen: Flow<Map<Long, Long?>> =
        savedStateHandle.getStateFlow<LongArray?>(CHOSEN_KEY, null).map { decodeChosen(it) }.distinctUntilChanged()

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

    /** Whether the shown match is for a planned meal, whose substitutes are saved to it. */
    @Volatile
    private var shownPlanned: Boolean = false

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

    /** Whether [mealId] is a meal still planned, whose substitute choices are saved to it. */
    private val planned: Flow<Boolean> =
        states.map { state -> mealId != null && state.snapshot.plannedCookMeals().any { it.meal.id == mealId } }.distinctUntilChanged()

    /** What to match: the portions, and the substitutes chosen here unless they're saved to a planned meal. */
    private val request: Flow<MatchRequest?> =
        combine(chosenPortions, chosen, planned) { p, c, isPlanned -> p?.let { MatchRequest(it, if (isPlanned) emptyMap() else c, isPlanned) } }
            .distinctUntilChanged()

    /** The recipe matched as [request] asks, in the planned meal's context if any; null until the kitchen state has the recipe. */
    private val match: Flow<Matched?> =
        request.flatMapLatest { r ->
            if (r == null) flowOf(null) else kitchen.observeMatch(recipeId, r.portions, mealId, r.chosen).map { m -> m?.let { Matched(it, r) } }
        }

    /**
     * The match again with each line that uses the original by choice picking a substitute (the
     * first defined for it, else the best in stock), to tell which of them have one in stock; null
     * when no line uses the original by choice.
     */
    private val probe: Flow<RecipeMatch?> =
        combine(match, states) { m, state -> m?.let { probeRequest(it, state.snapshot) } }
            .distinctUntilChanged()
            .flatMapLatest { r -> if (r == null) flowOf(null) else kitchen.observeMatch(recipeId, r.portions, mealId, r.chosen) }

    /** The match, the probe and the snapshot it was read from, together. */
    private val shown: Flow<Shown?> =
        combine(match, probe, states) { m, p, state -> m?.let { Shown(it, p, state.snapshot) } }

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
        combine(recipes.observeRecipeExtras(recipeId), shown, history, labels, actions) { extras, m, h, (cuisines, tagNames), (isBusy, dialog, chosen) ->
            when {
                // The database is the truth for whether it exists; the kitchen state can lag a moment behind.
                extras == null -> RecipeDetailUiState.Gone
                m == null -> RecipeDetailUiState.Loading
                else -> RecipeDetailUiState.Loaded(
                    recipe = toView(m, extras, h, cuisines, tagNames),
                    busy = isBusy,
                    confirmDelete = dialog,
                    portions = chosen ?: m.matched.match.recipe.portions,
                    substitutes = m.matched.request.chosen,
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

    /**
     * The substitute sheet's choice for line [lineId]: substitution [substitutionId], or the
     * original when null (#30 AC3).
     */
    fun onSwitchSubstitute(lineId: Long, substitutionId: Long?) {
        choose(lineId, substitutionId?.let { SubstituteChoice.Pick(it) } ?: SubstituteChoice.Original)
    }

    /** A line using the original by choice goes back to the substitute in stock with the earliest use-by. */
    fun onUseSubstitute(lineId: Long) {
        choose(lineId, SubstituteChoice.Auto)
    }

    private fun choose(lineId: Long, choice: SubstituteChoice) {
        val meal = mealId
        if (meal != null && shownPlanned) {
            viewModelScope.launch {
                val result = try {
                    plans.setSubstitution(meal, lineId, choice)
                } catch (e: SQLiteException) {
                    null
                }
                if (result != SetSubstitutionResult.Set) _events.send(RecipeDetailEvent.Failed(RecipeMenuAction.SUBSTITUTE))
            }
            return
        }
        val current = decodeChosen(savedStateHandle.get<LongArray>(CHOSEN_KEY))
        val next = when (choice) {
            SubstituteChoice.Auto -> current - lineId
            SubstituteChoice.Original -> current + (lineId to null)
            is SubstituteChoice.Pick -> current + (lineId to choice.substitutionId)
        }
        savedStateHandle[CHOSEN_KEY] = encodeChosen(next)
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

    /** Match at [portions] with substitutes [chosen] per line; [planned] when for a planned meal. */
    private data class MatchRequest(val portions: Int, val chosen: Map<Long, Long?>, val planned: Boolean = false)

    private data class Matched(val match: RecipeMatch, val request: MatchRequest)

    private data class Shown(val matched: Matched, val probe: RecipeMatch?, val snapshot: KitchenSnapshot)

    /** The recipe lines that use the original by choice: the meal's saved choices, then those made here. */
    private fun originalsChosen(matched: Matched, snapshot: KitchenSnapshot): Set<Long> =
        (mealId?.let { snapshot.substitutionsOf(it) }.orEmpty() + matched.request.chosen).filterValues { it == null }.keys

    /** The probe's request for [matched], or null when no line uses the original by choice. */
    private fun probeRequest(matched: Matched, snapshot: KitchenSnapshot): MatchRequest? {
        val originals = originalsChosen(matched, snapshot)
        val picks = matched.match.lines
            .filter { it.status.countsAsMissing && it.line.source.line.id in originals }
            .mapNotNull { line ->
                snapshot.substitutesFor(line.ingredient.id).firstOrNull()?.let { line.line.source.line.id to it.substitution.id }
            }
        if (picks.isEmpty()) return null
        return MatchRequest(matched.match.recipe.portions, matched.request.chosen + picks)
    }

    private data class HistoryAt(
        val history: RecipeHistory,
        val cooks: List<RecipeCook>,
        val today: LocalDate,
        val zone: ZoneId,
        val householdPortions: Int,
    )

    private fun toView(
        shown: Shown,
        extras: RecipeExtras,
        at: HistoryAt,
        cuisines: List<String>,
        tagNames: List<String>,
    ): RecipeDetailView {
        val match = shown.matched.match
        val originals = originalsChosen(shown.matched, shown.snapshot)
        shownMatch = match
        shownPlanned = shown.matched.request.planned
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
                entries = at.cooks.map { CookEntryView(it.mealId, it.date, it.mealType, it.portions, it.rating, it.pairedWith, usedSubstitutes(it.substitutions)) },
            ),
            notes = extras.notes.map { NoteView(it.text, it.createdAt.atZone(at.zone).toLocalDate()) },
            lines = match.lines.mapIndexed { index, line ->
                val onOriginal = line.line.source.line.id in originals
                line.toView(match.recipe.factor, shown.snapshot, shown.probe?.lines?.getOrNull(index)?.takeIf { onOriginal })
            },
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

        /** Where the substitutes chosen off the plan are kept, as pairs of line id and substitution id (0: the original). */
        const val CHOSEN_KEY = "chosenSubstitutes"

        fun encodeChosen(chosen: Map<Long, Long?>): LongArray =
            chosen.entries.flatMap { (line, substitution) -> listOf(line, substitution ?: ORIGINAL) }.toLongArray()

        fun decodeChosen(encoded: LongArray?): Map<Long, Long?> =
            encoded?.toList()?.chunked(2)?.filter { it.size == 2 }?.associate { (line, substitution) ->
                line to substitution.takeIf { it != ORIGINAL }
            }.orEmpty()

        /** Room ids start at 1, so 0 stands for "use the original". */
        private const val ORIGINAL = 0L

    }
}

private fun TonightCaveat.toView(): CaveatView = when (this) {
    is TonightCaveat.Thaw -> CaveatView.Thaw(ingredients.map { it.name } + listOfNotNull(madeAhead?.name))
    is TonightCaveat.MarinadeWontFit -> CaveatView.MarinadeWontFit(marinateMinHours, hoursUntilDinner)
}

/**
 * The line as shown, with [snapshot] to word its substitutes. [probe] is the same line matched with
 * a substitute picked, when this one uses the original by choice.
 */
internal fun LineMatch.toView(factor: Double, snapshot: KitchenSnapshot? = null, probe: LineMatch? = null): DetailLine {
    val ingredient = ingredient
    val status = status
    val substitute = when {
        status is LineStatus.Substitute -> SubstituteChoices(
            original = ingredient.name.inSentence(),
            originalStatus = status.original.toView(ingredient),
            options = listOf(status.toOptionView()) + status.alternatives.map { it.toOptionView(line, snapshot) },
            originalChosen = false,
        )
        probe != null && probe.status is LineStatus.Substitute && status.countsAsMissing -> {
            val found = probe.status as LineStatus.Substitute
            SubstituteChoices(
                original = ingredient.name.inSentence(),
                originalStatus = status.toView(ingredient),
                options = listOf(found.toOptionView()) + found.alternatives.map { it.toOptionView(line, snapshot) },
                originalChosen = true,
            )
        }
        else -> null
    }
    return DetailLine(
        lineId = line.source.line.id,
        text = detailLineText(line, factor),
        ingredientName = ingredient.name,
        status = status.toView(ingredient),
        optional = optional,
        needsThaw = needsThaw,
        reserved = reserved.map { ReservedView(ingredient.amount(it.amount), it.date, it.mealType) },
        substitute = substitute,
    )
}

/** The substitute in use, with its parts at the line's amount. */
private fun LineStatus.Substitute.toOptionView(): SubstituteOptionView = SubstituteOptionView(
    substitutionId = option.substitution.id,
    names = parts.joinToString(" + ") { it.ingredient.name.inSentence() },
    amounts = parts.takeIf { list -> list.all { it.writtenAmount != null } }?.joinToString(" + ") { it.amountText() },
    note = note,
)

private fun SubstitutePart.amountText(): String = partAmount(writtenAmount!!, unit, ingredient)

/**
 * Another substitute in stock for [line], its parts scaled by the line's amount over the
 * substitution's own (as the engine scales them); no amounts when the line has none or a unit won't
 * convert.
 */
private fun SubstituteOption.toOptionView(line: ScaledLine, snapshot: KitchenSnapshot?): SubstituteOptionView {
    val ingredients = parts.map { snapshot?.ingredient(it.ingredientId) }
    val ratio = snapshot?.let { ratio(line, it) }
    return SubstituteOptionView(
        substitutionId = substitution.id,
        names = ingredients.joinToString(" + ") { it?.name?.inSentence().orEmpty() },
        amounts = ratio?.takeIf { ingredients.all { it != null } }?.let { r ->
            parts.zip(ingredients).joinToString(" + ") { (part, ingredient) -> partAmount(part.amount * r, part.unit, ingredient!!) }
        },
        note = substitution.note,
    )
}

private fun SubstituteOption.ratio(line: ScaledLine, snapshot: KitchenSnapshot): Double? {
    val needed = (line.base as? LineAmount.Base)?.amount ?: return null
    val ingredient = line.source.ingredient
    val per = when (val result = UnitConverter.toBase(amount, unit, ingredient, snapshot.unitsOf(ingredient.id))) {
        is ConversionResult.Converted -> result.amount
        is ConversionResult.NeedsConversion -> return null
    }
    return if (per > 0.0) needed / per else null
}

/**
 * "1 cup milk", "2 cans canned tomatoes", "⅓ onion", "2 red onions": [amount] [unit] of
 * [ingredient]. A plain count is in the ingredient's each unit. A unit the name already ends with
 * ("1 onion" of onion, "1 lime" of lime) isn't said twice.
 */
internal fun partAmount(amount: Double, unit: String, ingredient: Ingredient): String {
    val name = ingredient.name.inSentence()
    val plainCount = unit == UnitConverter.PLAIN_COUNT_UNIT
    val word = if (plainCount) ingredient.eachUnitName else unit
    return when {
        word == null || word.isBlank() -> "${UnitFormatter.format(amount, null)} $name"
        name.endsWith(word.trim(), ignoreCase = true) -> "${UnitFormatter.format(amount, null)} ${Plurals.forCount(name, amount)}"
        plainCount -> "${UnitFormatter.format(amount, Plurals.forCount(word, amount))} $name"
        else -> "${UnitFormatter.format(amount, unit)} $name"
    }
}

/** A catalog name as it reads mid-sentence: "Onion" → "onion"; "BBQ sauce" stays. */
internal fun String.inSentence(): String =
    if (length > 1 && this[1].isUpperCase()) this else replaceFirstChar { it.lowercaseChar() }

private fun LineStatus.toView(ingredient: Ingredient): LineStatusView = when (this) {
    is LineStatus.InStock -> LineStatusView.InStock
    is LineStatus.SlightlyShort -> LineStatusView.SlightlyShort(ingredient.amount(have), ingredient.amount(needed))
    is LineStatus.Short -> LineStatusView.Short(ingredient.amount(have), ingredient.amount(needed))
    LineStatus.Missing -> LineStatusView.Missing
    is LineStatus.Staple -> LineStatusView.Staple(level)
    is LineStatus.Present -> LineStatusView.Present(toTaste = reason == PresenceCheck.TO_TASTE)
    is LineStatus.Substitute -> LineStatusView.Substitute(toOptionView())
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
