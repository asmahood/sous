package com.asmahood.sous.ui.digest

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.notifications.digest.MarinadeStart
import com.asmahood.sous.notifications.digest.MealDay
import com.asmahood.sous.notifications.digest.dishesText
import com.asmahood.sous.notifications.digest.timeText
import com.asmahood.sous.notifications.digest.weekdayText
import com.asmahood.sous.ui.components.Badge
import com.asmahood.sous.ui.components.UndoSnackbarEffect
import com.asmahood.sous.ui.ingredient.locationLabel
import com.asmahood.sous.ui.kitchen.MadeAheadBadge
import com.asmahood.sous.ui.kitchen.UseByDatePickerDialog
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.kitchen.UseByLine
import com.asmahood.sous.ui.kitchen.thawedNote
import com.asmahood.sous.ui.kitchen.toUndoable
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * The digest screen the notification and the Today digest card open (#52 AC6): tonight's dinner,
 * what to use soon, what to thaw for tomorrow and marinades to start, as the kitchen is now, with
 * quick actions. [onOpenRecipe] opens tonight's recipe (with the planned meal's id for a cooking
 * night) or a marinade's recipe;
 * [onOpenRecipes] shows the recipes using an ingredient, given its id.
 */
@Composable
fun DigestScreen(
    onBack: () -> Unit,
    onOpenRecipe: (recipeId: Long, mealId: Long?) -> Unit,
    onOpenRecipes: (ingredientId: Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DigestViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                is DigestMessage.Done -> {
                    val today = (viewModel.uiState.value as? DigestUiState.Loaded)?.today ?: LocalDate.now()
                    viewModel.onUndoable(message.done.toUndoable(resources, locale, today))
                    return@collect
                }
                DigestMessage.ItemGone -> resources.getString(R.string.item_detail_msg_gone)
                DigestMessage.SaveFailed -> resources.getString(R.string.item_detail_msg_save_failed)
                is DigestMessage.UndoFailed -> resources.getString(message.problem.message)
            }
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    UndoSnackbarEffect(
        action = viewModel.undoAction,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel::onUndo,
        onDismissed = viewModel::onUndoDismissed,
    )
    DigestScreen(
        state = state,
        onBack = onBack,
        modifier = modifier,
        snackbarHostState = snackbarHostState,
        actions = DigestActions(
            onOpenRecipe = onOpenRecipe,
            onRecipes = onOpenRecipes,
            onFreeze = viewModel::onFreeze,
            onThawed = viewModel::onThawed,
            onUseByPicked = viewModel::onUseByPicked,
            onUseByDismiss = viewModel::onUseByDismiss,
        ),
    )
}

/** What the screen's rows and dialogs call. */
internal class DigestActions(
    val onOpenRecipe: (recipeId: Long, mealId: Long?) -> Unit = { _, _ -> },
    /** Called with the row's ingredient id. */
    val onRecipes: (Long) -> Unit = {},
    val onFreeze: (Long) -> Unit = {},
    val onThawed: (Long) -> Unit = {},
    val onUseByPicked: (LocalDate) -> Unit = {},
    val onUseByDismiss: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DigestScreen(
    state: DigestUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    actions: DigestActions = DigestActions(),
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.digest_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            DigestUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is DigestUiState.Loaded -> {
                if (state.isEmpty) {
                    EmptyDigest(contentModifier)
                } else {
                    LazyColumn(
                        modifier = contentModifier,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.tonight?.let { tonight ->
                            sectionHeader("header-tonight", stringResource = R.string.digest_section_tonight)
                            item(key = "tonight") { TonightCard(tonight, actions) }
                        }
                        if (state.useSoon.isNotEmpty()) {
                            sectionHeader("header-use-soon", stringResource = R.string.digest_section_use_soon, count = state.useSoon.size)
                            items(state.useSoon, key = { "use-soon-${it.itemId}" }) { row -> UseSoonCard(row, state.busy, actions) }
                        }
                        if (state.thaw.isNotEmpty()) {
                            sectionHeader("header-thaw", stringResource = R.string.digest_section_thaw)
                            items(state.thaw, key = { "thaw-${it.itemId}" }) { row -> ThawCard(row, state.busy, actions) }
                        }
                        if (state.marinades.isNotEmpty()) {
                            sectionHeader("header-marinades", stringResource = R.string.digest_section_marinades)
                            items(state.marinades, key = { "marinade-${it.mealId}-${it.recipeId}" }) { row -> MarinadeCard(row, actions) }
                        }
                    }
                }
                state.useByPicker?.let { request ->
                    UseByDatePickerDialog(
                        initial = request.initial,
                        today = state.today,
                        allowPast = false,
                        onPick = actions.onUseByPicked,
                        onDismiss = actions.onUseByDismiss,
                    )
                }
            }
        }
    }
}

private fun LazyListScope.sectionHeader(key: String, stringResource: Int, count: Int? = null) {
    item(key = key) {
        val title = stringResource(stringResource)
        Text(
            text = count?.let { "$title ($it)" } ?: title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp).semantics { heading() },
        )
    }
}

@Composable
private fun TonightCard(row: DigestTonightRow, actions: DigestActions) {
    val resources = LocalResources.current
    val recipeId = row.recipeId
    val open = { if (recipeId != null) actions.onOpenRecipe(recipeId, row.mealId.takeUnless { row.leftovers }) }
    val content: @Composable () -> Unit = {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (recipeId != null) 4.dp else 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = dishesText(resources, row.dishes),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.leftovers) LeftoversBadge()
            }
            if (recipeId != null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = open) { Text(stringResource(R.string.today_tonight_open_recipe)) }
                }
            }
        }
    }
    if (recipeId != null) {
        OutlinedCard(onClick = open, modifier = Modifier.fillMaxWidth()) { content() }
    } else {
        OutlinedCard(modifier = Modifier.fillMaxWidth()) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UseSoonCard(row: DigestUseSoonRow, busy: Boolean, actions: DigestActions) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.isLeftover) LeftoversBadge()
                if (row.isPrepared) MadeAheadBadge()
            }
            Text(
                text = listOfNotNull(locationLabel(row.location), thawedNote(row.refreeze)).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            UseByLine(row.useBy)
            // Wraps onto a second line when the labels don't fit (large text).
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                row.ingredientId?.let { ingredientId ->
                    ActionButton(R.string.digest_action_recipes, busy) { actions.onRecipes(ingredientId) }
                }
                if (row.canFreeze) ActionButton(R.string.digest_action_freeze, busy) { actions.onFreeze(row.itemId) }
            }
        }
    }
}

@Composable
private fun ThawCard(row: DigestThawRow, busy: Boolean, actions: DigestActions) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.isLeftover) LeftoversBadge()
                if (row.isPrepared) MadeAheadBadge()
            }
            Text(
                text = listOfNotNull(locationLabel(Location.FREEZER), thawAmountText(row)).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            row.forMeals.forEach { meal ->
                Text(
                    text = stringResource(
                        if (meal.mealType == MealType.LUNCH) R.string.digest_thaw_for_lunch else R.string.digest_thaw_for_dinner,
                        meal.name,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                FilledTonalButton(onClick = { actions.onThawed(row.itemId) }, enabled = !busy) {
                    Text(stringResource(R.string.digest_action_thawed))
                }
            }
        }
    }
}

@Composable
private fun MarinadeCard(row: DigestMarinadeRow, actions: DigestActions) {
    val resources = LocalResources.current
    val open = { actions.onOpenRecipe(row.recipeId, null) }
    OutlinedCard(onClick = open, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Text(
                text = row.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = marinadeStartText(resources, row),
                style = MaterialTheme.typography.bodyMedium,
                color = if (row.start.day == MarinadeStart.Day.NOW) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = row.maxHours?.let { stringResource(R.string.digest_marinade_hours_range, row.minHours, it) }
                    ?: stringResource(R.string.digest_marinade_hours_min, row.minHours),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = marinadeMealText(resources, row), style = MaterialTheme.typography.bodyMedium)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = open) { Text(stringResource(R.string.today_tonight_open_recipe)) }
            }
        }
    }
}

/** "Start tonight by 9:00 PM · not before 6:00 PM", "Start now, it's past 3:00 PM". */
private fun marinadeStartText(resources: Resources, row: DigestMarinadeRow): String {
    val time = timeText(resources, row.start.at)
    val start = resources.getString(
        when (row.start.day) {
            MarinadeStart.Day.NOW -> R.string.digest_marinade_start_now
            MarinadeStart.Day.TONIGHT -> R.string.digest_marinade_start_tonight
            MarinadeStart.Day.TODAY -> R.string.digest_marinade_start_today
            MarinadeStart.Day.TOMORROW -> R.string.digest_marinade_start_tomorrow
        },
        time,
    )
    val notBefore = row.notBefore?.let { resources.getString(R.string.digest_marinade_not_before, timeText(resources, it)) }
    return listOfNotNull(start, notBefore).joinToString(" · ")
}

/** "For tomorrow's dinner: Salmon", "For tonight's dinner: Salmon", "For Saturday's lunch: Salmon". */
private fun marinadeMealText(resources: Resources, row: DigestMarinadeRow): String {
    val lunch = row.mealType == MealType.LUNCH
    val dish = row.dish ?: row.name
    return when (val day = row.mealDay) {
        MealDay.Today -> resources.getString(if (lunch) R.string.digest_marinade_for_today_lunch else R.string.digest_marinade_for_tonight_dinner, dish)
        MealDay.Tomorrow -> resources.getString(if (lunch) R.string.digest_thaw_for_lunch else R.string.digest_thaw_for_dinner, dish)
        is MealDay.Later -> resources.getString(
            if (lunch) R.string.digest_marinade_for_day_lunch else R.string.digest_marinade_for_day_dinner,
            weekdayText(resources, day.date),
            dish,
        )
    }
}

@Composable
private fun thawAmountText(row: DigestThawRow): String? {
    val portions = row.portions
    return when {
        portions != null -> stringResource(if (row.singlePortion) R.string.kitchen_portion_one else R.string.kitchen_portions, portions)
        else -> row.amount
    }
}

@Composable
private fun LeftoversBadge() {
    Badge(
        text = stringResource(R.string.kitchen_leftovers_badge),
        container = MaterialTheme.colorScheme.tertiaryContainer,
        content = MaterialTheme.colorScheme.onTertiaryContainer,
    )
}

@Composable
private fun ActionButton(label: Int, busy: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = !busy, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        Text(stringResource(label))
    }
}

@Composable
private fun EmptyDigest(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_notification),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = stringResource(R.string.digest_screen_empty),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.digest_screen_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private val previewToday: LocalDate = LocalDate.of(2026, 12, 8)

private val previewState = DigestUiState.Loaded(
    today = previewToday,
    tonight = DigestTonightRow(mealId = 1, dishes = listOf("Tray bake chicken", "Rice"), leftovers = false, recipeId = 1),
    useSoon = listOf(
        DigestUseSoonRow(
            itemId = 1,
            name = "Spinach",
            isLeftover = false,
            isPrepared = false,
            location = Location.FRIDGE,
            useBy = UseByDisplay(UseByStatus.USE_SOON, checkNotNull(UseByLabel.of(previewToday, previewToday))),
            ingredientId = 10,
        ),
        DigestUseSoonRow(
            itemId = 2,
            name = "Chili",
            isLeftover = true,
            isPrepared = false,
            location = Location.FRIDGE,
            useBy = UseByDisplay(UseByStatus.USE_SOON, checkNotNull(UseByLabel.of(previewToday.plusDays(1), previewToday))),
            ingredientId = null,
        ),
    ),
    thaw = listOf(
        DigestThawRow(
            itemId = 3,
            name = "Salmon fillets",
            amount = "300 g",
            portions = null,
            forMeals = listOf(DigestThawMeal(MealType.DINNER, "Teriyaki salmon")),
            moveAmount = 300.0,
            moveUnit = "g",
        ),
    ),
    marinades = listOf(
        DigestMarinadeRow(
            recipeId = 4,
            mealId = 2,
            name = "Teriyaki marinade",
            start = MarinadeStart(MarinadeStart.Day.TONIGHT, java.time.LocalTime.of(21, 0)),
            notBefore = java.time.LocalTime.of(18, 0),
            minHours = "21",
            maxHours = "24",
            mealDay = MealDay.Tomorrow,
            mealType = MealType.DINNER,
            dish = "Teriyaki salmon",
        ),
    ),
)

@PreviewLightDark
@Composable
private fun DigestPreview() {
    SousTheme { DigestScreen(state = previewState, onBack = {}) }
}

@PreviewLightDark
@Composable
private fun DigestEmptyPreview() {
    SousTheme { DigestScreen(state = DigestUiState.Loaded(previewToday), onBack = {}) }
}
