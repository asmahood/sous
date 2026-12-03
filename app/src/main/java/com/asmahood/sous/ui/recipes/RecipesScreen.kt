package com.asmahood.sous.ui.recipes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.theme.SousTheme

/** Recipes tab home: the saved recipes, a New recipe button, and the way into the catalog. */
@Composable
fun RecipesScreen(
    onOpenCatalog: () -> Unit,
    onNewRecipe: () -> Unit,
    onOpenRecipe: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RecipesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    RecipesScreen(
        state = state,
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
            state.recipes.isEmpty() -> EmptyRecipes(contentModifier)
            else -> LazyColumn(
                modifier = contentModifier,
                // Bottom padding keeps the last row clear of the FAB.
                contentPadding = PaddingValues(top = 8.dp, bottom = 88.dp),
            ) {
                items(state.recipes, key = { it.id }) { row ->
                    RecipeRow(row, onClick = { onOpenRecipe(row.id) })
                }
            }
        }
    }
}

@Composable
private fun EmptyRecipes(modifier: Modifier = Modifier) {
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
    }
}

@Composable
private fun RecipeRow(row: RecipeSummary, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(stringResource(row.type.label)) },
    )
}

private val previewRows = listOf(
    RecipeSummary(1, "Baked beans", RecipeType.SIDE),
    RecipeSummary(2, "Garlic chicken thighs with lemon and a very long name that wraps", RecipeType.MAIN),
    RecipeSummary(3, "Smoky rub", RecipeType.SPICE_RUB),
    RecipeSummary(4, "Teriyaki marinade", RecipeType.MARINADE),
)

@PreviewLightDark
@Composable
private fun RecipesScreenPreview() {
    SousTheme {
        RecipesScreen(RecipesUiState(isLoaded = true, recipes = previewRows), {}, {}, {})
    }
}

@PreviewLightDark
@Composable
private fun RecipesScreenEmptyPreview() {
    SousTheme {
        RecipesScreen(RecipesUiState(isLoaded = true), {}, {}, {})
    }
}
