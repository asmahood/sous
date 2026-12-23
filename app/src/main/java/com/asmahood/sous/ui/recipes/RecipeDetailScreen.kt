package com.asmahood.sous.ui.recipes

import android.content.ActivityNotFoundException
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import coil3.compose.SubcomposeAsyncImage
import com.asmahood.sous.R
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ui.nutrition.NutritionPanel
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.MatchedDish
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.ui.components.AiWaitHintText
import com.asmahood.sous.ui.components.NoteDialog
import com.asmahood.sous.ui.cook.shortDayText
import com.asmahood.sous.ui.history.usedSubstituteText
import com.asmahood.sous.ui.plan.MealAdded
import com.asmahood.sous.ui.plan.PlanMessage
import com.asmahood.sous.ui.plan.messageText
import com.asmahood.sous.ui.plan.slotsText
import com.asmahood.sous.ui.kitchen.label
import com.asmahood.sous.ui.suggest.ReasonChips
import com.asmahood.sous.ui.suggest.ReasonUi
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * A recipe, read-only (full-screen route): its stock statuses update live. [onEdit] opens the
 * form, [onDuplicated] gets the copy's id to open in place of this screen, and [onGone] leaves once
 * the recipe is deleted or found missing.
 */
@Composable
fun RecipeDetailScreen(
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onDuplicated: (Long) -> Unit,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
    /** Opens History filtered to the recipe [Long]. */
    onOpenHistory: (Long) -> Unit = {},
    /**
     * Cooked it: the Mark as cooked review of recipe [Long] at the chosen portions [Int], starting
     * with the substitutes chosen here off the plan (line id to substitution id, null the original),
     * and cooking the rub or marinade matched with it (its id, null for none) too.
     */
    onCookedIt: (Long, Int, Map<Long, Long?>, Long?) -> Unit = { _, _, _, _ -> },
    /** Start cooking: cook mode for recipe [Long], with the same arguments as [onCookedIt]. */
    onStartCooking: (Long, Int, Map<Long, Long?>, Long?) -> Unit = { _, _, _, _ -> },
    /** Add to plan: the day and slot picker for recipe [Long]. */
    onAddToPlan: (Long) -> Unit = {},
    /** Compose a meal (#34) starting from main [Long]. */
    onComposeMeal: (Long) -> Unit = {},
    /** The recipe form, filled from the [com.asmahood.sous.data.importer.ImportedRecipeStore] token: a rub or marinade idea saved (#51 AC4). */
    onOpenRecipeForm: (String) -> Unit = {},
    /** Opens recipe [Long]: the one this recipe comes with (#388). */
    onOpenRecipe: (Long) -> Unit = {},
    viewModel: RecipeDetailViewModel = hiltViewModel(),
    suggestRubViewModel: SuggestRubViewModel = hiltViewModel(),
    askAiViewModel: AskAiSeasoningViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val canAskAi by askAiViewModel.available.collectAsStateWithLifecycle()
    AskAiSeasoningHost(askAiViewModel, onChoose = viewModel::onChooseSeasoning)
    val canSuggestRub by suggestRubViewModel.available.collectAsStateWithLifecycle()
    SuggestRubHost(suggestRubViewModel, onOpenRecipeForm)
    val aiSheet by viewModel.aiSheet.collectAsStateWithLifecycle()
    val currentOnDuplicated by rememberUpdatedState(onDuplicated)
    val currentOnGone by rememberUpdatedState(onGone)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    // Worded in composition, where slot labels are.
    var planned by remember { mutableStateOf<MealAdded?>(null) }
    var seasoningSet by remember { mutableStateOf<RecipeDetailEvent.SeasoningSet?>(null) }
    // Each delivered once, and not dropped if it arrives while the screen is still animating in.
    LaunchedEffect(state is RecipeDetailUiState.Gone) {
        if (state !is RecipeDetailUiState.Gone) return@LaunchedEffect
        lifecycle.withResumed {}
        currentOnGone()
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is RecipeDetailEvent.Duplicated -> {
                    lifecycle.withResumed {}
                    currentOnDuplicated(event.copyId)
                }
                is RecipeDetailEvent.Failed -> {
                    val message = when (event.action) {
                        RecipeMenuAction.DUPLICATE -> R.string.recipe_msg_duplicate_failed
                        RecipeMenuAction.DELETE -> R.string.recipe_msg_delete_failed
                        RecipeMenuAction.ADD_TO_LIST -> R.string.grocery_add_failed
                        RecipeMenuAction.SUBSTITUTE -> R.string.recipe_substitute_failed
                        RecipeMenuAction.SEASONING -> R.string.recipe_seasoning_failed
                        RecipeMenuAction.NOTE -> R.string.recipe_note_failed
                        RecipeMenuAction.SAVE_TO_LIBRARY -> R.string.recipe_trial_save_failed
                    }
                    launch { snackbarHostState.showSnackbar(resources.getString(message)) }
                }
                is RecipeDetailEvent.Planned -> planned = event.added
                is RecipeDetailEvent.SeasoningSet -> seasoningSet = event
                is RecipeDetailEvent.SubstituteSaved -> launch {
                    snackbarHostState.showSnackbar(resources.getString(R.string.recipe_ai_substitute_saved, event.ingredient))
                }
                RecipeDetailEvent.SavedToLibrary -> launch {
                    snackbarHostState.showSnackbar(resources.getString(R.string.recipe_trial_saved))
                }
            }
        }
    }
    val today = (state as? RecipeDetailUiState.Loaded)?.recipe?.today
    planned?.let { added ->
        if (today == null) return@let
        val text = messageText(PlanMessage.MealAdded(added.dishes, added.slot, added.leftoverSlots), today)
        LaunchedEffect(added) {
            // Cleared only once shown: clearing first would leave composition and cancel this effect.
            snackbarHostState.showSnackbar(text, withDismissAction = true)
            planned = null
        }
    }
    seasoningSet?.let { event ->
        if (today == null) return@let
        val text = seasoningSetText(event, today)
        LaunchedEffect(event) {
            snackbarHostState.showSnackbar(text, withDismissAction = true)
            seasoningSet = null
        }
    }
    GroceryAddSnackbarEffect(
        offer = viewModel.groceryAdd.offer,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel.groceryAdd::onUndo,
        onDismissed = viewModel.groceryAdd::onDismissed,
    )
    RecipeDetailScreen(
        state = state,
        actions = RecipeDetailActions(
            onBack = onBack,
            onEdit = onEdit,
            onDuplicate = viewModel::onDuplicate,
            onDelete = viewModel::onDelete,
            onConfirmDelete = viewModel::onConfirmDelete,
            onDismissDialog = viewModel::onDismissDialog,
            onPortionsChange = viewModel::onPortionsChange,
            onOpenHistory = onOpenHistory,
            onCookedIt = onCookedIt,
            onStartCooking = onStartCooking,
            onAddToPlan = onAddToPlan,
            onComposeMeal = onComposeMeal,
            onAddMissingToList = viewModel::onAddMissingToList,
            onAddLineToList = viewModel::onAddLineToList,
            onSwitchSubstitute = viewModel::onSwitchSubstitute,
            onUseSubstitute = viewModel::onUseSubstitute,
            onAskSubstitute = viewModel::onAskSubstitute,
            onCancelAsk = viewModel::onDismissAiSheet,
            onRetryAsk = viewModel::onRetryAsk,
            onUseSuggestion = viewModel::onUseSuggestion,
            onSaveSuggestion = viewModel::onSaveSuggestion,
            onOpenSeasoningPicker = viewModel::onOpenSeasoningPicker,
            onDismissSeasoningPicker = viewModel::onDismissSeasoningPicker,
            onChooseSeasoning = viewModel::onChooseSeasoning,
            onAskAi = if (canAskAi) askAiViewModel::open else null,
            onAddNote = viewModel::onAddNote,
            onEditNote = viewModel::onEditNote,
            onDeleteNote = viewModel::onDeleteNote,
            onSuggestRub = suggestRubViewModel::open,
            onSaveToLibrary = viewModel::onSaveToLibrary,
            onOpenRecipe = onOpenRecipe,
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
        aiSheet = aiSheet,
        canSuggestRub = canSuggestRub,
    )
}

internal data class RecipeDetailActions(
    val onBack: () -> Unit = {},
    val onEdit: (Long) -> Unit = {},
    val onDuplicate: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    /** Closes the Delete confirmation. */
    val onDismissDialog: () -> Unit = {},
    /** The portions control picked these portions. */
    val onPortionsChange: (Int) -> Unit = {},
    /** "See all in History": History filtered to this recipe. */
    val onOpenHistory: (Long) -> Unit = {},
    /** Cooked it: the review of this recipe at these portions, with these substitutes and this rub or marinade. */
    val onCookedIt: (Long, Int, Map<Long, Long?>, Long?) -> Unit = { _, _, _, _ -> },
    /** Start cooking: cook mode for this recipe, with the same arguments as [onCookedIt]. */
    val onStartCooking: (Long, Int, Map<Long, Long?>, Long?) -> Unit = { _, _, _, _ -> },
    /** Add to plan: the day and slot picker for this recipe. */
    val onAddToPlan: (Long) -> Unit = {},
    /** The overflow's Compose a meal, on a main: Compose a meal starting from this main (#34). */
    val onComposeMeal: (Long) -> Unit = {},
    /** An Almost recipe's Add missing to list. */
    val onAddMissingToList: () -> Unit = {},
    /** A line's add to list: the line's index. */
    val onAddLineToList: (Int) -> Unit = {},
    /** The substitute sheet's choice: the line's id and the substitution's, null for the original. */
    val onSwitchSubstitute: (Long, Long?) -> Unit = { _, _ -> },
    /** A line using the original by choice goes back to a substitute: the line's id. */
    val onUseSubstitute: (Long) -> Unit = {},
    /** A missing line's Ask for a substitute: the line's id (#50 AC1). */
    val onAskSubstitute: (Long) -> Unit = {},
    /** The AI sheet's Cancel or Close, or the sheet dismissed. */
    val onCancelAsk: () -> Unit = {},
    /** The AI sheet's Try again. */
    val onRetryAsk: () -> Unit = {},
    /** A suggestion's Use it this time: its index. */
    val onUseSuggestion: (Int) -> Unit = {},
    /** A suggestion's Save: its index. */
    val onSaveSuggestion: (Int) -> Unit = {},
    /** The seasoning slot's Change. */
    val onOpenSeasoningPicker: () -> Unit = {},
    val onDismissSeasoningPicker: () -> Unit = {},
    /** The picker's choice: a rub or marinade's id, null for None this time. */
    val onChooseSeasoning: (Long?) -> Unit = {},
    /** Ask AI in the seasoning picker (#390); null hides it (no cloud AI set up). */
    val onAskAi: ((AskAiSeasoning) -> Unit)? = null,
    /** A new note's text, and the meal of the cook it's linked to (null for none). */
    val onAddNote: (String, Long?) -> Unit = { _, _ -> },
    /** An edited note: its id and new text. */
    val onEditNote: (Long, String) -> Unit = { _, _ -> },
    /** A note to delete, by id. */
    val onDeleteNote: (Long) -> Unit = {},
    /** Suggest a rub (or marinade) for this recipe (#51 AC1). */
    val onSuggestRub: (RubBase) -> Unit = {},
    /** A trial's Save to library (#388). */
    val onSaveToLibrary: () -> Unit = {},
    /** Opens another recipe by id: the one this recipe comes with (#388). */
    val onOpenRecipe: (Long) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecipeDetailScreen(
    state: RecipeDetailUiState,
    actions: RecipeDetailActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /** The Ask for a substitute sheet, while it's open. */
    aiSheet: AiSubstituteSheet? = null,
    /** AI can suggest rubs and marinades now, so a rubbed or marinated recipe offers it (#51 AC1). */
    canSuggestRub: Boolean = false,
) {
    val loaded = state as? RecipeDetailUiState.Loaded
    aiSheet?.let { AiSubstituteSheetView(it, actions) }
    val scope = rememberCoroutineScope()
    val sourceFailed = stringResource(R.string.recipe_detail_source_failed)
    loaded?.confirmDelete?.let {
        DeleteRecipeDialog(it, onConfirm = actions.onConfirmDelete, onDismiss = actions.onDismissDialog)
    }
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        // The screen's main actions, reachable wherever the recipe is scrolled to: Start cooking
        // above Cooked it, both with the portions, substitutes and rub or marinade chosen here.
        floatingActionButton = {
            if (loaded != null && !loaded.busy) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    // The content overload: the icon-and-text one hides its label from accessibility.
                    ExtendedFloatingActionButton(
                        onClick = { actions.onStartCooking(loaded.recipe.id, loaded.portions, loaded.substitutes, loaded.seasoningId) },
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Icon(painterResource(R.drawable.ic_skillet), contentDescription = null)
                        Text(stringResource(R.string.recipe_action_start_cooking), modifier = Modifier.padding(start = 12.dp))
                    }
                    ExtendedFloatingActionButton(onClick = { actions.onCookedIt(loaded.recipe.id, loaded.portions, loaded.substitutes, loaded.seasoningId) }) {
                        Icon(painterResource(R.drawable.ic_check), contentDescription = null)
                        // A snack or dessert is made, not cooked for a meal (#368).
                        val label = if (RecipeTypes.isOffPlan(loaded.recipe.type)) R.string.recipe_action_made_it else R.string.recipe_action_cooked_it
                        Text(stringResource(label), modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        loaded?.recipe?.name.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    val enabled = loaded != null && !loaded.busy
                    IconButton(onClick = { loaded?.let { actions.onEdit(it.recipe.id) } }, enabled = enabled) {
                        Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.recipe_action_edit))
                    }
                    DetailMenu(
                        enabled = enabled,
                        // Rubs and marinades are planned with a main, not on their own.
                        onAddToPlan = loaded?.recipe
                            ?.takeIf { it.type.plannable }
                            ?.let { recipe -> { actions.onAddToPlan(recipe.id) } },
                        // Only a main starts a composed meal.
                        onComposeMeal = loaded?.recipe
                            ?.takeIf { it.type == RecipeType.MAIN }
                            ?.let { recipe -> { actions.onComposeMeal(recipe.id) } },
                        actions = actions,
                    )
                },
            )
        },
    ) { innerPadding ->
        if (loaded == null) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        val suggestRub: (() -> Unit)? = loaded.recipe.rubBase(loaded.portions)?.takeIf { canSuggestRub }?.let { base ->
            { actions.onSuggestRub(base) }
        }
        loaded.picker?.let { picker ->
            SeasoningPickerSheet(
                picker = picker,
                onChoose = actions.onChooseSeasoning,
                onDismiss = actions.onDismissSeasoningPicker,
                onAskAi = actions.onAskAi,
                onSuggest = suggestRub?.let { suggest ->
                    {
                        actions.onDismissSeasoningPicker()
                        suggest()
                    }
                },
            )
        }
        RecipeDetailContent(
            loaded.recipe,
            loaded.portions,
            actions,
            Modifier.padding(innerPadding),
            whyThis = loaded.whyThis,
            aiSubstitutes = loaded.aiSubstitutes,
            onSuggestRub = suggestRub,
            onSourceFailed = { scope.launch { snackbarHostState.showSnackbar(sourceFailed) } },
        )
    }
}

/**
 * The overflow menu: Compose a meal ([onComposeMeal], on a main), Add to plan ([onAddToPlan], when
 * the recipe can be planned), Duplicate and Delete.
 */
@Composable
private fun DetailMenu(enabled: Boolean, onComposeMeal: (() -> Unit)?, onAddToPlan: (() -> Unit)?, actions: RecipeDetailActions) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.recipe_form_more))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (onComposeMeal != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.compose_meal_entry)) },
                    onClick = {
                        expanded = false
                        onComposeMeal()
                    },
                )
            }
            if (onAddToPlan != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.recipe_action_add_to_plan)) },
                    onClick = {
                        expanded = false
                        onAddToPlan()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.recipe_action_duplicate)) },
                onClick = {
                    expanded = false
                    actions.onDuplicate()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.recipe_action_delete)) },
                onClick = {
                    expanded = false
                    actions.onDelete()
                },
            )
        }
    }
}

/** Confirms deleting a recipe, listing the planned days that will change. */
@Composable
internal fun DeleteRecipeDialog(dialog: ConfirmDelete, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.recipe_delete_title, dialog.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (dialog.plannedDays.isNotEmpty()) {
                    Text(stringResource(R.string.recipe_delete_planned))
                    val locale = LocalConfiguration.current.locales[0]
                    val format = remember(locale) { DateTimeFormatter.ofPattern("EEE d MMM", locale) }
                    Column {
                        dialog.plannedDays.forEach { day ->
                            Text("• ${day.format(format)}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Text(stringResource(R.string.recipe_delete_history))
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.recipe_action_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun RecipeDetailContent(
    recipe: RecipeDetailView,
    portions: Int,
    actions: RecipeDetailActions,
    modifier: Modifier = Modifier,
    whyThis: List<ReasonUi>? = null,
    aiSubstitutes: Boolean = false,
    onSuggestRub: (() -> Unit)? = null,
    onSourceFailed: () -> Unit = {},
) {
    var showAllCooks by rememberSaveable(recipe.id) { mutableStateOf(false) }
    // The note dialog: adding (to the cook of [addingFor] when set), or editing note [editingNote].
    var adding by rememberSaveable(recipe.id) { mutableStateOf(false) }
    var addingFor by rememberSaveable(recipe.id) { mutableStateOf<Long?>(null) }
    var editingNote by rememberSaveable(recipe.id) { mutableStateOf<Long?>(null) }
    val onAdd: (Long?) -> Unit = { mealId ->
        adding = true
        addingFor = mealId
    }
    RecipeNoteDialogs(
        recipe = recipe,
        adding = adding,
        addingFor = addingFor,
        editing = editingNote,
        actions = actions,
        onClose = {
            adding = false
            addingFor = null
            editingNote = null
        },
    )
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The line whose substitute sheet is open.
    var switching by rememberSaveable(recipe.id) { mutableStateOf<Long?>(null) }
    val switchingLine = recipe.lines.firstOrNull { it.lineId == switching }
    switchingLine?.substitute?.let { choices ->
        SubstituteSheet(
            choices = choices,
            onChoose = { substitutionId -> actions.onSwitchSubstitute(switchingLine.lineId, substitutionId) },
            onDismiss = { switching = null },
        )
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        // Room under the last row for the Start cooking and Cooked it buttons.
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 168.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (recipe.trial) item(key = "trial") { TrialCard(onSave = actions.onSaveToLibrary) }
        recipe.photoPath?.let { path -> item(key = "photo") { Photo(path, recipe.name) } }
        item(key = "header") { Header(recipe, onSourceFailed) }
        item(key = "portions") {
            PortionsControl(
                portions = portions,
                servings = recipe.servings,
                household = recipe.householdPortions,
                onPortionsChange = actions.onPortionsChange,
            )
        }
        item(key = "readiness") {
            ReadinessBanner(
                recipe,
                onAddToPlan = { actions.onAddToPlan(recipe.id) }.takeIf { recipe.type.plannable },
                onAddMissingToList = actions.onAddMissingToList,
            )
        }
        whyThis?.let { reasons -> item(key = "whyThis") { WhyThis(reasons) } }
        recipe.seasoning?.let { slot ->
            item(key = "seasoning") {
                SeasoningSlot(slot, onChange = actions.onOpenSeasoningPicker, onSuggest = onSuggestRub, onOpenRecipe = actions.onOpenRecipe)
            }
        }
        if (recipe.lastCooked != null || recipe.notes.isNotEmpty()) {
            item(key = "history") {
                History(
                    recipe,
                    onEditNote = { editingNote = it },
                    onAddNote = { onAdd(null) },
                    onSeeAllNotes = { scope.launch { listState.animateScrollToItem(notesSectionIndex(recipe, whyThis != null)) } },
                )
            }
        }
        // Indexed in the whole list, as a line's add to list expects; the seasoning's lines follow the base's.
        val indexed = recipe.lines.withIndex()
        val (seasoningLines, baseLines) = indexed.partition { it.value.dish == MatchedDish.SEASONING }
        item(key = "ingredients") { SectionTitle(stringResource(R.string.recipe_detail_ingredients)) }
        val lineItem: LazyListScope.(IndexedValue<DetailLine>) -> Unit = { (index, line) ->
            item(key = "line$index") {
                IngredientLine(
                    line,
                    recipe.today,
                    onAddToList = { actions.onAddLineToList(index) },
                    onSwitch = { switching = line.lineId },
                    onUseSubstitute = { actions.onUseSubstitute(line.lineId) },
                    onAskSubstitute = if (aiSubstitutes && line.canAskForSubstitute) {
                        { actions.onAskSubstitute(line.lineId) }
                    } else {
                        null
                    },
                )
            }
        }
        baseLines.forEach { lineItem(it) }
        val seasoningName = recipe.seasoning?.name
        if (seasoningLines.isNotEmpty() && seasoningName != null) {
            item(key = "seasoningIngredients") { SectionTitle(seasoningName) }
            seasoningLines.forEach { lineItem(it) }
        }
        if (recipe.steps.isNotEmpty()) {
            item(key = "steps") { SectionTitle(stringResource(R.string.recipe_detail_steps)) }
            itemsIndexed(recipe.steps, key = { index, _ -> "step$index" }) { index, step -> Step(index + 1, step) }
        }
        recipe.nutrition?.let { nutrition ->
            item(key = "nutrition") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle(stringResource(R.string.recipe_detail_nutrition))
                    NutritionPanel(nutrition)
                }
            }
        }
        // Keep [notesSectionIndex] in step with the items above.
        cookNotes(recipe.notes, onAdd = { onAdd(null) }, onEdit = { editingNote = it })
        cookHistory(
            recipe.cookHistory,
            showAll = showAllCooks,
            onToggleShowAll = { showAllCooks = !showAllCooks },
            onOpenHistory = { actions.onOpenHistory(recipe.id) },
            onAddNote = { mealId -> onAdd(mealId) },
            onEditNote = { editingNote = it },
        )
    }
}

/** The index of the Cook notes section's title in [RecipeDetailContent]'s list, for See all notes. */
internal fun notesSectionIndex(recipe: RecipeDetailView, whyThis: Boolean = false): Int {
    val seasoningLines = recipe.lines.count { it.dish == MatchedDish.SEASONING }
    val baseLines = recipe.lines.size - seasoningLines
    return listOf(
        if (recipe.photoPath != null) 1 else 0,
        3, // header, portions, readiness
        if (whyThis) 1 else 0,
        if (recipe.seasoning != null) 1 else 0,
        if (recipe.lastCooked != null || recipe.notes.isNotEmpty()) 1 else 0,
        1 + baseLines, // the Ingredients title and the base's lines
        if (seasoningLines > 0 && recipe.seasoning?.name != null) 1 + seasoningLines else 0,
        if (recipe.steps.isNotEmpty()) 1 + recipe.steps.size else 0,
        if (recipe.nutrition != null) 1 else 0,
    ).sum()
}

/** The note dialog while adding or editing a note, for the screen's [actions]. */
@Composable
private fun RecipeNoteDialogs(
    recipe: RecipeDetailView,
    adding: Boolean,
    addingFor: Long?,
    editing: Long?,
    actions: RecipeDetailActions,
    onClose: () -> Unit,
) {
    val format = rememberNoteDateFormat()
    if (adding) {
        val cookDate = addingFor?.let { id -> recipe.cookHistory.entries.firstOrNull { it.mealId == id }?.date }
        NoteDialog(
            title = stringResource(R.string.note_add_title),
            subtitle = cookDate?.let { stringResource(R.string.recipe_detail_note_from_cook, it.format(format)) },
            onSave = { text ->
                actions.onAddNote(text, addingFor)
                onClose()
            },
            onDismiss = onClose,
        )
        return
    }
    val note = editing?.let { id -> recipe.notes.firstOrNull { it.id == id } } ?: return
    // Keyed by note, so another note's edit starts from its own text.
    key(note.id) {
        NoteDialog(
            title = stringResource(R.string.note_edit_title),
            subtitle = noteDateText(note, format),
            initial = note.text,
            onSave = { text ->
                actions.onEditNote(note.id, text)
                onClose()
            },
            onDismiss = onClose,
            onDelete = {
                actions.onDeleteNote(note.id)
                onClose()
            },
        )
    }
}

@Composable
internal fun rememberNoteDateFormat(): DateTimeFormatter {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { DateTimeFormatter.ofPattern("EEE d MMM yyyy", locale) }
}

/** "From the Tue 8 Dec 2026 cook", or "Added Wed 9 Dec 2026"; " · edited" once edited. */
@Composable
internal fun noteDateText(note: NoteView, format: DateTimeFormatter): String {
    val date = note.cookedOn?.let { stringResource(R.string.recipe_detail_note_from_cook, it.format(format)) }
        ?: stringResource(R.string.recipe_detail_note_added, note.addedOn.format(format))
    return if (note.edited) stringResource(R.string.recipe_detail_note_edited, date) else date
}

/**
 * The Cook notes section (#45 AC3, AC4): Add note, then every note newest first, each opening its
 * edit; "No notes yet" when there are none.
 */
private fun LazyListScope.cookNotes(notes: List<NoteView>, onAdd: () -> Unit, onEdit: (Long) -> Unit) {
    item(key = "cookNotes") {
        SectionTitle(stringResource(R.string.recipe_detail_notes)) {
            TextButton(onClick = onAdd) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.note_add), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    if (notes.isEmpty()) {
        item(key = "noNotes") {
            Text(
                stringResource(R.string.recipe_detail_no_notes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    items(notes, key = { "note${it.id}" }) { note -> NoteRow(note, onClick = { onEdit(note.id) }) }
}

/** A note's text and its date line; tapping it opens its edit. */
@Composable
private fun NoteRow(note: NoteView, onClick: () -> Unit, modifier: Modifier = Modifier, textStyle: TextStyle = MaterialTheme.typography.bodyMedium) {
    val format = rememberNoteDateFormat()
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = stringResource(R.string.note_edit_title), onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        Text(note.text, style = textStyle)
        Text(
            noteDateText(note, format),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** How many cooks the history shows before Show all. */
internal const val COOKS_SHOWN = 5

/**
 * The cook history section (#46 AC1): how many times, then each cook newest first, the first
 * [COOKS_SHOWN] unless [showAll]; "Not cooked yet" when there are none. Ends with "See all in
 * History", which opens History filtered to the recipe (#173).
 */
private fun LazyListScope.cookHistory(
    history: CookHistoryView,
    showAll: Boolean,
    onToggleShowAll: () -> Unit,
    onOpenHistory: () -> Unit,
    onAddNote: (Long) -> Unit,
    onEditNote: (Long) -> Unit,
) {
    item(key = "cookHistory") { SectionTitle(stringResource(R.string.recipe_detail_cook_history)) }
    if (history.entries.isEmpty()) {
        item(key = "notCooked") {
            Text(
                stringResource(R.string.recipe_detail_not_cooked),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    item(key = "timesCooked") {
        Text(
            pluralStringResource(R.plurals.recipe_detail_times_cooked, history.timesCooked, history.timesCooked),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (history.pairings.isNotEmpty()) {
        item(key = "pairedWith") {
            Text(
                stringResource(R.string.recipe_detail_paired_with),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 4.dp).semantics { heading() },
            )
        }
        // By position: a deleted base and a live one can share a name.
        itemsIndexed(history.pairings, key = { index, _ -> "pairing$index" }) { _, pairing -> PairingRow(pairing) }
        item(key = "cooksHeading") {
            Text(
                stringResource(R.string.recipe_detail_cooks),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 4.dp).semantics { heading() },
            )
        }
    }
    val shown = if (showAll) history.entries else history.entries.take(COOKS_SHOWN)
    items(shown, key = { "cook${it.mealId}" }) { entry ->
        CookEntry(entry, onAddNote = { onAddNote(entry.mealId) }, onEditNote = onEditNote)
    }
    item(key = "cookHistoryActions") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (history.entries.size > COOKS_SHOWN) {
                TextButton(onClick = onToggleShowAll) {
                    Text(
                        if (showAll) {
                            stringResource(R.string.recipe_detail_show_fewer_cooks)
                        } else {
                            stringResource(R.string.recipe_detail_show_all_cooks, history.entries.size)
                        },
                    )
                }
            }
            TextButton(onClick = onOpenHistory) { Text(stringResource(R.string.recipe_detail_see_all_in_history)) }
        }
    }
}

/** A base a rub or marinade was paired with: "Roast chicken · 3 times", its latest pairing rating at the end. */
@Composable
private fun PairingRow(pairing: PairingView) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            listOf(
                pairing.baseName,
                pluralStringResource(R.plurals.recipe_detail_times_paired, pairing.timesPaired, pairing.timesPaired),
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        pairing.rating?.let { rating ->
            Text(
                stringResource(rating.label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * One cook: when and for how many, its rating at the end, and what it was paired with underneath,
 * then its notes (#45 AC2), each opening its edit, and Add note for a note linked to it.
 */
@Composable
private fun CookEntry(entry: CookEntryView, onAddNote: () -> Unit, onEditNote: (Long) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { DateTimeFormatter.ofPattern("EEE d MMM yyyy", locale) }
    val date = entry.date.format(format)
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            val mealType = entry.mealType?.let { stringResource(it.label) }
            val portions = pluralStringResource(R.plurals.recipe_detail_cook_portions, entry.portions, entry.portions)
            Text(listOfNotNull(date, mealType, portions).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            if (entry.pairedWith.isNotEmpty()) {
                Text(
                    stringResource(R.string.recipe_detail_cook_paired, entry.pairedWith.joinToString(", ")),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            entry.substitutions.forEach { used ->
                Text(usedSubstituteText(used), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            entry.notes.forEach { note ->
                NoteRow(
                    note.copy(cookedOn = null),
                    onClick = { onEditNote(note.id) },
                    modifier = Modifier.padding(top = 4.dp),
                    textStyle = MaterialTheme.typography.bodySmall,
                )
            }
            val addLabel = stringResource(R.string.recipe_detail_add_cook_note, date)
            TextButton(
                onClick = onAddNote,
                contentPadding = PaddingValues(horizontal = 0.dp),
                modifier = Modifier.semantics { contentDescription = addLabel },
            ) {
                Text(stringResource(R.string.note_add), style = MaterialTheme.typography.labelMedium)
            }
        }
        entry.rating?.let { rating ->
            Text(
                stringResource(rating.label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private val MealType.label: Int
    get() = when (this) {
        MealType.LUNCH -> R.string.meal_type_lunch
        MealType.DINNER -> R.string.meal_type_dinner
    }

@Composable
private fun Photo(path: String, name: String) {
    val shape = RoundedCornerShape(12.dp)
    SubcomposeAsyncImage(
        model = File(path),
        contentDescription = stringResource(R.string.recipe_detail_photo, name),
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape),
        loading = { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {} },
        // The file is gone (a restore brings recipes back without photos): show nothing in its place.
        error = { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {} },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(recipe: RecipeDetailView, onSourceFailed: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(recipe.name, style = MaterialTheme.typography.headlineSmall)
        val facts = listOfNotNull(
            stringResource(recipe.type.label),
            stringResource(R.string.recipe_detail_serves, recipe.servings),
            recipe.prepMinutes?.let { stringResource(R.string.recipe_detail_prep, it) },
            recipe.cookMinutes?.let { stringResource(R.string.recipe_detail_cook, it) },
        )
        Text(
            facts.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        recipe.mainProtein?.let {
            Text(stringResource(R.string.recipe_detail_main_protein, stringResource(proteinLabel(it))), style = MaterialTheme.typography.bodyMedium)
        }
        if (recipe.suits.isNotEmpty()) {
            val names = recipe.suits.map { stringResource(proteinLabel(it)) }.joinToString(", ")
            Text(stringResource(R.string.recipe_detail_suits, names), style = MaterialTheme.typography.bodyMedium)
        }
        val chips = recipe.cuisines + recipe.tags
        if (chips.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chips.forEach { name -> LabelChip(name) }
            }
        }
        recipe.sourceUrl?.let { url ->
            RecipeFormViewModel.hostOf(url)?.let { host -> SourceRow(url, host, onSourceFailed) }
        }
    }
}

/**
 * "From <host>" for an imported recipe (#16 AC5): a tap opens [url], the original page, in the
 * browser; Sous fetches nothing itself. [onFailed] when no app can open it.
 */
@Composable
private fun SourceRow(url: String, host: String, onFailed: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.recipe_detail_source_open)) {
                try {
                    uriHandler.openUri(url)
                } catch (e: IllegalArgumentException) {
                    onFailed()
                } catch (e: ActivityNotFoundException) {
                    onFailed()
                }
            },
    ) {
        Text(
            stringResource(R.string.recipe_detail_source, host),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Icon(
            painterResource(R.drawable.ic_open_in_new),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** A cuisine or tag: chip-shaped, but only a label, so it isn't dimmed like a disabled chip. */
@Composable
private fun LabelChip(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = Color.Transparent,
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

/**
 * The portions to show the recipe at (#13 AC1): a stepper, and quick picks for the recipe's own
 * yield, the household default and twice the yield. A pick that would repeat an earlier one's
 * number is left out, so only one is ever selected. Plain values in and a callback out, so a
 * chosen rub or marinade (#13 AC6) can later scale from the same portions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PortionsControl(portions: Int, servings: Int, household: Int, onPortionsChange: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.recipe_portions_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onPortionsChange(portions - 1) }, enabled = portions > 1) {
                Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.recipe_portions_fewer))
            }
            val spoken = pluralStringResource(R.plurals.recipe_portions_value, portions, portions)
            Text(
                portions.toString(),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 40.dp).semantics {
                    contentDescription = spoken
                    liveRegion = LiveRegionMode.Polite
                },
            )
            IconButton(
                onClick = { onPortionsChange(portions + 1) },
                enabled = portions < RecipeDetailViewModel.MAX_PORTIONS,
            ) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.recipe_portions_more))
            }
        }
        val picks = listOf(
            R.string.recipe_portions_recipe to servings,
            R.string.recipe_portions_household to household,
            R.string.recipe_portions_double to (servings * 2).coerceAtMost(RecipeDetailViewModel.MAX_PORTIONS),
        ).distinctBy { it.second }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            picks.forEach { (label, value) ->
                FilterChip(
                    selected = portions == value,
                    onClick = { onPortionsChange(value) },
                    label = { Text(stringResource(label, value)) },
                )
            }
        }
        if (portions != servings) {
            Text(
                pluralStringResource(R.plurals.recipe_portions_scaled_from, servings, servings),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Rubs and marinades are planned with a main, not on their own. */
private val RecipeType.plannable: Boolean get() = RecipeTypes.isPlannable(this)

/**
 * How the recipe stands. An Almost recipe offers its two ways to get cooking (#33 AC1): Add to plan
 * ([onAddToPlan], when it can be planned on its own) and Add missing to list.
 */
@Composable
private fun ReadinessBanner(recipe: RecipeDetailView, onAddToPlan: (() -> Unit)?, onAddMissingToList: () -> Unit) {
    val extended = MaterialTheme.extendedColors
    val (container, content) = when (recipe.bucket) {
        Bucket.READY -> extended.ready.colorContainer to extended.ready.onColorContainer
        Bucket.ALMOST -> extended.warning.colorContainer to extended.warning.onColorContainer
        Bucket.NEEDS_SHOPPING -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(if (recipe.bucket == Bucket.READY) R.drawable.ic_check else R.drawable.ic_shopping_cart),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(bucketText(recipe.bucket, recipe.missingCount), style = MaterialTheme.typography.titleMedium)
            }
            recipe.caveats.forEach { caveat ->
                Text(caveatText(caveat), style = MaterialTheme.typography.bodyMedium)
            }
            if (recipe.bucket == Bucket.ALMOST) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    onAddToPlan?.let {
                        OutlinedButton(onClick = it, colors = ButtonDefaults.outlinedButtonColors(contentColor = content)) {
                            Text(stringResource(R.string.recipe_action_add_to_plan))
                        }
                    }
                    Button(
                        onClick = onAddMissingToList,
                        colors = ButtonDefaults.buttonColors(containerColor = content, contentColor = container),
                    ) {
                        Text(stringResource(R.string.recipe_action_add_missing))
                    }
                }
            }
        }
    }
}

@Composable
internal fun bucketText(bucket: Bucket, missing: Int): String = when (bucket) {
    Bucket.READY -> stringResource(R.string.recipe_detail_ready)
    Bucket.ALMOST -> pluralStringResource(R.plurals.recipe_detail_almost, missing, missing)
    Bucket.NEEDS_SHOPPING -> pluralStringResource(R.plurals.recipe_detail_needs_shopping, missing, missing)
}

@Composable
internal fun caveatText(caveat: CaveatView): String = when (caveat) {
    is CaveatView.Thaw -> stringResource(R.string.recipe_detail_thaw, caveat.names.joinToString(", "))
    is CaveatView.MarinadeWontFit -> {
        val minutesLeft = (caveat.hoursLeft * MINUTES_PER_HOUR).roundToInt()
        when {
            minutesLeft <= 0 -> stringResource(R.string.recipe_detail_marinade_too_late)
            minutesLeft < MINUTES_PER_HOUR -> stringResource(R.string.recipe_detail_marinade_minutes, hours(caveat.minHours), minutesLeft)
            else -> stringResource(R.string.recipe_detail_marinade, hours(caveat.minHours), hours(caveat.hoursLeft))
        }
    }
}

private const val MINUTES_PER_HOUR = 60

/**
 * An AI seasoning tried on a meal and not kept yet (#388): it isn't in the library, and Save to
 * library keeps it.
 */
@Composable
private fun TrialCard(onSave: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.recipe_trial_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSave) { Text(stringResource(R.string.recipe_trial_save)) }
        }
    }
}

/**
 * The seasoning slot (#14 AC3, #364 AC2): "Rub: Smoky paprika", "Glaze: None this time" and so on
 * ([words]) with Change,
 * then what the recipe comes with (#388), the made-ahead batch standing in for its ingredients
 * (#14 AC6) and, for a marinated dish, how long to marinate it (#15 AC2) or that its time isn't set.
 */
@Composable
private fun SeasoningSlot(
    slot: SeasoningSlotView,
    onChange: () -> Unit,
    onSuggest: (() -> Unit)? = null,
    onOpenRecipe: (Long) -> Unit = {},
) {
    val words = slot.kind.words
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(words.title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        seasoningSlotName(slot.kind, slot.name, slot.noneChosen),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                val changeLabel = stringResource(words.change)
                TextButton(onClick = onChange, modifier = Modifier.semantics { contentDescription = changeLabel }) {
                    Text(seasoningSlotAction(slot.name, slot.noneChosen))
                }
            }
            slot.comesWith?.let { comesWith ->
                Text(
                    stringResource(R.string.recipe_seasoning_comes_with, comesWith.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable(role = Role.Button) { onOpenRecipe(comesWith.id) }
                        .padding(vertical = 4.dp),
                )
            }
            slot.madeAhead?.let { level ->
                Text(
                    stringResource(R.string.recipe_seasoning_made_ahead, stringResource(level.label)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            slot.marinate?.let { marinate ->
                Text(
                    if (marinate.maxHours == null) {
                        stringResource(R.string.recipe_seasoning_marinate_min, hours(marinate.minHours))
                    } else {
                        stringResource(R.string.recipe_seasoning_marinate_min_max, hours(marinate.minHours), hours(marinate.maxHours))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (slot.marinateNotSet) {
                Text(
                    stringResource(R.string.recipe_seasoning_marinate_not_set),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onSuggest != null) {
                TextButton(onClick = onSuggest, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(
                        stringResource((SeasoningKind.of(slot.kind) ?: SeasoningKind.RUB).suggestWords.entry),
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

/**
 * For a seasoned recipe (a main's rub or marinade, a side's seasoning, glaze or dressing, #367):
 * what Suggest asks for, at [portions]; null when it has none.
 */
internal fun RecipeDetailView.rubBase(portions: Int): RubBase? {
    val kind = seasoning?.kind?.let { SeasoningKind.of(it) } ?: return null
    return RubBase(kind = kind, protein = mainProtein, cuisine = cuisines.firstOrNull(), portions = portions)
}

/** What changing a planned meal's seasoning did: the leftovers it cleared, or that it's too late to marinate. */
@Composable
private fun seasoningSetText(event: RecipeDetailEvent.SeasoningSet, today: LocalDate): String = listOfNotNull(
    event.tooLateHours?.let { stringResource(R.string.recipe_seasoning_too_late, hours(it)) },
    event.clearedSlots.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.recipe_seasoning_cleared, slotsText(it, today)) },
).joinToString(" ")

/** Hours to at most one decimal: "4", "2.5". */
private fun hours(value: Double): String =
    BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

/**
 * Last cooked, then the latest note at the top (#45 AC3): tapping it opens its edit, "See all N
 * notes" scrolls to the Cook notes section, and Add note starts one.
 */
@Composable
private fun History(recipe: RecipeDetailView, onEditNote: (Long) -> Unit, onAddNote: () -> Unit, onSeeAllNotes: () -> Unit) {
    val format = rememberNoteDateFormat()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        recipe.lastCooked?.let { last ->
            val date = last.date.format(format)
            // A snack or dessert is made, not cooked (#368).
            val made = RecipeTypes.isOffPlan(recipe.type)
            Text(
                when {
                    last.rating == null && made -> stringResource(R.string.recipe_detail_last_made, date)
                    last.rating == null -> stringResource(R.string.recipe_detail_last_cooked, date)
                    made -> stringResource(R.string.recipe_detail_last_made_rated, date, stringResource(last.rating.label))
                    else -> stringResource(R.string.recipe_detail_last_cooked_rated, date, stringResource(last.rating.label))
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        recipe.notes.firstOrNull()?.let { latest ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 4.dp)) {
                    Text(
                        stringResource(R.string.recipe_detail_latest_note),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() },
                    )
                    NoteRow(latest, onClick = { onEditNote(latest.id) }, modifier = Modifier.padding(top = 4.dp, end = 8.dp))
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        if (recipe.notes.size > 1) {
                            TextButton(onClick = onSeeAllNotes) {
                                Text(pluralStringResource(R.plurals.recipe_detail_see_all_notes, recipe.notes.size, recipe.notes.size))
                            }
                        }
                        TextButton(onClick = onAddNote) { Text(stringResource(R.string.note_add)) }
                    }
                }
            }
        }
    }
}

private val Rating.label: Int
    get() = when (this) {
        Rating.UP -> R.string.rating_up
        Rating.MEH -> R.string.rating_meh
        Rating.DOWN -> R.string.rating_down
    }

/** Why the recipe is suggested (#32 AC3): every reason as a chip, or that nothing stands out. */
@Composable
private fun WhyThis(reasons: List<ReasonUi>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.recipe_why_this))
        if (reasons.isEmpty()) {
            Text(
                stringResource(R.string.recipe_why_this_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            ReasonChips(reasons)
        }
    }
}

@Composable
private fun SectionTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
    Column {
        if (trailing == null) {
            Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        } else {
            // The action sits on the title's row, above the full-width divider.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                trailing()
            }
        }
        HorizontalDivider(Modifier.padding(top = if (trailing == null) 8.dp else 0.dp))
    }
}

@Composable
private fun IngredientLine(
    line: DetailLine,
    today: LocalDate,
    onAddToList: () -> Unit,
    onSwitch: () -> Unit = {},
    onUseSubstitute: () -> Unit = {},
    onAskSubstitute: (() -> Unit)? = null,
) {
    Row(verticalAlignment = Alignment.Top) {
        IngredientLineText(line, today, Modifier.weight(1f), onSwitch, onUseSubstitute, onAskSubstitute)
        IconButton(onClick = onAddToList) {
            Icon(
                painterResource(R.drawable.ic_playlist_add),
                contentDescription = stringResource(R.string.recipe_line_add_to_list, line.ingredientName),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun IngredientLineText(
    line: DetailLine,
    today: LocalDate,
    modifier: Modifier,
    onSwitch: () -> Unit = {},
    onUseSubstitute: () -> Unit = {},
    onAskSubstitute: (() -> Unit)? = null,
) {
    val (statusText, tone) = statusOf(line.status)
    val color = if (line.optional) MaterialTheme.colorScheme.onSurfaceVariant else tone.color()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(line.text, style = MaterialTheme.typography.bodyLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(if (tone == Tone.Good) R.drawable.ic_check else R.drawable.ic_error),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            val label = if (line.optional) stringResource(R.string.recipe_status_optional, statusText) else statusText
            Text(label, style = MaterialTheme.typography.labelLarge, color = color, modifier = Modifier.weight(1f, fill = false))
            if (line.substitute != null && !line.substitute.originalChosen) {
                TextButton(onClick = onSwitch, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(stringResource(R.string.recipe_substitute_switch))
                }
            }
        }
        (line.status as? LineStatusView.Substitute)?.option?.note?.let { note ->
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (line.substitute?.originalChosen == true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.recipe_substitute_available, line.substitute.options.first().names),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                TextButton(onClick = onUseSubstitute, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(stringResource(R.string.recipe_substitute_use))
                }
            }
        }
        if (onAskSubstitute != null) {
            TextButton(onClick = onAskSubstitute, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.recipe_ai_substitute_ask), modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (line.needsThaw) {
            Text(stringResource(R.string.recipe_status_thaw), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        line.reserved.forEach { reserved ->
            Text(
                stringResource(R.string.recipe_status_reserved, reserved.amount, shortDayText(reserved.date, today)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private enum class Tone { Good, Warning, Bad }

@Composable
private fun Tone.color(): Color = when (this) {
    Tone.Good -> MaterialTheme.extendedColors.ready.color
    Tone.Warning -> MaterialTheme.extendedColors.warning.color
    Tone.Bad -> MaterialTheme.colorScheme.error
}

@Composable
private fun statusOf(status: LineStatusView): Pair<String, Tone> = when (status) {
    LineStatusView.InStock -> stringResource(R.string.recipe_status_in_stock) to Tone.Good
    is LineStatusView.SlightlyShort -> stringResource(R.string.recipe_status_slightly_short, status.have, status.need) to Tone.Warning
    is LineStatusView.Short -> stringResource(R.string.recipe_status_short, status.have, status.need) to Tone.Bad
    LineStatusView.Missing -> stringResource(R.string.recipe_status_missing) to Tone.Bad
    is LineStatusView.Staple -> {
        val level = stringResource(
            when (status.level) {
                Level.FULL -> R.string.level_full
                Level.LOW -> R.string.level_low
                Level.OUT -> R.string.level_out
            },
        )
        val tone = when (status.level) {
            Level.FULL -> Tone.Good
            Level.LOW -> Tone.Warning
            Level.OUT -> Tone.Bad
        }
        stringResource(R.string.recipe_status_staple, level) to tone
    }
    LineStatusView.AlwaysOnHand -> stringResource(R.string.recipe_status_always_on_hand) to Tone.Good
    is LineStatusView.Present ->
        stringResource(if (status.toTaste) R.string.recipe_status_in_stock else R.string.recipe_status_have_some) to Tone.Good
    is LineStatusView.Substitute -> substituteText(status.option) to Tone.Good
    is LineStatusView.MadeAhead -> {
        val tone = when (status.level) {
            Level.FULL -> Tone.Good
            Level.LOW -> Tone.Warning
            Level.OUT -> Tone.Bad
        }
        stringResource(R.string.recipe_status_made_ahead, stringResource(status.level.label)) to tone
    }
}

/** "Use onion instead · 1 onion", or without the amounts when the line has none. */
@Composable
private fun substituteText(option: SubstituteOptionView): String {
    val use = stringResource(R.string.recipe_status_substitute, option.names)
    return option.amounts?.let { "$use · $it" } ?: use
}

/**
 * The substitute sheet (#30 AC3): the substitutes in stock and the original, the one in use
 * selected. Choosing one applies it and closes the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubstituteSheet(choices: SubstituteChoices, onChoose: (Long?) -> Unit, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val choose: (Long?) -> Unit = { id ->
        onChoose(id)
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp)
                .selectableGroup(),
        ) {
            Text(
                stringResource(R.string.recipe_substitute_sheet_title, choices.original),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            choices.options.forEach { option ->
                SubstituteRow(
                    selected = choices.selected == option.substitutionId,
                    title = stringResource(R.string.recipe_status_substitute, option.names),
                    details = listOfNotNull(option.amounts, option.note),
                    onClick = { choose(option.substitutionId) },
                )
            }
            SubstituteRow(
                selected = choices.selected == null,
                title = stringResource(R.string.recipe_substitute_original, choices.original),
                details = listOf(statusOf(choices.originalStatus).first),
                onClick = { choose(null) },
            )
        }
    }
}

/**
 * The Ask for a substitute sheet (#50 AC1-AC4): the request running with Cancel, then up to 3
 * suggestions from what's in stock, each to use this time or save; or none, or what went wrong.
 * Dismissing it cancels a running request.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiSubstituteSheetView(sheet: AiSubstituteSheet, actions: RecipeDetailActions) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = actions.onCancelAsk, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.recipe_ai_substitute_title, sheet.missing),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            when (sheet) {
                is AiSubstituteSheet.Asking -> {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                sheet.model?.let { stringResource(R.string.recipe_ai_substitute_asking, it) }
                                    ?: stringResource(R.string.recipe_ai_substitute_asking_ai),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            AiWaitHintText(sheet.hint)
                        }
                    }
                    SheetButtons { TextButton(onClick = actions.onCancelAsk) { Text(stringResource(R.string.action_cancel)) } }
                }
                is AiSubstituteSheet.Suggestions -> {
                    sheet.suggestions.forEachIndexed { index, suggestion ->
                        if (index > 0) HorizontalDivider()
                        AiSuggestionRow(
                            suggestion,
                            onUse = { actions.onUseSuggestion(index) },
                            onSave = { actions.onSaveSuggestion(index) },
                        )
                    }
                    Text(
                        stringResource(R.string.recipe_ai_substitute_disclaimer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                is AiSubstituteSheet.NoneInStock -> {
                    Text(stringResource(R.string.recipe_ai_substitute_none, sheet.missing), style = MaterialTheme.typography.bodyLarge)
                    SheetButtons { TextButton(onClick = actions.onCancelAsk) { Text(stringResource(R.string.recipe_ai_substitute_close)) } }
                }
                is AiSubstituteSheet.Failed -> {
                    Text(stringResource(R.string.recipe_ai_substitute_failed), style = MaterialTheme.typography.bodyLarge)
                    SheetButtons {
                        TextButton(onClick = actions.onCancelAsk) { Text(stringResource(R.string.recipe_ai_substitute_close)) }
                        TextButton(onClick = actions.onRetryAsk) { Text(stringResource(R.string.recipe_ai_substitute_try_again)) }
                    }
                }
                is AiSubstituteSheet.Unavailable -> {
                    Text(
                        stringResource(sheet.reason ?: R.string.recipe_ai_substitute_unavailable),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    SheetButtons { TextButton(onClick = actions.onCancelAsk) { Text(stringResource(R.string.recipe_ai_substitute_close)) } }
                }
            }
        }
    }
}

@Composable
private fun SheetButtons(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { content() }
}

@Composable
private fun AiSuggestionRow(suggestion: AiSuggestionView, onUse: () -> Unit, onSave: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(suggestion.amounts, style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.recipe_ai_substitute_for, suggestion.original),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        suggestion.note?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton(onClick = onSave) { Text(stringResource(R.string.recipe_ai_substitute_save)) }
            FilledTonalButton(onClick = onUse) { Text(stringResource(R.string.recipe_ai_substitute_use)) }
        }
    }
}

@Composable
private fun SubstituteRow(selected: Boolean, title: String, details: List<String>, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            details.forEach {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Step(number: Int, text: String) {
    Row {
        Text(
            "$number.",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(28.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

// ---- Preview -----------------------------------------------------------------------------------

private val previewDay = LocalDate.of(2026, 12, 7)

internal val previewRecipe = RecipeDetailView(
    id = 1,
    name = "Garlic chicken",
    type = RecipeType.MAIN,
    servings = 4,
    portions = 4,
    householdPortions = 2,
    prepMinutes = 15,
    cookMinutes = 30,
    photoPath = null,
    mainProtein = Protein.CHICKEN,
    suits = emptyList(),
    cuisines = listOf("Italian"),
    tags = listOf("weeknight"),
    bucket = Bucket.ALMOST,
    missingCount = 1,
    caveats = listOf(CaveatView.Thaw(listOf("Chicken thighs"))),
    lastCooked = LastCooked(previewDay.minusDays(9), Rating.UP),
    cookHistory = CookHistoryView(
        timesCooked = 3,
        entries = listOf(
            CookEntryView(
                3, previewDay.minusDays(9), MealType.DINNER, 4, Rating.UP, listOf("Rice"),
                notes = listOf(NoteView(2, "Less salt next time.", previewDay.minusDays(8), cookedOn = previewDay.minusDays(9))),
            ),
            CookEntryView(2, previewDay.minusDays(30), MealType.LUNCH, 2, null, emptyList()),
            CookEntryView(1, previewDay.minusDays(60), MealType.DINNER, 4, Rating.MEH, emptyList()),
        ),
    ),
    notes = listOf(
        NoteView(2, "Less salt next time.", previewDay.minusDays(8), cookedOn = previewDay.minusDays(9)),
        NoteView(1, "Thighs work better than breasts.", previewDay.minusDays(40), edited = true),
    ),
    lines = listOf(
        DetailLine(1, "800 g chicken thighs, diced", "Chicken thigh", LineStatusView.Short("300 g", "800 g"), false, true, emptyList()),
        DetailLine(2, "4 cloves garlic, minced", "Garlic", LineStatusView.InStock, false, false, listOf(ReservedView("2 cloves", previewDay.plusDays(3), MealType.DINNER))),
        DetailLine(3, "salt to taste", "Salt", LineStatusView.Staple(Level.LOW), false, false, emptyList()),
        DetailLine(4, "1 bunch parsley (optional)", "Parsley", LineStatusView.Missing, true, false, emptyList()),
    ),
    steps = listOf("Brown the chicken.", "Add the garlic and cook through."),
    today = previewDay,
)

@PreviewLightDark
@Composable
private fun RecipeDetailScreenPreview() {
    SousTheme {
        RecipeDetailScreen(state = RecipeDetailUiState.Loaded(previewRecipe), actions = RecipeDetailActions())
    }
}
