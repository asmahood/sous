package com.asmahood.sous.ui.grocery

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.components.UndoSnackbarEffect
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * Grocery tab home: what to buy by category in store order, ticked into In cart at the bottom.
 *
 * [onAddItem], [onReorderCategories] and [onPutAway] open those flows; null shows "Coming soon"
 * until they exist. Rows with items the user added have Edit in their menu. A removed row is
 * offered for undo in [snackbarHostState].
 */
@Composable
fun GroceryScreen(
    modifier: Modifier = Modifier,
    onAddItem: (() -> Unit)? = null,
    onReorderCategories: (() -> Unit)? = null,
    onPutAway: (() -> Unit)? = null,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    viewModel: GroceryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                GroceryMessage.EDIT_FAILED -> resources.getString(R.string.grocery_edit_failed)
            }
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    val undo = viewModel.undoAction?.let { it.copy(message = stringResource(R.string.grocery_removed, it.message)) }
    UndoSnackbarEffect(
        action = undo,
        snackbarHostState = snackbarHostState,
        onUndo = viewModel::onUndo,
        onDismissed = viewModel::onUndoDismissed,
    )
    GroceryContent(
        state = state,
        onTick = viewModel::onTick,
        onUntick = viewModel::onUntick,
        onSetAmountBought = viewModel::onSetAmountBought,
        onRemove = viewModel::onRemove,
        onToggleMeals = viewModel::onToggleMeals,
        onSetBuyOriginal = viewModel::onSetBuyOriginal,
        modifier = modifier,
        onAddItem = onAddItem,
        onReorderCategories = onReorderCategories,
        onPutAway = onPutAway,
        onEdit = viewModel::onEdit,
        snackbarHostState = snackbarHostState,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroceryContent(
    state: GroceryUiState,
    onTick: (GroceryRow) -> Unit,
    onUntick: (GroceryRow) -> Unit,
    onSetAmountBought: (GroceryRow, Double, String?) -> Unit,
    onRemove: (GroceryRow) -> Unit,
    onToggleMeals: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** Buys ingredient [ingredientId] for planned meal [mealId] instead of its substitute ([buy]), or goes back. */
    onSetBuyOriginal: (mealId: Long, ingredientId: Long, buy: Boolean) -> Unit = { _, _, _ -> },
    onAddItem: (() -> Unit)? = null,
    onReorderCategories: (() -> Unit)? = null,
    onPutAway: (() -> Unit)? = null,
    onEdit: (List<ManualItemEdit>) -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val scope = rememberCoroutineScope()
    val comingSoon = stringResource(R.string.placeholder_coming_soon)
    fun orComingSoon(action: (() -> Unit)?): () -> Unit = action ?: {
        scope.launch { snackbarHostState.showSnackbar(comingSoon) }
    }
    var amountFor by rememberSaveable { mutableStateOf<String?>(null) }
    var editFor by rememberSaveable { mutableStateOf<String?>(null) }
    val openEdit: (GroceryRow) -> Unit = { editFor = it.key }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_grocery), modifier = Modifier.semantics { heading() }) },
                actions = { GroceryOverflow(onReorderCategories = orComingSoon(onReorderCategories)) },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = orComingSoon(onAddItem),
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.grocery_action_add_item)) },
            )
        },
    ) { padding ->
        when {
            !state.isLoaded -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.isEmpty -> EmptyGrocery(Modifier.fillMaxSize().padding(padding))
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(bottom = 96.dp),
            ) {
                state.sections.forEach { section ->
                    item(key = section.key, contentType = "header") {
                        SectionHeader(section.title ?: stringResource(R.string.grocery_section_other))
                    }
                    rows(section.rows, state.today, onTick, onUntick, onRemove, onToggleMeals, onSetBuyOriginal, openEdit) { amountFor = it.key }
                }
                if (state.inCart.isNotEmpty()) {
                    item(key = "cart", contentType = "cart-header") {
                        InCartHeader(count = state.inCart.size, onPutAway = orComingSoon(onPutAway))
                    }
                    rows(state.inCart, state.today, onTick, onUntick, onRemove, onToggleMeals, onSetBuyOriginal, openEdit) { amountFor = it.key }
                }
            }
        }
    }

    val allRows = state.sections.flatMap { it.rows } + state.inCart
    val editRow = editFor?.let { key -> allRows.firstOrNull { it.key == key && it.editable.isNotEmpty() } }
    if (editRow != null) {
        EditGroceryItemDialog(
            row = editRow,
            onSave = { edits ->
                if (edits.isNotEmpty()) onEdit(edits)
                editFor = null
            },
            onDismiss = { editFor = null },
        )
    } else if (editFor != null && state.isLoaded) {
        // The row (or what the user added to it) went away: drop the dialog.
        LaunchedEffect(Unit) { editFor = null }
    }

    val dialogRow = amountFor?.let { key -> allRows.firstOrNull { it.key == key } }
    if (dialogRow != null) {
        AmountBoughtDialog(
            row = dialogRow,
            onConfirm = { amount, unit ->
                onSetAmountBought(dialogRow, amount, unit)
                amountFor = null
            },
            onDismiss = { amountFor = null },
        )
    } else if (amountFor != null && state.isLoaded) {
        // The row went away (removed elsewhere): drop the dialog.
        LaunchedEffect(Unit) { amountFor = null }
    }
}

private fun LazyListScope.rows(
    rows: List<GroceryRow>,
    today: LocalDate?,
    onTick: (GroceryRow) -> Unit,
    onUntick: (GroceryRow) -> Unit,
    onRemove: (GroceryRow) -> Unit,
    onToggleMeals: (String) -> Unit,
    onSetBuyOriginal: (mealId: Long, ingredientId: Long, buy: Boolean) -> Unit,
    onEdit: (GroceryRow) -> Unit,
    onAmount: (GroceryRow) -> Unit,
) {
    items(rows, key = { (if (it.inCart) "cart:" else "") + it.key }, contentType = { "row" }) { row ->
        SwipeableRow(
            row = row,
            onRemove = { onRemove(row) },
        ) {
            GroceryRowItem(
                row = row,
                today = today,
                onToggleTick = { if (row.inCart) onUntick(row) else onTick(row) },
                onAmount = { onAmount(row) },
                onEdit = { onEdit(row) },
                onRemove = { onRemove(row) },
                onToggleMeals = { onToggleMeals(row.key) },
                onSetBuyOriginal = { mealId, buy ->
                    (row.target as? GroceryTarget.Ingredient)?.let { onSetBuyOriginal(mealId, it.ingredientId, buy) }
                },
            )
        }
    }
}

/** Swiping a row still to buy from the end removes it; rows in the cart and rows with nothing to remove don't swipe. */
@Composable
private fun SwipeableRow(row: GroceryRow, onRemove: () -> Unit, content: @Composable () -> Unit) {
    val enabled = !row.inCart && row.removal != GroceryRemoval.NONE
    if (!enabled) {
        content()
        return
    }
    val swipeState = rememberSwipeToDismissBoxState()
    LaunchedEffect(row) {
        // A row still here after a swipe (the removal didn't take) comes back.
        if (swipeState.currentValue != SwipeToDismissBoxValue.Settled) swipeState.snapTo(SwipeToDismissBoxValue.Settled)
    }
    SwipeToDismissBox(
        state = swipeState,
        enableDismissFromStartToEnd = false,
        onDismiss = { onRemove() },
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(
                    painterResource(R.drawable.ic_delete),
                    contentDescription = stringResource(R.string.grocery_action_remove),
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        },
    ) { content() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroceryRowItem(
    row: GroceryRow,
    today: LocalDate?,
    onToggleTick: () -> Unit,
    onAmount: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    onToggleMeals: () -> Unit,
    onSetBuyOriginal: (mealId: Long, buy: Boolean) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .combinedClickable(
                onClick = onToggleTick,
                onLongClick = if (row.inCart) null else onAmount,
                onLongClickLabel = if (row.inCart) null else stringResource(R.string.grocery_tick_with_amount),
            )
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked = row.inCart, onCheckedChange = { onToggleTick() })
        Column(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = nameText(row),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (row.inCart) muted else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (row.inCart) TextDecoration.LineThrough else null,
                    modifier = Modifier.weight(1f),
                )
                if (row.amount != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(row.amount, style = MaterialTheme.typography.bodyMedium, color = muted)
                }
            }
            if ((row.meals.isNotEmpty() || row.covered.isNotEmpty()) && today != null) {
                MealsText(row, today, onToggleMeals, onSetBuyOriginal)
            }
            val details = row.notes + row.recipes.map { stringResource(R.string.grocery_for_recipe, it) }
            if (details.isNotEmpty()) {
                Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted)
            }
            if (row.inCart) {
                if (row.bought != null) {
                    Text(
                        text = stringResource(R.string.grocery_bought, row.bought),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onAmount).padding(vertical = 4.dp),
                    )
                } else {
                    TextButton(onClick = onAmount, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        Text(stringResource(R.string.grocery_action_add_amount))
                    }
                }
            }
        }
        RowOverflow(row, onAmount = onAmount, onEdit = onEdit, onRemove = onRemove)
    }
}

@Composable
private fun nameText(row: GroceryRow) = buildAnnotatedString {
    append(row.name)
    val state = row.state ?: return@buildAnnotatedString
    val (text, color) = when (state) {
        is GroceryRowState.Staple -> if (state.level == Level.OUT) {
            stringResource(R.string.grocery_state_out) to MaterialTheme.colorScheme.error
        } else {
            stringResource(R.string.grocery_state_low) to MaterialTheme.extendedColors.warning.color
        }
        is GroceryRowState.KeepStocked ->
            stringResource(R.string.grocery_state_keep_stocked, state.have, state.min) to MaterialTheme.extendedColors.warning.color
    }
    append(" — ")
    if (row.inCart) append(text) else withStyle(SpanStyle(color = color)) { append(text) }
}

/**
 * The meals a row is for: two inline ("Thu tray bake, Sat curry +1 more"), all on their own lines
 * when expanded. Expanded, a meal the row is bought for instead of a substitute offers the
 * substitute back, and a meal a substitute covers the row's ingredient for (not counted inline
 * unless it's all there is) offers to buy it instead (#25 AC4).
 */
@Composable
private fun MealsText(row: GroceryRow, today: LocalDate, onToggle: () -> Unit, onSetBuyOriginal: (mealId: Long, buy: Boolean) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val expandable = row.meals.size > 2 || row.meals.any { it.amount != null || it.instead != null } || row.covered.isNotEmpty()
    val toggleLabel = stringResource(if (row.expanded) R.string.grocery_meals_show_less else R.string.grocery_meals_show_all)
    Row(
        modifier = Modifier
            .then(if (expandable) Modifier.clickable(onClickLabel = toggleLabel, onClick = onToggle) else Modifier)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (row.expanded) {
            Column(Modifier.weight(1f, fill = false)) {
                row.meals.forEach { meal ->
                    val text = fullMealText(meal.date, meal.mealType, meal.name, meal.amount, today)
                    if (meal.instead == null) {
                        Text(text, style = MaterialTheme.typography.bodySmall, color = muted)
                    } else {
                        SubstituteChoice(
                            text = stringResource(R.string.grocery_meal_instead, text, meal.instead),
                            action = stringResource(R.string.substitute_use_instead, meal.instead),
                            onClick = { onSetBuyOriginal(meal.mealId, false) },
                        )
                    }
                }
                row.covered.forEach { line ->
                    SubstituteChoice(
                        text = stringResource(R.string.grocery_meal_covered, fullMealText(line.date, line.mealType, line.name, null, today), line.use),
                        action = stringResource(R.string.grocery_buy_instead),
                        onClick = { onSetBuyOriginal(line.mealId, true) },
                    )
                }
            }
        } else {
            val text = if (row.meals.isNotEmpty()) {
                val shown = row.meals.take(2).map { stringResource(R.string.grocery_meal_short, dayText(it.date, today), it.name) }
                val extra = row.meals.size - 2
                shown.joinToString(", ") + if (extra > 0) " " + pluralStringResource(R.plurals.grocery_meals_more, extra, extra) else ""
            } else {
                row.covered.map {
                    stringResource(R.string.grocery_meal_covered, stringResource(R.string.grocery_meal_short, dayText(it.date, today), it.name), it.use)
                }.joinToString(", ")
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.weight(1f, fill = false))
        }
        if (expandable) {
            Icon(
                painterResource(if (row.expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                contentDescription = null,
                tint = muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** A meal line with a substitute choice after it ("Use onion", "Buy instead"). */
@Composable
private fun SubstituteChoice(text: String, action: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false),
        )
        TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(action, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun fullMealText(date: LocalDate, mealType: MealType, name: String, amount: String?, today: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    val day = when (date) {
        today -> stringResource(R.string.grocery_day_today)
        today.plusDays(1) -> stringResource(R.string.grocery_day_tomorrow)
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))
    }
    val type = stringResource(if (mealType == MealType.LUNCH) R.string.meal_type_lunch else R.string.meal_type_dinner)
    return if (amount != null) {
        stringResource(R.string.grocery_meal_line_amount, day, type, name, amount)
    } else {
        stringResource(R.string.grocery_meal_line, day, type, name)
    }
}

/** Today, Tomorrow, a weekday within the week ("Thu"), else "Thu 18 Dec". */
@Composable
private fun dayText(date: LocalDate, today: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return when {
        date == today -> stringResource(R.string.grocery_day_today)
        date == today.plusDays(1) -> stringResource(R.string.grocery_day_tomorrow)
        date.isAfter(today) && date.isBefore(today.plusDays(7)) -> date.format(DateTimeFormatter.ofPattern("EEE", locale))
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))
    }
}

@Composable
private fun RowOverflow(row: GroceryRow, onAmount: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.grocery_action_more_for, row.name),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.grocery_action_amount_bought)) },
                onClick = {
                    open = false
                    onAmount()
                },
            )
            if (row.editable.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.grocery_action_edit)) },
                    onClick = {
                        open = false
                        onEdit()
                    },
                )
            }
            if (row.removal != GroceryRemoval.NONE) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.grocery_action_remove)) },
                    onClick = {
                        open = false
                        onRemove()
                    },
                )
            }
        }
    }
}

@Composable
private fun GroceryOverflow(onReorderCategories: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.grocery_action_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.grocery_action_reorder_categories)) },
                onClick = {
                    open = false
                    onReorderCategories()
                },
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

@Composable
private fun InCartHeader(count: Int, onPutAway: () -> Unit) {
    Column {
        HorizontalDivider(Modifier.padding(top = 16.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.grocery_section_in_cart, count),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            FilledTonalButton(onClick = onPutAway) { Text(stringResource(R.string.grocery_action_put_away)) }
        }
    }
}

@Composable
private fun EmptyGrocery(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(R.drawable.ic_shopping_cart),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.grocery_empty_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.grocery_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@PreviewLightDark
@Composable
private fun GroceryContentPreview() {
    val today = LocalDate.of(2026, 12, 9)
    fun row(key: String, name: String, amount: String?, inCart: Boolean = false, state: GroceryRowState? = null, meals: List<GroceryMealLine> = emptyList()) =
        GroceryRow(
            key = key, target = GroceryTarget.Text(key.hashCode().toLong()), name = name, amount = amount, state = state,
            meals = meals, notes = emptyList(), recipes = emptyList(), inCart = inCart, bought = null, expanded = false,
            removal = GroceryRemoval.DISMISS, unitChoices = null, defaultUnit = null,
        )
    SousTheme {
        GroceryContent(
            state = GroceryUiState(
                isLoaded = true,
                today = today,
                sections = listOf(
                    GrocerySection("m", "Meat", listOf(
                        row("a", "Chicken thighs", "1 kg", meals = listOf(
                            GroceryMealLine(1, today.plusDays(1), MealType.DINNER, "Tray bake", "600 g"),
                            GroceryMealLine(2, today.plusDays(3), MealType.DINNER, "Curry", "400 g"),
                        )),
                    )),
                    GrocerySection("s", "Spices", listOf(row("b", "Paprika", null, state = GroceryRowState.Staple(Level.LOW)))),
                ),
                inCart = listOf(row("c", "Eggs", "4", inCart = true)),
            ),
            onTick = {}, onUntick = {}, onSetAmountBought = { _, _, _ -> }, onRemove = {}, onToggleMeals = {},
        )
    }
}
