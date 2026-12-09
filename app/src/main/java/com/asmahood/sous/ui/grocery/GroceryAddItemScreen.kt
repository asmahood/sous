package com.asmahood.sous.ui.grocery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.components.DiscardChangesDialog
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.ingredient.addAsNewIngredientItem
import com.asmahood.sous.ui.ingredient.offersNewIngredient
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.launch

/**
 * The grocery list's Add item (full-screen route, #26 AC1-AC2). Saving puts the item on the list
 * and goes back to an empty search for the next one; [onClose] returns to the list, after
 * confirming if something is picked. [onAddNewIngredient] opens New ingredient with the search
 * text; the ingredient it returns goes to [GroceryAddItemViewModel.onNewIngredient].
 */
@Composable
fun GroceryAddItemScreen(
    onClose: () -> Unit,
    onAddNewIngredient: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GroceryAddItemViewModel = hiltViewModel(),
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                is GroceryAddItemMessage.Added -> resources.getString(R.string.grocery_added_ingredient, message.name)
                is GroceryAddItemMessage.Updated -> resources.getString(R.string.grocery_updated_item, message.name)
                GroceryAddItemMessage.SaveFailed -> resources.getString(R.string.grocery_add_failed)
                GroceryAddItemMessage.IngredientGone -> resources.getString(R.string.add_item_msg_ingredient_gone)
            }
            // The newest message replaces one still showing, so adding quickly doesn't queue them up.
            snackbarHostState.currentSnackbarData?.dismiss()
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    GroceryAddItemContent(
        state = viewModel.uiState,
        actions = GroceryAddItemActions(
            onClose = onClose,
            onSave = viewModel::save,
            onQueryChange = viewModel::onQueryChange,
            onPick = viewModel::onPick,
            onPickText = viewModel::onPickText,
            onAddNewIngredient = onAddNewIngredient,
            onChangePick = viewModel::onChangePick,
            onCancelSearch = viewModel::onCancelSearch,
            onTextChange = viewModel::onTextChange,
            onAmountChange = viewModel::onAmountChange,
            onUnitChange = viewModel::onUnitChange,
            onNoteChange = viewModel::onNoteChange,
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

/** What the grocery Add item screen can do. */
internal data class GroceryAddItemActions(
    val onClose: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onQueryChange: (String) -> Unit = {},
    val onPick: (Long) -> Unit = {},
    val onPickText: () -> Unit = {},
    val onAddNewIngredient: (String) -> Unit = {},
    val onChangePick: () -> Unit = {},
    val onCancelSearch: () -> Unit = {},
    val onTextChange: (String) -> Unit = {},
    val onAmountChange: (String) -> Unit = {},
    val onUnitChange: (String?) -> Unit = {},
    val onNoteChange: (String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroceryAddItemContent(
    state: GroceryAddItemUiState,
    actions: GroceryAddItemActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmingDiscard by rememberSaveable { mutableStateOf(false) }
    val backToForm = state.searching && state.picked != null
    val close = {
        when {
            backToForm -> actions.onCancelSearch()
            state.isDirty -> confirmingDiscard = true
            else -> actions.onClose()
        }
    }
    BackHandler(enabled = backToForm || state.isDirty) { close() }

    if (confirmingDiscard) {
        DiscardChangesDialog(
            text = stringResource(R.string.add_item_discard_text),
            onDiscard = {
                confirmingDiscard = false
                actions.onClose()
            },
            onKeepEditing = { confirmingDiscard = false },
        )
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_add_item), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(
                            painter = painterResource(if (backToForm) R.drawable.ic_arrow_back else R.drawable.ic_close),
                            contentDescription = stringResource(if (backToForm) R.string.action_back else R.string.action_close),
                        )
                    }
                },
                actions = {
                    val picked = state.picked
                    if (!state.searching && picked != null) {
                        val updating = picked is GroceryAddPick.Ingredient && picked.ownItemId != null
                        TextButton(onClick = actions.onSave, enabled = state.canSave) {
                            Text(stringResource(if (updating) R.string.action_save else R.string.action_add))
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding).imePadding()
        val picked = state.picked
        if (state.searching || picked == null) {
            GrocerySearch(state, actions, contentModifier)
        } else {
            GroceryItemForm(state, picked, actions, contentModifier)
        }
    }
}

@Composable
private fun GrocerySearch(state: GroceryAddItemUiState, actions: GroceryAddItemActions, modifier: Modifier) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Column(modifier) {
        OutlinedTextField(
            value = state.query,
            onValueChange = actions.onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .focusRequester(focusRequester),
            placeholder = { Text(stringResource(R.string.catalog_search_hint)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
        if (state.query.isBlank()) {
            Text(
                text = stringResource(R.string.grocery_add_search_prompt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        val query = state.query.trim()
        val offerText = state.offersTextItem
        val offerNew = offersNewIngredient(query, state.results.flatMap { listOf(it.name) + it.aliases })
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding()) {
            if (offerText && state.textItemFirst) textItemOption(query, actions.onPickText)
            items(state.results, key = { it.id }) { row ->
                ListItem(
                    modifier = Modifier.clickable { actions.onPick(row.id) },
                    colors = transparentItemColors(),
                    headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = row.detail?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                )
            }
            if (offerNew) addAsNewIngredientItem(query, actions.onAddNewIngredient)
            if (offerText && !state.textItemFirst) textItemOption(query, actions.onPickText)
        }
    }
}

/** "Add '[query]' as a text item": not tracked in the kitchen (#26 AC2). */
private fun LazyListScope.textItemOption(query: String, onClick: () -> Unit) {
    item(key = "add-as-text-item", contentType = "add-as-text-item") {
        ListItem(
            modifier = Modifier.clickable(onClick = onClick),
            colors = transparentItemColors(),
            leadingContent = {
                Icon(
                    painter = painterResource(R.drawable.ic_playlist_add),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            headlineContent = {
                Text(
                    text = stringResource(R.string.grocery_add_as_text, query),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = { Text(stringResource(R.string.grocery_text_item_hint)) },
        )
    }
}

@Composable
private fun transparentItemColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

@Composable
private fun GroceryItemForm(
    state: GroceryAddItemUiState,
    picked: GroceryAddPick,
    actions: GroceryAddItemActions,
    modifier: Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ListItem(
            colors = transparentItemColors(),
            headlineContent = {
                Text(
                    text = when (picked) {
                        is GroceryAddPick.Ingredient -> picked.ingredient.name
                        GroceryAddPick.Text -> stringResource(R.string.grocery_text_item)
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            supportingContent = {
                Text(
                    when (picked) {
                        is GroceryAddPick.Ingredient -> picked.categoryName
                        GroceryAddPick.Text -> stringResource(R.string.grocery_text_item_hint)
                    },
                )
            },
            trailingContent = {
                TextButton(onClick = actions.onChangePick) { Text(stringResource(R.string.add_item_change)) }
            },
        )
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (picked is GroceryAddPick.Ingredient && picked.ownItemId != null) {
                Text(
                    text = stringResource(R.string.grocery_already_own),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (picked == GroceryAddPick.Text) {
                GroceryTextField(
                    value = state.text,
                    onValueChange = actions.onTextChange,
                    label = stringResource(R.string.grocery_field_name),
                    isError = state.text.isBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            GroceryAmountFields(
                amount = state.amount,
                unit = state.unit,
                unitChoices = (picked as? GroceryAddPick.Ingredient)?.units,
                onAmountChange = actions.onAmountChange,
                onUnitChange = actions.onUnitChange,
                amountError = !state.amountValid,
            )
            GroceryTextField(
                value = state.note,
                onValueChange = actions.onNoteChange,
                label = stringResource(R.string.grocery_field_note),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private val previewChicken = Ingredient(
    id = 1,
    name = "Chicken thighs",
    categoryId = 1,
    trackingMode = TrackingMode.EXACT,
    baseUnit = BaseUnit.GRAM,
    usualLocation = Location.FRIDGE,
    shelfLifeSource = ShelfLifeSource.HEALTH_CANADA,
)

@PreviewLightDark
@Composable
private fun GroceryAddSearchNoMatchPreview() {
    SousTheme {
        GroceryAddItemContent(state = GroceryAddItemUiState(query = "paper towels"), actions = GroceryAddItemActions())
    }
}

@PreviewLightDark
@Composable
private fun GroceryAddSearchPreview() {
    SousTheme {
        GroceryAddItemContent(
            state = GroceryAddItemUiState(
                query = "chick",
                results = listOf(
                    IngredientPickerRow(1, "Chicken thighs", detail = "Meat"),
                    IngredientPickerRow(3, "Chickpeas", detail = "Canned goods"),
                ),
            ),
            actions = GroceryAddItemActions(),
        )
    }
}

@PreviewLightDark
@Composable
private fun GroceryAddIngredientPreview() {
    SousTheme {
        GroceryAddItemContent(
            state = GroceryAddItemUiState(
                searching = false,
                picked = GroceryAddPick.Ingredient(previewChicken, "Meat", listOf("g", "kg", "lb"), ownItemId = 4),
                amount = "1",
                unit = "kg",
                note = "skin on",
            ),
            actions = GroceryAddItemActions(),
        )
    }
}

@PreviewLightDark
@Composable
private fun GroceryAddTextPreview() {
    SousTheme {
        GroceryAddItemContent(
            state = GroceryAddItemUiState(searching = false, picked = GroceryAddPick.Text, text = "Paper towels", amount = "2", unit = "rolls"),
            actions = GroceryAddItemActions(),
        )
    }
}
