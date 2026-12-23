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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.ui.components.RecipeThumbnail
import com.asmahood.sous.ui.importer.PhotoImportHost
import com.asmahood.sous.ui.importer.PhotoImportViewModel
import com.asmahood.sous.ui.nutrition.NutritionBadgeRow
import com.asmahood.sous.ui.suggest.SuggestRecipeButton
import com.asmahood.sous.ui.suggest.MealAction
import com.asmahood.sous.ui.suggest.SuggestRecipeHost
import com.asmahood.sous.ui.suggest.SuggestRecipeViewModel
import com.asmahood.sous.ui.suggest.SuggestStart
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.today.formatDuration

/**
 * Recipes tab home: the recipe library with a name search, filters (ingredients included) and a
 * sort, a New recipe button, and the ways into the catalog and, with [onComposeMeal], into Compose a
 * meal (#34). With [onBack] it's pushed over another screen
 * ([com.asmahood.sous.ui.navigation.RecipesUsing]) and shows a back arrow.
 */
@Composable
fun RecipesScreen(
    onOpenCatalog: () -> Unit,
    onNewRecipe: () -> Unit,
    onOpenRecipe: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onComposeMeal: (() -> Unit)? = null,
    /** The recipe form, filled from the [com.asmahood.sous.data.importer.ImportedRecipeStore] token: a rub or marinade idea saved (#51 AC4). */
    onOpenRecipeForm: (String) -> Unit = {},
    /** A suggested meal saved (#399): cook it, plan it, or edit one of its recipes. */
    onMealAction: (MealAction) -> Unit = {},
    viewModel: RecipesViewModel = hiltViewModel(),
    suggestRubViewModel: SuggestRubViewModel = hiltViewModel(),
    suggestRecipeViewModel: SuggestRecipeViewModel = hiltViewModel(),
    photoImportViewModel: PhotoImportViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val canImportPhotos by photoImportViewModel.available.collectAsStateWithLifecycle()
    PhotoImportHost(photoImportViewModel, onOpenRecipeForm)
    val canSuggestRub by suggestRubViewModel.available.collectAsStateWithLifecycle()
    val canSuggestNew by suggestRecipeViewModel.available.collectAsStateWithLifecycle()
    SuggestRubHost(suggestRubViewModel, onOpenRecipeForm)
    SuggestRecipeHost(suggestRecipeViewModel, onOpenRecipeForm, onMealAction)
    val query by viewModel.query.collectAsStateWithLifecycle()
    val ingredientSearch by viewModel.ingredientSearch.collectAsStateWithLifecycle()
    val ingredientQuery by viewModel.ingredientQuery.collectAsStateWithLifecycle()
    RecipesScreen(
        // The field shows the query as typed, without waiting for the list to catch up.
        state = state.copy(query = query),
        onQueryChange = viewModel::onQueryChange,
        onSortChange = viewModel::onSortChange,
        onFiltersChange = viewModel::onFiltersChange,
        onOpenCatalog = onOpenCatalog,
        onNewRecipe = onNewRecipe,
        onOpenRecipe = onOpenRecipe,
        modifier = modifier,
        // Likewise the picker's search box.
        ingredientSearch = ingredientSearch.copy(query = ingredientQuery),
        onIngredientQueryChange = viewModel::onIngredientQueryChange,
        onBack = onBack,
        onComposeMeal = onComposeMeal,
        canSuggestRub = canSuggestRub,
        onSuggestRub = { kind -> suggestRubViewModel.open(RubBase(kind, fromLibrary = true)) },
        canSuggestNew = canSuggestNew,
        onSuggestNew = { mustUse -> suggestRecipeViewModel.open(SuggestStart(mustUse = mustUse)) },
        canImportPhotos = canImportPhotos,
        onImportPhotos = photoImportViewModel::open,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecipesScreen(
    state: RecipesUiState,
    onQueryChange: (String) -> Unit,
    onSortChange: (RecipeSort) -> Unit,
    onFiltersChange: (RecipeFilters) -> Unit,
    onOpenCatalog: () -> Unit,
    onNewRecipe: () -> Unit,
    onOpenRecipe: (Long) -> Unit,
    modifier: Modifier = Modifier,
    ingredientSearch: IngredientSearchState = IngredientSearchState(),
    onIngredientQueryChange: (String) -> Unit = {},
    onBack: (() -> Unit)? = null,
    onComposeMeal: (() -> Unit)? = null,
    /** AI can suggest rubs and marinades now: the list filtered to one of those types offers it (#51 AC1). */
    canSuggestRub: Boolean = false,
    /** Suggest a rub or marinade, of this type, for the library. */
    onSuggestRub: (SeasoningKind) -> Unit = {},
    /** AI can suggest new recipes now: the list filtered to ingredients offers it, using them (#49 AC1). */
    canSuggestNew: Boolean = false,
    /** Suggest something new that must use these ingredients. */
    onSuggestNew: (List<String>) -> Unit = {},
    /** AI can read a recipe from photos now: New recipe opens a menu offering it (#17 AC1). */
    canImportPhotos: Boolean = false,
    /** Import a recipe from photos. */
    onImportPhotos: () -> Unit = {},
) {
    var openField by rememberSaveable { mutableStateOf<FilterField?>(null) }
    val listState = rememberLazyListState()
    // A new order starts from the top; coming back to the tab keeps the scroll position.
    var listedSort by rememberSaveable { mutableStateOf(state.sort) }
    LaunchedEffect(state.sort) {
        if (state.sort != listedSort) {
            listedSort = state.sort
            listState.scrollToItem(0)
        }
    }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.tab_recipes), modifier = Modifier.semantics { heading() })
                },
                actions = {
                    if (state.hasRecipes) SortMenuButton(state.sort, onSortChange)
                    if (onComposeMeal != null) {
                        IconButton(onClick = onComposeMeal) {
                            Icon(
                                painter = painterResource(R.drawable.ic_restaurant),
                                contentDescription = stringResource(R.string.compose_meal_entry),
                            )
                        }
                    }
                    IconButton(onClick = onOpenCatalog) {
                        Icon(
                            painter = painterResource(R.drawable.ic_nutrition),
                            contentDescription = stringResource(R.string.action_open_catalog),
                        )
                    }
                },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_back),
                                contentDescription = stringResource(R.string.action_back),
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            NewRecipeMenu(canImportPhotos, onNewRecipe, onImportPhotos) { onClick ->
                ExtendedFloatingActionButton(
                    onClick = onClick,
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(R.string.action_new_recipe)) },
                )
            }
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when {
            !state.isLoaded -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            !state.hasRecipes -> EmptyRecipes(contentModifier) {
                NewRecipeMenu(canImportPhotos, onNewRecipe, onImportPhotos) { onClick ->
                    Button(onClick = onClick) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.recipes_add_first), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            else -> Column(contentModifier) {
                SearchField(state.query, onQueryChange)
                FilterChipRow(
                    filters = state.filters,
                    options = state.filterOptions,
                    onOpenField = { openField = it },
                    onClearAll = { onFiltersChange(RecipeFilters()) },
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                val libraryKind = state.filters.types.singleOrNull()?.let { SeasoningKind.of(it) }
                if (canSuggestRub && libraryKind != null) {
                    FilledTonalButton(
                        onClick = { onSuggestRub(libraryKind) },
                        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            stringResource(libraryKind.suggestWords.entry),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                val mustUse = state.filters.ingredientIds.mapNotNull { state.filterOptions.ingredientNames?.get(it) }
                if (canSuggestNew && mustUse.isNotEmpty()) {
                    SuggestRecipeButton(
                        onClick = { onSuggestNew(mustUse) },
                        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                    )
                }
                if (state.recipes.isEmpty()) {
                    NoMatch(
                        query = state.query.trim(),
                        // Naming the ingredients only when they alone leave nothing.
                        ingredients = if (FilterField.entries.none { it != FilterField.INGREDIENT && state.filters.isSet(it) }) {
                            state.filters.ingredientIds.mapNotNull { state.filterOptions.ingredientNames?.get(it) }
                        } else {
                            emptyList()
                        },
                        filtered = state.filters.isActive,
                        onClearSearch = { onQueryChange("") },
                        onClearFilters = { onFiltersChange(RecipeFilters()) },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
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
    openField?.takeIf { state.hasRecipes }?.let { field ->
        if (field == FilterField.INGREDIENT) {
            IngredientFilterSheet(
                filters = state.filters,
                options = state.filterOptions,
                resultCount = state.recipes.size,
                search = ingredientSearch,
                onQueryChange = onIngredientQueryChange,
                onFiltersChange = onFiltersChange,
                onDismiss = {
                    openField = null
                    onIngredientQueryChange("")
                },
            )
        } else if (field == FilterField.NUTRITION) {
            NutritionFilterSheet(
                filter = state.filters.nutrition,
                resultCount = state.recipes.size,
                onFilterChange = { onFiltersChange(state.filters.copy(nutrition = it)) },
                onDismiss = { openField = null },
            )
        } else {
            FilterSheet(
                field = field,
                filters = state.filters,
                options = state.filterOptions,
                resultCount = state.recipes.size,
                onFiltersChange = onFiltersChange,
                onDismiss = { openField = null },
            )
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
                NutritionBadgeRow(row.badges)
            }
        }
    }
}

/**
 * Type, cuisines, total time: "Main · Italian, Mexican · 45 min", and, sorted by protein,
 * the protein per serving: "Snack · 5 min · 24 g protein".
 */
@Composable
private fun rowDetails(row: RecipeRow): String = buildList {
    add(stringResource(row.type.label))
    if (row.cuisines.isNotEmpty()) add(row.cuisines.joinToString(", "))
    row.totalMinutes?.let { add(formatDuration(it)) }
    row.proteinGrams?.let { add(stringResource(R.string.recipes_protein_per_serving, it)) }
}.joinToString(" · ")

@Composable
private fun EmptyRecipes(modifier: Modifier = Modifier, addButton: @Composable () -> Unit) {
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
        addButton()
    }
}

/**
 * [anchor], given what its click does: New recipe straight away, or, when AI can read photos
 * ([canImportPhotos]), a menu dropping down from it with Type it in and From photos (#17 AC1).
 */
@Composable
private fun NewRecipeMenu(
    canImportPhotos: Boolean,
    onNewRecipe: () -> Unit,
    onImportPhotos: () -> Unit,
    anchor: @Composable (onClick: () -> Unit) -> Unit,
) {
    if (!canImportPhotos) {
        anchor(onNewRecipe)
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        anchor { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.recipes_add_type_in)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                onClick = {
                    open = false
                    onNewRecipe()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.recipes_add_from_photos)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null) },
                onClick = {
                    open = false
                    onImportPhotos()
                },
            )
        }
    }
}

@Composable
private fun NoMatch(
    query: String,
    /** The picked ingredients' names, in pick order. */
    ingredients: List<String>,
    filtered: Boolean,
    onClearSearch: () -> Unit,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (query.isNotEmpty()) {
                stringResource(R.string.recipes_no_match, query)
            } else if (ingredients.isNotEmpty()) {
                stringResource(R.string.recipes_no_ingredient_match, joinNames(ingredients))
            } else {
                stringResource(R.string.recipes_no_filter_match)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (query.isNotEmpty()) TextButton(onClick = onClearSearch) { Text(stringResource(R.string.action_clear_search)) }
            if (filtered) TextButton(onClick = onClearFilters) { Text(stringResource(R.string.action_clear_filters)) }
        }
    }
}

/** "Broccoli", "Broccoli and Garlic", "Broccoli, Garlic and Lemon". */
@Composable
internal fun joinNames(names: List<String>): String =
    if (names.size < 2) {
        names.firstOrNull().orEmpty()
    } else {
        stringResource(R.string.recipes_ingredient_list_and, names.dropLast(1).joinToString(", "), names.last())
    }

private val previewRows = listOf(
    RecipeRow(
        2,
        "Baked beans",
        RecipeType.SIDE,
        totalMinutes = 40,
        bucket = Bucket.READY,
        latestRating = Rating.UP,
        badges = listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.HIGH_IRON),
    ),
    RecipeRow(
        1,
        "Garlic chicken thighs with lemon and a very long name that wraps",
        RecipeType.MAIN,
        cuisines = listOf("Italian", "Mediterranean"),
        totalMinutes = 75,
        bucket = Bucket.ALMOST,
        badges = listOf(NutritionBadge.HIGH_PROTEIN, NutritionBadge.CAUTION_SAT_FAT),
    ),
    RecipeRow(3, "Smoky rub", RecipeType.SPICE_RUB, totalMinutes = 5, bucket = Bucket.READY),
    RecipeRow(4, "Teriyaki marinade", RecipeType.MARINADE, cuisines = listOf("Japanese"), bucket = Bucket.NEEDS_SHOPPING, latestRating = Rating.MEH),
)

@PreviewLightDark
@Composable
private fun RecipesScreenPreview() {
    SousTheme {
        RecipesScreen(
            RecipesUiState(
                isLoaded = true,
                hasRecipes = true,
                recipes = previewRows,
                sort = RecipeSort.READINESS,
                filters = RecipeFilters(cuisineIds = setOf(1, 2)),
                filterOptions = RecipeFilterOptions(
                    cuisines = listOf(NamedOption(1, "Italian"), NamedOption(2, "Mediterranean"), NamedOption(3, "Japanese")),
                ),
            ),
            {}, {}, {}, {}, {}, {},
        )
    }
}

@PreviewLightDark
@Composable
private fun RecipesScreenNoMatchPreview() {
    SousTheme {
        RecipesScreen(
            RecipesUiState(isLoaded = true, query = "pho", hasRecipes = true, filters = RecipeFilters(maxMinutes = 15)),
            {}, {}, {}, {}, {}, {},
        )
    }
}

@PreviewLightDark
@Composable
private fun RecipesScreenEmptyPreview() {
    SousTheme {
        RecipesScreen(RecipesUiState(isLoaded = true), {}, {}, {}, {}, {}, {})
    }
}
