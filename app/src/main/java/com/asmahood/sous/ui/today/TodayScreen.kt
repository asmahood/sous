package com.asmahood.sous.ui.today

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.ui.components.RecipeThumbnail
import com.asmahood.sous.ui.components.UndoSnackbarEffect
import com.asmahood.sous.ui.kitchen.toUndoable
import com.asmahood.sous.ui.plan.MoveDialog
import com.asmahood.sous.ui.plan.PlanMessage
import com.asmahood.sous.ui.plan.messageText
import com.asmahood.sous.ui.plan.slotsText
import com.asmahood.sous.ui.recipes.GroceryAddSnackbarEffect
import com.asmahood.sous.ui.recipes.NutritionFilter
import com.asmahood.sous.ui.recipes.NutritionFilterChip
import com.asmahood.sous.ui.recipes.NutritionFilterSheet
import com.asmahood.sous.ui.suggest.ReasonChips
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.suggest.SuggestRecipeButton
import com.asmahood.sous.ui.suggest.MealAction
import com.asmahood.sous.ui.suggest.SuggestRecipeHost
import com.asmahood.sous.ui.suggest.SuggestRecipeViewModel
import com.asmahood.sous.ui.suggest.SuggestStart
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.usesoon.UseSoonCard
import com.asmahood.sous.ui.usesoon.UseSoonSummary
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Today tab home: a card per missed meal (#40 AC4), the Tonight card (#189) for today's planned lunch or dinner, the rating card (#44) for the newest cooked meal not yet rated, the Use soon card (#24 AC4) when something needs using soon and the Leftovers
 * card (#29 AC3) when there are leftovers with the leftovers marked eaten lately (#43 AC4), then "What can I make" for today's dinner (#29). A change
 * returned from an item opened here, or a portion eaten from the Leftovers card, is offered for undo.
 */
@Composable
fun TodayScreen(
    onOpenRecipe: (Long) -> Unit,
    onNewRecipe: () -> Unit,
    onOpenUseSoon: () -> Unit,
    onOpenItem: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onOpenHistory: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    /** The Ask Sous button: the cooking chat (#353 AC1). */
    onOpenAskSous: () -> Unit = {},
    /** A suggestion's Cooked it: the Mark as cooked review of recipe [Long] at dinner portions [Int]. */
    onCookedIt: (recipeId: Long, portions: Int, seasoningId: Long?) -> Unit = { _, _, _ -> },
    /** The Tonight card's Cooked it: the Mark as cooked review of planned meal [Long]. */
    onCookedMeal: (Long) -> Unit = {},
    /** The Tonight card's Start cooking: cook mode for planned meal [Long]. */
    onStartCookingMeal: (Long) -> Unit = {},
    /** The Tonight card's Open recipe for a cooking slot: recipe detail of [recipeId] for planned meal [mealId]. */
    onOpenMealRecipe: (recipeId: Long, mealId: Long) -> Unit = { id, _ -> onOpenRecipe(id) },
    /** A suggestion card's tap: recipe detail of [recipeId] with why it's suggested for [slot] (#32 AC3). */
    onOpenSuggestion: (recipeId: Long, slot: SlotRef) -> Unit = { id, _ -> onOpenRecipe(id) },
    /** A suggestion's Add to plan: the day and slot picker for recipe [Long]. */
    onAddToPlan: (Long) -> Unit = {},
    /** The digest card's tap: the digest screen. */
    onOpenDigest: () -> Unit = {},
    /** Called once the load gate opens (the first content shows); holds the launch splash until then. */
    onContentReady: () -> Unit = {},
    /**
     * An Almost card's Ask for a substitute: recipe detail of [recipeId] for [slot] (when known),
     * opening the sheet for missing line [lineId] (#50 AC1).
     */
    onAskSubstitute: (recipeId: Long, slot: SlotRef?, lineId: Long) -> Unit = { id, _, _ -> onOpenRecipe(id) },
    /** The recipe form, filled from the [com.asmahood.sous.data.importer.ImportedRecipeStore] token: a new recipe idea saved (#49 AC6). */
    onOpenRecipeForm: (String) -> Unit = {},
    /** What can I make's Cook a meal (#394): Compose a meal, to cook now. */
    onCookAMeal: () -> Unit = {},
    /** A suggested meal saved (#399): cook it, plan it, or edit one of its recipes. */
    onMealAction: (MealAction) -> Unit = {},
    viewModel: TodayViewModel = hiltViewModel(),
    digestViewModel: DigestCardViewModel = hiltViewModel(),
    aiViewModel: AiSubstitutesViewModel = hiltViewModel(),
    suggestViewModel: SuggestRecipeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val aiSubstitutes by aiViewModel.available.collectAsStateWithLifecycle()
    val canSuggestNew by suggestViewModel.available.collectAsStateWithLifecycle()
    SuggestRecipeHost(suggestViewModel, onOpenRecipeForm, onMealAction)
    val digest by digestViewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(digestViewModel) {
        digestViewModel.onResume()
        onPauseOrDispose {}
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        digestViewModel.onPromptAnswered(granted)
    }
    val useSoon by viewModel.useSoon.collectAsStateWithLifecycle()
    val leftovers by viewModel.leftovers.collectAsStateWithLifecycle()
    val rating by viewModel.rating.collectAsStateWithLifecycle()
    val tonight by viewModel.tonight.collectAsStateWithLifecycle()
    val missed by viewModel.missed.collectAsStateWithLifecycle()
    val rolled by viewModel.rolled.collectAsStateWithLifecycle()
    val today by viewModel.today.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    // Messages that name slots are worded in composition, where slot labels are.
    var ateShort by remember { mutableStateOf<TodayMessage.Ate?>(null) }
    var planMessage by remember { mutableStateOf<PlanMessage?>(null) }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                is TodayMessage.Ate -> {
                    if (message.short.isEmpty()) viewModel.onUndoable(message.done.toUndoable(resources, locale)) else ateShort = message
                    return@collect
                }
                is TodayMessage.Plan -> {
                    planMessage = message.message
                    return@collect
                }
                is TodayMessage.NotEaten -> resources.getString(R.string.today_msg_not_eaten, message.dishes.joinToString(" & "))
                TodayMessage.NotEatenSuperseded -> resources.getString(R.string.today_msg_not_eaten_superseded)
                TodayMessage.ItemGone -> resources.getString(R.string.item_detail_msg_gone)
                TodayMessage.SaveFailed -> resources.getString(R.string.item_detail_msg_save_failed)
                is TodayMessage.UndoFailed -> resources.getString(message.problem.message)
                TodayMessage.RatingDismissed -> resources.getString(R.string.today_rating_msg_dismissed)
                is TodayMessage.NoteAdded -> resources.getString(R.string.today_note_added, message.name)
                TodayMessage.NoteFailed -> resources.getString(R.string.recipe_note_failed)
                TodayMessage.GroceryFailed -> resources.getString(R.string.grocery_add_failed)
            }
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    ateShort?.let { ate ->
        val slots = slotsText(ate.short, today)
        LaunchedEffect(ate) {
            val done = ate.done.toUndoable(resources, locale)
            viewModel.onUndoable(done.copy(message = resources.getString(R.string.today_msg_ate_short, done.message, slots)))
            ateShort = null
        }
    }
    planMessage?.let { message ->
        val text = messageText(message, today)
        LaunchedEffect(message) {
            // Cleared only once shown: clearing first would leave composition and cancel this effect.
            snackbarHostState.showSnackbar(text, withDismissAction = true)
            planMessage = null
        }
    }
    viewModel.moveRequest?.let { request ->
        MoveDialog(request.targets, today, onDismiss = viewModel::onDismissMove, onMove = viewModel::onMove)
    }
    UndoSnackbarEffect(
        action = viewModel.undoAction,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel::onUndo,
        onDismissed = viewModel::onUndoDismissed,
    )
    GroceryAddSnackbarEffect(
        offer = viewModel.groceryAdd.offer,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel.groceryAdd::onUndo,
        onDismissed = viewModel.groceryAdd::onDismissed,
    )
    // The digest card is in the load gate too: it mustn't land above a list already shown (#161).
    val shownState = if (digest == null) TodayUiState.Loading else state
    val contentReady = shownState != TodayUiState.Loading
    LaunchedEffect(contentReady) {
        if (contentReady) onContentReady()
    }
    TodayScreen(
        state = shownState,
        useSoon = useSoon,
        onOpenUseSoon = onOpenUseSoon,
        leftovers = leftovers,
        onOpenItem = onOpenItem,
        onEat = viewModel::onEat,
        eatBusy = viewModel.busy,
        rating = rating,
        onRate = viewModel::onRate,
        onDismissRating = viewModel::onDismissRating,
        onAddRatingNote = viewModel::onAddRatingNote,
        ratingBusy = viewModel.ratingBusy,
        snackbarHostState = snackbarHostState,
        onFilter = viewModel::onFilter,
        onNutritionFilter = viewModel::onNutritionFilter,
        onToggleExpanded = viewModel::onToggleExpanded,
        onOpenRecipe = onOpenRecipe,
        onNewRecipe = onNewRecipe,
        onOpenHistory = onOpenHistory,
        onOpenStats = onOpenStats,
        onOpenSettings = onOpenSettings,
        onOpenAskSous = onOpenAskSous,
        onCookedIt = onCookedIt,
        onAddToPlan = onAddToPlan,
        onAddMissingToList = viewModel::onAddMissingToList,
        tonight = tonight,
        onCookedMeal = onCookedMeal,
        onStartCookingMeal = onStartCookingMeal,
        onOpenMealRecipe = onOpenMealRecipe,
        onOpenSuggestion = onOpenSuggestion,
        onAskSubstitute = if (aiSubstitutes) onAskSubstitute else null,
        onCookAMeal = onCookAMeal,
        onSuggestNew = if (canSuggestNew) {
            { filter, portions ->
                suggestViewModel.open(SuggestStart(kind = suggestKind(filter), portions = portions))
            }
        } else {
            null
        },
        past = PastMeals(
            today = today,
            missed = missed,
            rolled = rolled,
            busy = viewModel.planBusy,
            onMove = viewModel::onMoveMissed,
            onRemove = viewModel::onRemoveMissed,
            onNotEaten = viewModel::onNotEaten,
        ),
        digest = TodayDigestUi(
            digest = digest ?: TodayDigest.Hidden,
            onAllow = { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) },
            onNotNow = { digestViewModel.onPromptAnswered(granted = false) },
            onOpen = onOpenDigest,
            onDismiss = digestViewModel::onDismissCard,
            onOpenRecipe = onOpenRecipe,
        ),
        modifier = modifier,
    )
}

/**
 * The missed meal cards (#40 AC4) and the leftovers marked eaten (#43 AC4) as of [today]. Cooked it
 * on a missed meal is the Tonight card's Cooked it.
 */
internal data class PastMeals(
    val today: LocalDate,
    val missed: List<MissedMeal> = emptyList(),
    val rolled: List<RolledLeftovers> = emptyList(),
    val busy: Boolean = false,
    val onMove: (Long) -> Unit = {},
    val onRemove: (Long) -> Unit = {},
    val onNotEaten: (RolledLeftovers) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TodayScreen(
    state: TodayUiState,
    /** The Use soon card; null hides it. */
    useSoon: UseSoonSummary?,
    onOpenUseSoon: () -> Unit,
    onFilter: (RecipeTypeFilter) -> Unit,
    onToggleExpanded: (Bucket) -> Unit,
    onOpenRecipe: (Long) -> Unit,
    onNewRecipe: () -> Unit,
    modifier: Modifier = Modifier,
    /** The Leftovers card's rows; empty hides it. */
    leftovers: List<LeftoverLine> = emptyList(),
    onOpenItem: (Long) -> Unit = {},
    /** Eats a portion of the leftover with this id. */
    onEat: (Long) -> Unit = {},
    /** A portion is being eaten: the Eat buttons wait. */
    eatBusy: Boolean = false,
    /** The rating card; null hides it. */
    rating: RatingCard? = null,
    /** Rates the meal with this id: dish id to rating. */
    onRate: (Long, Map<Long, Rating>) -> Unit = { _, _ -> },
    onDismissRating: (Long) -> Unit = {},
    /** The rating card's Add a note: the meal, the recipe and its name, and the note's text. */
    onAddRatingNote: (Long, Long, String, String) -> Unit = { _, _, _, _ -> },
    /** A rating is being saved: the card waits. */
    ratingBusy: Boolean = false,
    /** The top bar's History action (#173). */
    onOpenHistory: () -> Unit = {},
    /** The top bar's Stats action (#48). */
    onOpenStats: () -> Unit = {},
    /** The top bar's Settings action (#54). */
    onOpenSettings: () -> Unit = {},
    /** The Ask Sous button (#353 AC1): a labelled FAB, always shown; the chat says why when AI can't run. */
    onOpenAskSous: () -> Unit = {},
    /** A suggestion's Cooked it: recipe id and the portions it was matched at. */
    onCookedIt: (recipeId: Long, portions: Int, seasoningId: Long?) -> Unit = { _, _, _ -> },
    /** A suggestion's Add to plan: the recipe's id. */
    onAddToPlan: (Long) -> Unit = {},
    /** An Almost suggestion's Add missing to list: the recipe's id. */
    onAddMissingToList: (Long) -> Unit = {},
    /** The Tonight card; null hides it. */
    tonight: TonightCard? = null,
    /** The Tonight card's Cooked it: the planned meal's id. */
    onCookedMeal: (Long) -> Unit = {},
    /** The Tonight card's Start cooking: the planned meal's id. */
    onStartCookingMeal: (Long) -> Unit = {},
    /** The Tonight card's Open recipe for a cooking slot: the recipe's and the planned meal's ids. */
    onOpenMealRecipe: (recipeId: Long, mealId: Long) -> Unit = { id, _ -> onOpenRecipe(id) },
    /** A suggestion card's tap: the recipe's id and the slot it's suggested for. */
    onOpenSuggestion: (recipeId: Long, slot: SlotRef) -> Unit = { id, _ -> onOpenRecipe(id) },
    /**
     * An Almost card's Ask for a substitute: the recipe's id, the slot and the missing line's id;
     * null (AI can't suggest now) hides it (#50 AC1).
     */
    onAskSubstitute: ((recipeId: Long, slot: SlotRef?, lineId: Long) -> Unit)? = null,
    /**
     * What can I make's Suggest something new, with the type switch's filter and the portions shown;
     * null (AI can't suggest now) hides it (#49 AC1).
     */
    onSuggestNew: ((RecipeTypeFilter, Int) -> Unit)? = null,
    /** What can I make's Cook a meal (#394): pick a main and sides to cook now; null hides it. */
    onCookAMeal: (() -> Unit)? = null,
    /** Missed meals and leftovers marked eaten; none by default. */
    past: PastMeals? = null,
    /** The daily digest's prompt or card (#52 AC7), at the top; hidden by default. */
    digest: TodayDigestUi = TodayDigestUi(),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /** What can I make's Nutrition filter changed (#68 AC3). */
    onNutritionFilter: (NutritionFilter) -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    var nutritionSheetOpen by rememberSaveable { mutableStateOf(false) }
    if (nutritionSheetOpen && state is TodayUiState.Loaded) {
        NutritionFilterSheet(
            filter = state.nutrition,
            resultCount = state.shownCount,
            onFilterChange = onNutritionFilter,
            onDismiss = { nutritionSheetOpen = false },
        )
    }
    var removing by remember { mutableStateOf<MissedMeal?>(null) }
    removing?.let { meal ->
        RemoveMissedDialog(meal, onDismiss = { removing = null }) {
            removing = null
            past?.onRemove?.invoke(meal.mealId)
        }
    }
    val missedCard: @Composable (MissedMeal, Modifier) -> Unit = { meal, cardModifier ->
        MissedMealCard(
            meal,
            past?.today ?: meal.slot.date,
            busy = past?.busy == true,
            onCookedIt = { onCookedMeal(meal.mealId) },
            onMove = { past?.onMove?.invoke(meal.mealId) },
            onRemove = { removing = meal },
            modifier = cardModifier,
        )
    }
    val rolledCard: @Composable (Modifier) -> Unit = { cardModifier ->
        if (past != null && past.rolled.isNotEmpty()) {
            RolledLeftoversCard(past.rolled, past.today, past.busy, past.onNotEaten, cardModifier)
        }
    }
    val onOpenTonightRecipe: (Long, Long?) -> Unit = { id, mealId -> if (mealId != null) onOpenMealRecipe(id, mealId) else onOpenRecipe(id) }
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            val askSous = stringResource(R.string.ask_sous_title)
            // The label lives on the clickable node itself so TalkBack and uiautomator see a named button;
            // the visible Text is hidden from semantics so it isn't announced twice.
            ExtendedFloatingActionButton(
                onClick = onOpenAskSous,
                modifier = Modifier.semantics { contentDescription = askSous },
                icon = { Icon(painterResource(R.drawable.ic_chat), contentDescription = null) },
                text = { Text(askSous, modifier = Modifier.clearAndSetSemantics {}) },
            )
        },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_today), modifier = Modifier.semantics { heading() }) },
                actions = {
                    IconButton(onClick = onOpenHistory) {
                        Icon(painterResource(R.drawable.ic_history), contentDescription = stringResource(R.string.history_title))
                    }
                    IconButton(onClick = onOpenStats) {
                        Icon(painterResource(R.drawable.ic_insights), contentDescription = stringResource(R.string.stats_title))
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings_title))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            TodayUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            TodayUiState.NoRecipes -> Column(contentModifier) {
                TodayDigestItem(digest, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
                past?.missed.orEmpty().forEach { missedCard(it, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) }
                if (tonight != null) {
                    TonightCardItem(tonight, onCookedMeal, onStartCookingMeal, onOpenTonightRecipe, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
                }
                if (rating != null) {
                    RatingCard(
                        rating,
                        onRate = { onRate(rating.mealId, it) },
                        onDismiss = { onDismissRating(rating.mealId) },
                        busy = ratingBusy,
                        onAddNote = rating.addNote(onAddRatingNote),
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    )
                }
                if (useSoon != null) {
                    UseSoonCard(useSoon, onOpenUseSoon, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
                }
                if (leftovers.isNotEmpty()) {
                    LeftoversCard(leftovers, onOpenItem, onEat, eatBusy, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
                }
                rolledCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
                NoRecipes(onNewRecipe, Modifier.fillMaxWidth().weight(1f))
            }
            is TodayUiState.Loaded -> LazyColumn(
                modifier = contentModifier,
                // Room under the last card for the Ask Sous button.
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Cards above What can I make: the digest, meals the plan missed, tonight's meal, then the time-sensitive rating.
                if (digest.digest != TodayDigest.Hidden) {
                    item(key = "digest") { TodayDigestItem(digest) }
                }
                past?.missed.orEmpty().forEach { meal ->
                    item(key = "missed-${meal.mealId}") { missedCard(meal, Modifier) }
                }
                if (tonight != null) {
                    item(key = "tonight") { TonightCardItem(tonight, onCookedMeal, onStartCookingMeal, onOpenTonightRecipe) }
                }
                if (rating != null) {
                    item(key = "rating-${rating.mealId}") {
                        RatingCard(
                            rating,
                            onRate = { onRate(rating.mealId, it) },
                            onDismiss = { onDismissRating(rating.mealId) },
                            busy = ratingBusy,
                            onAddNote = rating.addNote(onAddRatingNote),
                        )
                    }
                }
                if (useSoon != null) {
                    item(key = "use-soon") { UseSoonCard(useSoon, onOpenUseSoon) }
                }
                if (leftovers.isNotEmpty()) {
                    item(key = "leftovers") { LeftoversCard(leftovers, onOpenItem, onEat, eatBusy) }
                }
                if (past != null && past.rolled.isNotEmpty()) {
                    item(key = "rolled") { rolledCard(Modifier) }
                }
                whatCanIMake(
                    state, onFilter, { nutritionSheetOpen = true }, onNutritionFilter, onToggleExpanded, onOpenRecipe,
                    onOpenSuggestion, onCookedIt, onAddToPlan, onAddMissingToList, onAskSubstitute, onSuggestNew, onCookAMeal,
                )
            }
        }
    }
}

/** Cook a meal (#394): Compose a meal to cook now, with an eat time. */
@Composable
private fun CookAMealButton(onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = Modifier.testTag(TODAY_COOK_A_MEAL_TAG)) {
        Icon(painterResource(R.drawable.ic_restaurant), contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.today_cook_a_meal), modifier = Modifier.padding(start = 8.dp))
    }
}

internal const val TODAY_COOK_A_MEAL_TAG = "today_cook_a_meal"

/**
 * The "What can I make" header, type switch, Nutrition chip and the three bucket sections, or one
 * line saying the Nutrition filter hides every suggestion.
 */
private fun LazyListScope.whatCanIMake(
    state: TodayUiState.Loaded,
    onFilter: (RecipeTypeFilter) -> Unit,
    onOpenNutrition: () -> Unit,
    onNutritionFilter: (NutritionFilter) -> Unit,
    onToggleExpanded: (Bucket) -> Unit,
    onOpenRecipe: (Long) -> Unit,
    onOpenSuggestion: (Long, SlotRef) -> Unit,
    onCookedIt: (recipeId: Long, portions: Int, seasoningId: Long?) -> Unit,
    onAddToPlan: (Long) -> Unit,
    onAddMissingToList: (Long) -> Unit,
    onAskSubstitute: ((Long, SlotRef?, Long) -> Unit)?,
    onSuggestNew: ((RecipeTypeFilter, Int) -> Unit)?,
    onCookAMeal: (() -> Unit)?,
) {
    item(key = "what-can-i-make") {
        Column(Modifier.padding(top = 8.dp)) {
            Text(
                text = stringResource(R.string.today_what_can_i_make),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = if (state.filter.offPlan) {
                    stringResource(R.string.today_one_batch_each)
                } else {
                    pluralStringResource(R.plurals.today_dinner_for, state.portions, state.portions)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    item(key = "filter") { FilterSwitch(state.filter, onFilter) }
    item(key = "nutrition-filter") {
        NutritionFilterChip(state.nutrition, onClick = onOpenNutrition, modifier = Modifier.testTag(TODAY_NUTRITION_CHIP_TAG))
    }
    // Cook a meal (#394) and Suggest something new, side by side while they fit. Snacks and
    // desserts too (#371): Suggest something new opens as the type shown.
    if (onCookAMeal != null || onSuggestNew != null) {
        item(key = "suggest-new") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onCookAMeal != null) CookAMealButton(onCookAMeal)
                if (onSuggestNew != null) SuggestRecipeButton(onClick = { onSuggestNew(state.filter, state.portions) })
            }
        }
    }
    if (state.hiddenByNutrition) {
        // The sections' own empty text would blame the kitchen, not the filter.
        item(key = "nutrition-empty") { NutritionHidesAll(onClear = { onNutritionFilter(NutritionFilter()) }) }
        return
    }
    state.sections.forEach { section ->
        item(key = "header-${section.bucket}") { SectionHeader(section) }
        if (section.cards.isEmpty()) {
            item(key = "empty-${section.bucket}") {
                Text(
                    text = stringResource(section.bucket.emptyText),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(section.cards, key = { "card-${it.recipeId}" }) { card ->
            RecipeCardItem(
                card,
                onClick = { state.slot?.let { onOpenSuggestion(card.recipeId, it) } ?: onOpenRecipe(card.recipeId) },
                // Cooked at the portions the suggestions are matched at: today's dinner, or a snack's
                // or dessert's batch.
                onCookedIt = { onCookedIt(card.recipeId, card.batchServings ?: state.portions, card.seasoningId) },
                onAddToPlan = { onAddToPlan(card.recipeId) },
                onAddMissingToList = { onAddMissingToList(card.recipeId) },
                onAskSubstitute = card.askLineId?.let { lineId ->
                    onAskSubstitute?.let { ask -> { ask(card.recipeId, state.slot, lineId) } }
                },
            )
        }
        if (section.canExpand) {
            item(key = "more-${section.bucket}") {
                TextButton(onClick = { onToggleExpanded(section.bucket) }) {
                    Text(
                        if (section.expanded) {
                            stringResource(R.string.today_show_fewer)
                        } else {
                            stringResource(R.string.today_show_all, section.total)
                        },
                    )
                }
            }
        }
    }
}

internal const val TODAY_NUTRITION_CHIP_TAG = "today_nutrition_chip"

@Composable
private fun NutritionHidesAll(onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            text = stringResource(R.string.today_nutrition_hides_all),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onClear) { Text(stringResource(R.string.today_nutrition_clear)) }
    }
}

/**
 * Mains · Sides · All · Snacks · Desserts (#368 AC2): one chip each, exactly one selected, in a row
 * that scrolls sideways; the selected chip is scrolled into view, also when restored.
 */
/** The type Suggest something new starts with from What can I make filtered by [filter] (#371). */
internal fun suggestKind(filter: RecipeTypeFilter): IdeaKind? = when (filter) {
    RecipeTypeFilter.SNACKS -> IdeaKind.SNACK
    RecipeTypeFilter.DESSERTS -> IdeaKind.DESSERT
    RecipeTypeFilter.MAINS, RecipeTypeFilter.SIDES -> IdeaKind.MEAL
    // All: the kind last asked for this session, else a meal (#406).
    RecipeTypeFilter.ALL -> null
}

@Composable
private fun FilterSwitch(selected: RecipeTypeFilter, onFilter: (RecipeTypeFilter) -> Unit) {
    val options = RecipeTypeFilter.entries
    val listState = rememberLazyListState()
    LaunchedEffect(selected) {
        val index = options.indexOf(selected)
        val info = listState.layoutInfo
        val shown = info.visibleItemsInfo.firstOrNull { it.index == index }
        val fullyShown = shown != null && shown.offset >= info.viewportStartOffset &&
            shown.offset + shown.size <= info.viewportEndOffset
        if (!fullyShown) listState.animateScrollToItem(index)
    }
    LazyRow(
        state = listState,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().selectableGroup().testTag(TODAY_TYPE_FILTER_TAG),
    ) {
        items(options, key = { it.name }) { filter ->
            FilterChip(
                selected = filter == selected,
                onClick = { onFilter(filter) },
                label = { Text(stringResource(filter.label), maxLines = 1) },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
        }
    }
}

internal const val TODAY_TYPE_FILTER_TAG = "today_type_filter"

@Composable
private fun SectionHeader(section: TodaySection) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(section.bucket.title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        if (section.total > 0) {
            Text(
                text = section.total.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RecipeCardItem(
    card: RecipeCard,
    onClick: () -> Unit,
    onCookedIt: () -> Unit,
    onAddToPlan: () -> Unit,
    onAddMissingToList: () -> Unit,
    /** Ask for a substitute for its first missing line; null hides it. */
    onAskSubstitute: (() -> Unit)? = null,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = if (card.reasons.isEmpty() && card.badges.isEmpty()) 12.dp else 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RecipeThumbnail(card.photoPath)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = card.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // The rub or marinade it was matched with; the card opens the recipe, where it's changed (#29 AC6).
                card.seasoning?.let {
                    Text(
                        text = stringResource(R.string.today_with_seasoning, it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                cardDetails(card)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SubstituteLine(card.substitutes)
                card.caveats.forEach { CaveatLine(it) }
                // Ask for a substitute (#50 AC1) under the text, beside the stacked buttons (#383), so it
                // fills the space they leave rather than making the card taller; nudged left so its icon
                // lines up with the text.
                if (onAskSubstitute != null) {
                    TextButton(
                        onClick = onAskSubstitute,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.offset(x = (-8).dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            stringResource(R.string.recipe_ai_substitute_ask),
                            modifier = Modifier.padding(start = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // Its actions stacked down the right edge (#383), so they take one button's width from the text.
            Column(Modifier.align(Alignment.CenterVertically)) {
                // An Almost recipe's two ways to get cooking (#33 AC1): add missing to the list, or plan it.
                if (card.bucket == Bucket.ALMOST) {
                    IconButton(onClick = onAddMissingToList) {
                        Icon(
                            painterResource(R.drawable.ic_shopping_cart),
                            contentDescription = stringResource(R.string.today_add_missing_card, card.name),
                        )
                    }
                }
                // A snack or dessert is never planned (#368 AC2); it is made, not cooked for a slot.
                if (!card.offPlan) {
                    IconButton(onClick = onAddToPlan) {
                        Icon(
                            painterResource(R.drawable.ic_calendar_month),
                            contentDescription = stringResource(R.string.today_add_to_plan_card, card.name),
                        )
                    }
                }
                IconButton(onClick = onCookedIt) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = stringResource(
                            if (card.offPlan) R.string.today_made_it_card else R.string.today_cooked_it_card,
                            card.name,
                        ),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        // Its nutrition badges (#66 AC6), then why it's suggested (#32 AC1-AC2), across the card's
        // width so a few chips fit on a line or two beside nothing; they wrap rather than cut their text.
        ReasonChips(card.reasons, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), badges = card.badges)
    }
}

/** Total time, then what's missing: "35 min · Missing: lemon, parsley". Null when there's neither. */
@Composable
private fun cardDetails(card: RecipeCard): String? {
    val parts = buildList {
        // A chip already shows a quick or over-time recipe's time.
        if (!card.timeInReasons) card.totalMinutes?.let { add(formatDuration(it)) }
        when (card.bucket) {
            Bucket.READY -> Unit
            Bucket.ALMOST -> add(stringResource(R.string.today_missing, card.missing.joinToString(", ")))
            Bucket.NEEDS_SHOPPING -> add(pluralStringResource(R.plurals.today_to_buy, card.missing.size, card.missing.size))
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** "Use onion instead of shallot", one per substitute, joined; nothing when there are none. */
@Composable
internal fun SubstituteLine(substitutes: List<CardSubstitute>, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    if (substitutes.isEmpty()) return
    Text(
        text = substitutes.map { stringResource(R.string.today_substitute, it.use, it.insteadOf) }.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}

@Composable
internal fun CaveatLine(caveat: CardCaveat) {
    val text = when (caveat) {
        is CardCaveat.Thaw -> stringResource(R.string.today_caveat_thaw, caveat.ingredients.joinToString(", "))
        is CardCaveat.Marinade -> {
            val need = formatDuration(caveat.needHours.toMinutes())
            val left = caveat.leftHours.toMinutes()
            if (left <= 0) {
                stringResource(R.string.today_caveat_marinade_late, need)
            } else {
                stringResource(R.string.today_caveat_marinade, need, formatDuration(left))
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
            painter = painterResource(R.drawable.ic_schedule),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(16.dp),
        )
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
    }
}

@Composable
private fun NoRecipes(onNewRecipe: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_menu_book),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = stringResource(R.string.today_no_recipes_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.today_no_recipes_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onNewRecipe) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.today_add_recipe), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** "45 min", "1 h", "1 h 15 min". */
@Composable
internal fun formatDuration(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0 -> stringResource(R.string.today_minutes, rest)
        rest == 0 -> stringResource(R.string.today_hours, hours)
        else -> stringResource(R.string.today_hours_minutes, hours, rest)
    }
}

private fun Double.toMinutes(): Int = (this * 60).roundToInt()

@get:StringRes
private val RecipeTypeFilter.label: Int
    get() = when (this) {
        RecipeTypeFilter.MAINS -> R.string.today_filter_mains
        RecipeTypeFilter.SIDES -> R.string.today_filter_sides
        RecipeTypeFilter.ALL -> R.string.today_filter_all
        RecipeTypeFilter.SNACKS -> R.string.today_filter_snacks
        RecipeTypeFilter.DESSERTS -> R.string.today_filter_desserts
    }

@get:StringRes
private val Bucket.title: Int
    get() = when (this) {
        Bucket.READY -> R.string.today_section_ready
        Bucket.ALMOST -> R.string.today_section_almost
        Bucket.NEEDS_SHOPPING -> R.string.today_section_needs_shopping
    }

@get:StringRes
private val Bucket.emptyText: Int
    get() = when (this) {
        Bucket.READY -> R.string.today_empty_ready
        Bucket.ALMOST -> R.string.today_empty_almost
        Bucket.NEEDS_SHOPPING -> R.string.today_empty_needs_shopping
    }

private fun previewCard(
    id: Long,
    name: String,
    bucket: Bucket,
    minutes: Int?,
    missing: List<String> = emptyList(),
    caveats: List<CardCaveat> = emptyList(),
    substitutes: List<CardSubstitute> = emptyList(),
    reasons: List<ReasonUi> = emptyList(),
    badges: List<NutritionBadge> = emptyList(),
) = RecipeCard(
    id, name, photoPath = null, totalMinutes = minutes, bucket = bucket, missing = missing, caveats = caveats,
    substitutes = substitutes, reasons = reasons, badges = badges,
)

private val previewState = TodayUiState.Loaded(
    portions = 4,
    filter = RecipeTypeFilter.MAINS,
    sections = listOf(
        TodaySection(
            Bucket.READY,
            listOf(
                previewCard(
                    1, "Garlic chicken thighs", Bucket.READY, 45,
                    caveats = listOf(CardCaveat.Thaw(listOf("chicken thighs"))),
                    reasons = listOf(ReasonUi.UsesSoon("chicken thighs", null), ReasonUi.NotMadeIn(3), ReasonUi.CoversDays(6, 3)),
                    badges = listOf(NutritionBadge.HIGH_PROTEIN, NutritionBadge.CAUTION_SODIUM),
                ),
                previewCard(
                    2, "Teriyaki salmon", Bucket.READY, 30,
                    caveats = listOf(CardCaveat.Marinade(4.0, 2.25)),
                    substitutes = listOf(CardSubstitute("honey", "mirin")),
                ),
            ),
            total = 2,
            expanded = false,
        ),
        TodaySection(
            Bucket.ALMOST,
            listOf(
                previewCard(3, "Lemon risotto with a long name that wraps onto a second line", Bucket.ALMOST, 35, listOf("lemon", "parsley")),
                previewCard(
                    4, "Bean chili", Bucket.ALMOST, 75, listOf("kidney beans"),
                    reasons = listOf(ReasonUi.HighIn(NutritionBadge.HIGH_FIBRE), ReasonUi.RatedUp, ReasonUi.MadeRecently(4)),
                    badges = listOf(NutritionBadge.HIGH_IRON),
                ),
                previewCard(5, "Pad thai", Bucket.ALMOST, null, listOf("rice noodles", "bean sprouts", "lime")),
            ),
            total = 5,
            expanded = false,
        ),
        TodaySection(Bucket.NEEDS_SHOPPING, emptyList(), total = 0, expanded = false),
    ),
)

@PreviewLightDark
@Composable
private fun TodayScreenPreview() {
    SousTheme {
        TodayScreen(
            state = previewState,
            useSoon = UseSoonSummary(UseSoonCount(3, 1), listOf("Spinach", "Chicken thighs", "Chili"), more = 1),
            onOpenUseSoon = {},
            leftovers = listOf(previewLeftover(1, "Chili", "3", 1), previewLeftover(2, "Lentil soup", "1½", 4)),
            rating = previewRatingCard,
            onFilter = {},
            onToggleExpanded = {},
            onOpenRecipe = {},
            onNewRecipe = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun TodayScreenNoRecipesPreview() {
    SousTheme {
        TodayScreen(
            state = TodayUiState.NoRecipes,
            useSoon = UseSoonSummary(UseSoonCount(2, 0), listOf("Cream", "Peas"), more = 0),
            onOpenUseSoon = {},
            leftovers = listOf(previewLeftover(1, "Chili", "3", 1)),
            onFilter = {},
            onToggleExpanded = {},
            onOpenRecipe = {},
            onNewRecipe = {},
        )
    }
}

/** The card's Add a note, adding to its main's recipe; null once that recipe is deleted. */
private fun RatingCard.addNote(onAdd: (Long, Long, String, String) -> Unit): ((String) -> Unit)? =
    noteRecipeId?.let { recipeId -> { text -> onAdd(mealId, recipeId, main.name, text) } }
