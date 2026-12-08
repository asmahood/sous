package com.asmahood.sous.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.components.RecipeThumbnail
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.today.formatDuration

/** Recipes tab home: the recipe library with a name search, a New recipe button, and the way into the catalog. */
@Composable
fun RecipesScreen(
    onOpenCatalog: () -> Unit,
    onNewRecipe: () -> Unit,
    onOpenRecipe: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RecipesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    RecipesScreen(
        // The field shows the query as typed, without waiting for the list to catch up.
        state = state.copy(query = query),
        onQueryChange = viewModel::onQueryChange,
        onOpenCatalog = onOpenCatalog,
        onNewRecipe = onNewRecipe,
        onOpenRecipe = onOpenRecipe,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecipesScreen(
    state: RecipesUiState,
    onQueryChange: (String) -> Unit,
    onOpenCatalog: () -> Unit,
    onNewRecipe: () -> Unit,
    onOpenRecipe: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.tab_recipes), modifier = Modifier.semantics { heading() })
                },
                actions = {
                    IconButton(onClick = onOpenCatalog) {
                        Icon(
                            painter = painterResource(R.drawable.ic_nutrition),
                            contentDescription = stringResource(R.string.action_open_catalog),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewRecipe,
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.action_new_recipe)) },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when {
            !state.isLoaded -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            !state.hasRecipes -> EmptyRecipes(onNewRecipe, contentModifier)
            else -> Column(contentModifier) {
                // #155's filter and sort controls go alongside the search box.
                SearchField(state.query, onQueryChange)
                if (state.recipes.isEmpty()) {
                    NoMatch(state.query.trim(), onClear = { onQueryChange("") }, Modifier.fillMaxSize())
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        // Bottom padding keeps the last card clear of the FAB.
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.recipes, key = { it.id }) { row ->
                            RecipeCardItem(row, onClick = { onOpenRecipe(row.id) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    // The list narrows as you type, so the Search key only needs to put the keyboard away.
    val keyboardController = LocalSoftwareKeyboardController.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        placeholder = { Text(stringResource(R.string.recipes_search_hint)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.action_clear_search),
                    )
                }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
    )
}

@Composable
private fun RecipeCardItem(row: RecipeRow, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RecipeThumbnail(row.photoPath)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = rowDetails(row),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.bucket != null || row.latestRating != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.bucket?.let { RecipeBucketBadge(it) }
                        row.latestRating?.let {
                            Text(
                                text = stringResource(it.ratingLabel),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Type, cuisines, total time: "Main · Italian, Mexican · 45 min". */
@Composable
private fun rowDetails(row: RecipeRow): String = buildList {
    add(stringResource(row.type.label))
    if (row.cuisines.isNotEmpty()) add(row.cuisines.joinToString(", "))
    row.totalMinutes?.let { add(formatDuration(it)) }
}.joinToString(" · ")

@Composable
private fun EmptyRecipes(onNewRecipe: () -> Unit, modifier: Modifier = Modifier) {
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
            text = stringResource(R.string.recipes_empty_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.recipes_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onNewRecipe) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.recipes_add_first), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun NoMatch(query: String, onClear: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.recipes_no_match, query),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onClear) { Text(stringResource(R.string.action_clear_search)) }
    }
}

private val previewRows = listOf(
    RecipeRow(2, "Baked beans", RecipeType.SIDE, totalMinutes = 40, bucket = Bucket.READY, latestRating = Rating.UP),
    RecipeRow(
        1,
        "Garlic chicken thighs with lemon and a very long name that wraps",
        RecipeType.MAIN,
        cuisines = listOf("Italian", "Mediterranean"),
        totalMinutes = 75,
        bucket = Bucket.ALMOST,
    ),
    RecipeRow(3, "Smoky rub", RecipeType.SPICE_RUB, totalMinutes = 5, bucket = Bucket.READY),
    RecipeRow(4, "Teriyaki marinade", RecipeType.MARINADE, cuisines = listOf("Japanese"), bucket = Bucket.NEEDS_SHOPPING, latestRating = Rating.MEH),
)

@PreviewLightDark
@Composable
private fun RecipesScreenPreview() {
    SousTheme {
        RecipesScreen(RecipesUiState(isLoaded = true, hasRecipes = true, recipes = previewRows), {}, {}, {}, {})
    }
}

@PreviewLightDark
@Composable
private fun RecipesScreenNoMatchPreview() {
    SousTheme {
        RecipesScreen(RecipesUiState(isLoaded = true, query = "pho", hasRecipes = true), {}, {}, {}, {})
    }
}

@PreviewLightDark
@Composable
private fun RecipesScreenEmptyPreview() {
    SousTheme {
        RecipesScreen(RecipesUiState(isLoaded = true), {}, {}, {}, {})
    }
}
