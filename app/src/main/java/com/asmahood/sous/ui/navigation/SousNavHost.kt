package com.asmahood.sous.ui.navigation

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import androidx.navigation.NavDeepLink
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.compose.ComposedMeal
import com.asmahood.sous.notifications.timer.CookTimerTarget
import com.asmahood.sous.ui.catalog.CatalogScreen
import com.asmahood.sous.ui.compose.ComposeMealScreen
import com.asmahood.sous.ui.suggest.MealAction
import com.asmahood.sous.ui.compose.ComposeMealUiState
import com.asmahood.sous.ui.compose.ComposeMealViewModel
import com.asmahood.sous.data.cook.sessionKey
import com.asmahood.sous.ui.cook.CookModeScreen
import com.asmahood.sous.ui.cook.CookUndoEffect
import com.asmahood.sous.ui.cook.TrialKeepPrompt
import com.asmahood.sous.ui.cook.MarkCookedScreen
import com.asmahood.sous.ui.digest.DigestScreen
import com.asmahood.sous.ui.grocery.GroceryAddItemScreen
import com.asmahood.sous.ui.grocery.GroceryAddItemViewModel
import com.asmahood.sous.ui.grocery.GroceryCategoryOrderScreen
import com.asmahood.sous.ui.grocery.GroceryScreen
import com.asmahood.sous.ui.grocery.PutAwayUndoEffect
import com.asmahood.sous.ui.history.HistoryScreen
import com.asmahood.sous.ui.importer.ImportRecipeScreen
import com.asmahood.sous.ui.importer.ImportRecipeViewModel
import com.asmahood.sous.ui.ingredient.IngredientDetailScreen
import com.asmahood.sous.ui.ingredient.SubstitutionFormScreen
import com.asmahood.sous.ui.ingredient.SubstitutionFormViewModel
import com.asmahood.sous.ui.kitchen.AddItemScreen
import com.asmahood.sous.ui.kitchen.AddItemViewModel
import com.asmahood.sous.ui.kitchen.ItemDetailScreen
import com.asmahood.sous.ui.kitchen.KitchenScreen
import com.asmahood.sous.ui.kitchen.KitchenViewModel
import com.asmahood.sous.ui.plan.AddMealScreen
import com.asmahood.sous.ui.plan.PlanScreen
import com.asmahood.sous.ui.plan.PlanViewModel
import com.asmahood.sous.ui.week.PlanWeekDraftScreen
import com.asmahood.sous.ui.week.PlanWeekSetupScreen
import com.asmahood.sous.ui.recipes.RecipeDetailScreen
import com.asmahood.sous.ui.recipes.RecipeDetailViewModel
import com.asmahood.sous.ui.recipes.RecipeFormScreen
import com.asmahood.sous.ui.recipes.RecipeFormViewModel
import com.asmahood.sous.ui.recipes.RecipesScreen
import com.asmahood.sous.ui.setup.SetupScreen
import com.asmahood.sous.ui.settings.SettingsScreen
import com.asmahood.sous.ui.stats.StatsScreen
import com.asmahood.sous.ui.tags.CuisinesAndTagsScreen
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.today.TodayScreen
import com.asmahood.sous.ui.asksous.AskSousScreen
import com.asmahood.sous.ui.today.TodayViewModel
import com.asmahood.sous.ui.usesoon.UseSoonScreen
import com.asmahood.sous.ui.usesoon.UseSoonViewModel
import java.time.Instant

/**
 * The app's navigation shell: a root Scaffold whose bottom bar switches between the five tab
 * graphs, and a NavHost holding the tab graphs plus the full-screen routes.
 *
 * The bottom bar is shown only on tab home destinations; full-screen routes draw their own
 * top bar with back/close. Each tab keeps its own back stack (saved and restored on switch).
 *
 * [startDestination] is [TodayGraph], or [Setup] on first launch. Setup is then the only entry,
 * so Back from it leaves the app; finishing or skipping it replaces it with Today, so Today is
 * the root of the back stack either way.
 *
 * While [openDigest] is true (the digest notification was tapped), it opens [Digest] over the
 * current screen, then calls [onDigestOpened]. Likewise [openPlanWeek] (the weekly nudge was
 * tapped) opens [PlanMyWeek] unless it is already open, then calls [onPlanWeekOpened]. And
 * [openCookMode] (a cook timer's notification was tapped) opens that cook mode, unless it is
 * already on top, then calls [onCookModeOpened]. [openImport] (text shared to Sous) opens
 * [ImportRecipe] for it, replacing an import already open, then calls [onImportOpened]; while
 * first-launch setup is in progress it waits, and opens once setup is finished or skipped.
 *
 * [onTodayReady] is called once Today's first content shows (its load gate opens), so the
 * launch splash can stay up until then.
 */
@Composable
fun SousNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    startDestination: Any = TodayGraph,
    openDigest: Boolean = false,
    onDigestOpened: () -> Unit = {},
    openPlanWeek: Boolean = false,
    onPlanWeekOpened: () -> Unit = {},
    openCookMode: CookTimerTarget? = null,
    onCookModeOpened: () -> Unit = {},
    openImport: String? = null,
    onImportOpened: () -> Unit = {},
    onTodayReady: () -> Unit = {},
) {
    LaunchedEffect(openCookMode) {
        if (openCookMode != null) {
            val top = navController.currentBackStackEntry?.takeIf { it.destination.hasRoute<CookMode>() }?.toRoute<CookMode>()
            // The same meal's cook mode on top stays, even with seasonings changed there since (#395).
            if (top?.toTimerTarget()?.sessionKey() != openCookMode.sessionKey()) navController.navigate(openCookMode.toCookMode())
            onCookModeOpened()
        }
    }
    LaunchedEffect(openDigest) {
        if (openDigest) {
            navController.navigate(Digest) { launchSingleTop = true }
            onDigestOpened()
        }
    }
    LaunchedEffect(openPlanWeek) {
        if (openPlanWeek) {
            // Already planning (setup or draft open): stay there rather than stack a second setup.
            val planning = runCatching { navController.getBackStackEntry<PlanMyWeek>() }.isSuccess
            if (!planning) navController.navigate(PlanMyWeek) { launchSingleTop = true }
            onPlanWeekOpened()
        }
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    // Keyed on the back stack too, so a share held during setup opens once setup leaves it.
    LaunchedEffect(openImport, backStackEntry) {
        if (openImport != null && backStackEntry != null && !navController.inSetup()) {
            // A second share while an import is open replaces it rather than stacking another.
            navController.navigate(ImportRecipe(openImport)) {
                popUpTo<ImportRecipe> { inclusive = true }
            }
            onImportOpened()
        }
    }
    val shellSnackbarHostState = remember { SnackbarHostState() }
    CookUndoEffect(shellSnackbarHostState)
    // After cooking with a trial seasoning: keep it in the library or discard it (#389).
    TrialKeepPrompt(shellSnackbarHostState)

    Scaffold(
        modifier = modifier,
        // The undo of a cook just marked, offered over whichever screen the review returned to.
        snackbarHost = { SnackbarHost(shellSnackbarHostState) },
        // Screens own their top bars and insets; the shell only reserves room for the bottom bar.
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            // Slides with the screens rather than popping in once a back transition ends.
            AnimatedVisibility(
                visible = currentDestination.isTabHome(),
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                SousBottomBar(
                    currentDestination = currentDestination,
                    onSelect = { tab -> navController.navigateToTab(tab) },
                )
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
            enterTransition = sousEnterTransition,
            exitTransition = sousExitTransition,
            popEnterTransition = sousPopEnterTransition,
            popExitTransition = sousPopExitTransition,
            predictivePopEnterTransition = sousPredictivePopEnterTransition,
            predictivePopExitTransition = sousPredictivePopExitTransition,
        ) {
            navigation<TodayGraph>(startDestination = TodayHome) {
                composable<TodayHome> { entry ->
                    val viewModel: TodayViewModel = hiltViewModel()
                    // Used all on a leftover opened from here comes back with its undo.
                    entry.UndoableResultEffect(viewModel::onUndoable)
                    // As does a meal planned with a suggestion's Add to plan.
                    entry.MealAddedResultEffect(viewModel::onMealAdded)
                    TodayScreen(
                        onOpenRecipe = { id ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.openRecipe(id)
                            }
                        },
                        onNewRecipe = dropUnlessResumed { navController.navigate(RecipeForm()) },
                        onOpenUseSoon = dropUnlessResumed { navController.navigate(UseSoon) },
                        onOpenItem = { id ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(ItemDetail(id))
                            }
                        },
                        onOpenHistory = dropUnlessResumed { navController.navigate(History()) },
                        onOpenDigest = dropUnlessResumed { navController.navigate(Digest) { launchSingleTop = true } },
                        onOpenStats = dropUnlessResumed { navController.navigate(Stats) },
                        onOpenSettings = dropUnlessResumed { navController.navigate(Settings) },
                        onOpenAskSous = dropUnlessResumed { navController.navigate(AskSous) },
                        onCookAMeal = dropUnlessResumed { navController.navigate(ComposeMeal(cookNow = true)) },
                        onMealAction = { action ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) navController.openMealAction(action)
                        },
                        onCookedIt = { id, portions, seasoningId ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                // Cooked with the rub or marinade the card shows (#389).
                                navController.openMarkCooked(id, portions, seasoningId = seasoningId)
                            }
                        },
                        onOpenMealRecipe = { id, mealId -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) navController.navigate(RecipeDetail(id, mealId)) },
                        onOpenSuggestion = { id, slot ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) navController.openRecipe(id, slot)
                        },
                        onAskSubstitute = { id, slot, lineId ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(
                                    if (slot == null) RecipeDetail(id, askLineId = lineId) else RecipeDetail(id, slot, askLineId = lineId),
                                )
                            }
                        },
                        onOpenRecipeForm = { token -> navController.navigate(RecipeForm(importToken = token)) },
                        onCookedMeal = { mealId ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(MarkCooked(mealId = mealId))
                            }
                        },
                        onStartCookingMeal = { mealId ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(CookMode(mealId = mealId))
                            }
                        },
                        onAddToPlan = { id -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) navController.openAddToPlan(id) },
                        onContentReady = onTodayReady,
                        viewModel = viewModel,
                    )
                }
            }
            navigation<PlanGraph>(startDestination = PlanHome) {
                composable<PlanHome> { entry ->
                    val planViewModel: PlanViewModel = hiltViewModel()
                    entry.MealAddedResultEffect(planViewModel::onMealAdded)
                    entry.WeekAcceptedResultEffect(planViewModel::onWeekAccepted)
                    PlanScreen(
                        viewModel = planViewModel,
                        onAddMeal = { slot, recipeId ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(AddMeal(slot, recipeId))
                            }
                        },
                        onCookNow = { mealId ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(MarkCooked(mealId = mealId))
                            }
                        },
                        onStartCooking = { mealId ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(CookMode(mealId = mealId))
                            }
                        },
                        onOpenRecipe = { recipeId, mealId ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(RecipeDetail(recipeId, mealId))
                            }
                        },
                        onPlanWeek = dropUnlessResumed { navController.navigate(PlanMyWeek) },
                        onComposeMeal = { slot ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(ComposeMeal(slot))
                            }
                        },
                    )
                }
            }
            navigation<RecipesGraph>(startDestination = RecipesHome) {
                composable<RecipesHome> { entry ->
                    RecipesScreen(
                        onOpenCatalog = dropUnlessResumed { navController.navigate(Catalog) },
                        onNewRecipe = dropUnlessResumed { navController.navigate(RecipeForm()) },
                        onOpenRecipe = { id ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(RecipeDetail(id))
                            }
                        },
                        onComposeMeal = dropUnlessResumed { navController.navigate(ComposeMeal()) },
                        onOpenRecipeForm = { token -> navController.navigate(RecipeForm(importToken = token)) },
                        onMealAction = { action ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) navController.openMealAction(action)
                        },
                    )
                }
            }
            navigation<KitchenGraph>(startDestination = KitchenHome) {
                composable<KitchenHome> { entry ->
                    val kitchenViewModel: KitchenViewModel = hiltViewModel()
                    val snackbarHostState = remember { SnackbarHostState() }
                    val scope = rememberCoroutineScope()
                    val resources = LocalResources.current
                    entry.BulkAddedResultEffect { count ->
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                resources.getQuantityString(R.plurals.kitchen_msg_bulk_added, count, count),
                            )
                        }
                    }
                    // Used all on an item comes back here with its undo.
                    entry.UndoableResultEffect(kitchenViewModel::onUndoable)
                    KitchenScreen(
                        viewModel = kitchenViewModel,
                        onAddItem = dropUnlessResumed { navController.navigate(AddItem) },
                        onBulkAdd = dropUnlessResumed { navController.navigate(BulkAdd()) },
                        onOpenUseSoon = dropUnlessResumed { navController.navigate(UseSoon) },
                        snackbarHostState = snackbarHostState,
                        onOpenItem = { id ->
                            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                navController.navigate(ItemDetail(id))
                            }
                        },
                    )
                }
            }
            navigation<GroceryGraph>(startDestination = GroceryHome) {
                composable<GroceryHome> {
                    // Shared with the put-away undo, so it shows over the list it returned to.
                    val grocerySnackbarHostState = remember { SnackbarHostState() }
                    PutAwayUndoEffect(grocerySnackbarHostState)
                    GroceryScreen(
                        onAddItem = dropUnlessResumed { navController.navigate(GroceryAddItem) },
                        onReorderCategories = dropUnlessResumed { navController.navigate(GroceryCategoryOrder) },
                        onPutAway = dropUnlessResumed { navController.navigate(PutAway) },
                        snackbarHostState = grocerySnackbarHostState,
                    )
                }
            }

            composable<Setup> {
                SetupScreen(
                    onSetUp = dropUnlessResumed { navController.navigate(BulkAdd(firstLaunch = true)) },
                    onSkipped = { navController.leaveSetup() },
                )
            }

            // Full-screen routes. The rest of Routes.kt is wired in as each screen is built.
            // dropUnlessResumed ignores taps once the entry starts leaving, so a quick double tap
            // can't navigate twice (e.g. Back popping both Catalog and the Recipes home).
            composable<Catalog> { entry ->
                CatalogScreen(
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onOpenIngredient = { id ->
                        // dropUnlessResumed for a callback with an argument.
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(IngredientDetail(id))
                        }
                    },
                    onNewIngredient = dropUnlessResumed { navController.navigate(NewIngredient()) },
                    onAddNewIngredient = { name ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(NewIngredient(name))
                        }
                    },
                )
            }
            newIngredientDestination(navController)
            composable<ImportRecipe> { entry ->
                val viewModel: ImportRecipeViewModel = hiltViewModel()
                ImportRecipeScreen(
                    viewModel = viewModel,
                    onReady = { token ->
                        navController.navigate(RecipeForm(importToken = token)) {
                            popUpTo<ImportRecipe> { inclusive = true }
                        }
                    },
                    onOpenExisting = { id ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(RecipeDetail(id)) {
                                popUpTo<ImportRecipe> { inclusive = true }
                            }
                        }
                    },
                    onBack = dropUnlessResumed { navController.popBackStack() },
                )
            }
            composable<RecipeForm> { entry ->
                val viewModel: RecipeFormViewModel = hiltViewModel()
                val returnsSeasoning = remember(entry) { entry.toRoute<RecipeForm>().newRecipeType != null }
                entry.NewIngredientResultEffect(viewModel::onNewIngredient)
                entry.NewSeasoningResultEffect(viewModel::onNewSeasoning)
                RecipeFormScreen(
                    onClose = dropUnlessResumed { navController.popBackStack() },
                    // Back to where it opened from: the Recipes list for a new recipe, which lists it,
                    // or the recipe's detail, which shows the edit; a dish's form for Comes with › New (#388),
                    // which links it.
                    onSaved = { id -> if (returnsSeasoning) navController.returnNewSeasoning(id) else navController.popBackStack() },
                    onNewSeasoning = { type, protein ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(RecipeForm.newSeasoning(type, protein))
                        }
                    },
                    // An import's own seasoning (#391): a Comes with › New form filled from the import.
                    onOwnSeasoning = { own ->
                        navController.navigate(RecipeForm.newSeasoning(own.type, own.protein).copy(importToken = own.token))
                    },
                    onAddNewIngredient = { name ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(NewIngredient(name))
                        }
                    },
                    // Deleted elsewhere: back to where it opened from.
                    onGone = { navController.popBackStack() },
                    viewModel = viewModel,
                )
            }
            // Kitchen item detail and Use soon open it over themselves; debug builds also open it by deep link.
            composable<RecipesUsing>(deepLinks = debugDeepLinks<RecipesUsing>(RECIPES_USING_DEEP_LINK)) { entry ->
                RecipesScreen(
                    onOpenCatalog = dropUnlessResumed { navController.navigate(Catalog) },
                    onNewRecipe = dropUnlessResumed { navController.navigate(RecipeForm()) },
                    onOpenRecipe = { id ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(RecipeDetail(id))
                        }
                    },
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onOpenRecipeForm = { token -> navController.navigate(RecipeForm(importToken = token)) },
                )
            }
            composable<RecipeDetail>(deepLinks = debugDeepLinks<RecipeDetail>(RECIPE_DETAIL_DEEP_LINK)) { entry ->
                val viewModel: RecipeDetailViewModel = hiltViewModel()
                entry.MealAddedResultEffect(viewModel::onMealAdded)
                RecipeDetailScreen(
                    viewModel = viewModel,
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onEdit = { id ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(RecipeForm(id))
                        }
                    },
                    // The copy opens in place of the original, so Back goes to the list.
                    onDuplicated = { copyId ->
                        navController.navigate(RecipeDetail(copyId)) {
                            popUpTo<RecipeDetail> { inclusive = true }
                        }
                    },
                    // Deleted, or found missing: back to the list.
                    onGone = { navController.popBackStack() },
                    onOpenHistory = { id ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(History(recipeId = id))
                        }
                    },
                    onCookedIt = { id, portions, substitutes, seasoningId ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.openMarkCooked(id, portions, substitutes, seasoningId)
                        }
                    },
                    onStartCooking = { id, portions, substitutes, seasoningId ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.openCookMode(id, portions, substitutes, seasoningId)
                        }
                    },
                    onAddToPlan = { id -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) navController.openAddToPlan(id) },
                    onComposeMeal = { id ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(ComposeMeal(mainId = id))
                        }
                    },
                    // A rub or marinade idea saved: the form reviews it, then Back comes here (#51 AC4).
                    onOpenRecipeForm = { token -> navController.navigate(RecipeForm(importToken = token)) },
                    // What it comes with (#388), over this one.
                    onOpenRecipe = { id ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(RecipeDetail(id))
                        }
                    },
                )
            }
            composable<History> { entry ->
                HistoryScreen(
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onOpenRecipe = { id ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(RecipeDetail(id))
                        }
                    },
                )
            }
            composable<AddItem> { entry ->
                val viewModel: AddItemViewModel = hiltViewModel()
                entry.NewIngredientResultEffect(viewModel::onNewIngredient)
                AddItemScreen(
                    onClose = dropUnlessResumed { navController.popBackStack() },
                    // Back to the Kitchen tab, which lists the new item.
                    onSaved = { navController.popBackStack() },
                    onAddNewIngredient = { name ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(NewIngredient(name))
                        }
                    },
                    viewModel = viewModel,
                )
            }
            composable<GroceryAddItem> { entry ->
                val viewModel: GroceryAddItemViewModel = hiltViewModel()
                entry.NewIngredientResultEffect(viewModel::onNewIngredient)
                GroceryAddItemScreen(
                    onClose = dropUnlessResumed { navController.popBackStack() },
                    onAddNewIngredient = { name ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(NewIngredient(name))
                        }
                    },
                    viewModel = viewModel,
                )
            }
            bulkAddGraph(
                navController,
                // First-launch setup is done: open the Kitchen tab, which lists the new items and
                // says how many. Back from it goes to Today, as after any tab switch.
                onFirstLaunchSaved = { count ->
                    navController.leaveSetup()
                    navController.navigateToTab(TopLevelTab.KITCHEN)
                    navController.currentBackStackEntry?.putBulkAdded(count)
                },
            )
            composable<GroceryCategoryOrder> {
                GroceryCategoryOrderScreen(onBack = dropUnlessResumed { navController.popBackStack() })
            }
            composable<ItemDetail> { entry ->
                ItemDetailScreen(
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    // Removed (Used all): back to the Kitchen tab or Use soon, which offers the undo.
                    onRemoved = { navController.returnUndoable(it) },
                    onOpenRecipesUsing = { ingredientId ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.openRecipesUsing(ingredientId)
                        }
                    },
                )
            }
            composable<UseSoon> { entry ->
                val viewModel: UseSoonViewModel = hiltViewModel()
                // Used all on an item opened from here comes back with its undo.
                entry.UndoableResultEffect(viewModel::onUndoable)
                UseSoonScreen(
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onOpenItem = { id ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(ItemDetail(id))
                        }
                    },
                    onOpenRecipes = { ingredientId ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.openRecipesUsing(ingredientId)
                        }
                    },
                    viewModel = viewModel,
                )
            }
            // Cooked it on a recipe's detail or a Today suggestion opens it; debug builds also open it by deep link.
            composable<MarkCooked>(deepLinks = debugDeepLinks<MarkCooked>(MARK_COOKED_DEEP_LINK)) {
                MarkCookedScreen(
                    onClose = dropUnlessResumed { navController.popBackStack() },
                    // Saved (the shell offers the undo), or the meal or recipe is gone. A composed
                    // meal's Compose closes with it, as it does once the meal is planned.
                    onDone = { navController.popMarkCooked() },
                )
            }
            // Opened by Start cooking (recipe detail, a planned meal's sheet, Tonight); debug builds
            // also open it by deep link for device checks.
            composable<CookMode>(deepLinks = debugDeepLinks<CookMode>(COOK_MODE_DEEP_LINK)) { entry ->
                CookModeScreen(
                    onClose = dropUnlessResumed { navController.popBackStack() },
                    // The review replaces cook mode, so Back from it returns to where cooking started.
                    onDone = { route ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(route) { popUpTo<CookMode> { inclusive = true } }
                        }
                    },
                )
            }
            // Compose a meal (#34), from the Recipes tab, a main's detail, an empty plan slot or Today's Cook a meal (#394);
            // debug builds also open it by deep link for device checks.
            composable<ComposeMeal>(deepLinks = debugDeepLinks<ComposeMeal>(COMPOSE_MEAL_DEEP_LINK)) { entry ->
                // A meal planned from here goes on to the screen below, and Compose closes.
                entry.MealAddedResultEffect { navController.returnMealAdded(it) }
                val composeViewModel: ComposeMealViewModel = hiltViewModel()
                ComposeMealScreen(
                    onClose = dropUnlessResumed { navController.popBackStack() },
                    // Over Compose, so Back from cook mode or the review returns to the meal.
                    onCookNow = { meal, eatAt ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(meal.toCookMode(eatAt))
                        }
                    },
                    onStraightToReview = { meal ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(meal.toMarkCooked())
                        }
                    },
                    // Opened from a slot, it plans in the meal's slot (that one, or today's if it
                    // passed); else Add to plan picks one.
                    onAddToPlan = { meal ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            val slot = (composeViewModel.uiState.value as? ComposeMealUiState.Ready)?.slot
                                ?.takeIf { entry.toRoute<ComposeMeal>().slot != null }
                            if (slot != null) {
                                navController.navigate(
                                    AddMeal(
                                        slot,
                                        meal.mainId,
                                        meal.sideIds,
                                        meal.portions,
                                        meal.seasoningId,
                                        seasoningChosen = true,
                                        sideSeasoningIds = meal.sideSeasoningList(),
                                    ),
                                )
                            } else {
                                navController.openAddToPlan(meal)
                            }
                        }
                    },
                    viewModel = composeViewModel,
                )
            }
            addToPlanDestination(navController)
            putAwayDestination(navController)
            composable<PlanMyWeek> { entry ->
                PlanWeekSetupScreen(
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onBuilt = {
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(PlanMyWeekDraft)
                        }
                    },
                )
            }
            composable<PlanMyWeekDraft> {
                PlanWeekDraftScreen(
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onAccepted = { accepted -> navController.returnWeekAccepted(accepted) },
                )
            }
            composable<AddMeal> {
                AddMealScreen(
                    onClose = dropUnlessResumed { navController.popBackStack() },
                    onFinished = { result -> navController.returnMealAdded(result) },
                )
            }
            composable<IngredientDetail> { entry ->
                val ingredientId = entry.toRoute<IngredientDetail>().ingredientId
                IngredientDetailScreen(
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onAddSubstitution = dropUnlessResumed { navController.navigate(SubstitutionForm(ingredientId)) },
                    onEditSubstitution = { substitutionId ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(SubstitutionForm(ingredientId, substitutionId))
                        }
                    },
                )
            }
            composable<SubstitutionForm> { entry ->
                val viewModel: SubstitutionFormViewModel = hiltViewModel()
                entry.NewIngredientResultEffect(viewModel::onNewIngredient)
                SubstitutionFormScreen(
                    onClose = dropUnlessResumed { navController.popBackStack() },
                    // Back to the ingredient's page, which lists the change.
                    onDone = { navController.popBackStack() },
                    onAddNewIngredient = { name ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(NewIngredient(name))
                        }
                    },
                    viewModel = viewModel,
                )
            }
            // Opened by the digest notification and the Today digest card; debug builds also by deep link.
            composable<Digest>(deepLinks = debugDeepLinks<Digest>(DIGEST_DEEP_LINK)) { entry ->
                DigestScreen(
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onOpenRecipe = { id, mealId ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.navigate(RecipeDetail(id, mealId))
                        }
                    },
                    onOpenRecipes = { ingredientId ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            navController.openRecipesUsing(ingredientId)
                        }
                    },
                )
            }
            composable<Settings>(deepLinks = debugDeepLinks<Settings>(SETTINGS_DEEP_LINK)) {
                SettingsScreen(
                    onBack = dropUnlessResumed { navController.popBackStack() },
                    onOpenCatalog = dropUnlessResumed { navController.navigate(Catalog) },
                    onOpenCuisinesAndTags = dropUnlessResumed { navController.navigate(CuisinesAndTags) },
                    onOpenStoreOrder = dropUnlessResumed { navController.navigate(GroceryCategoryOrder) },
                )
            }
            // Reached from Today's top bar; debug builds also open it by deep link for device checks.
            composable<Stats>(deepLinks = debugDeepLinks<Stats>(STATS_DEEP_LINK)) {
                StatsScreen(onBack = dropUnlessResumed { navController.popBackStack() })
            }
            // Reached from Today's Ask Sous button; debug builds also open it by deep link for device checks.
            // The conversation lives in this entry's ViewModel, so closing the screen forgets it (#353 AC6).
            composable<AskSous>(deepLinks = debugDeepLinks<AskSous>(ASK_SOUS_DEEP_LINK)) { entry ->
                AskSousScreen(
                    onClose = dropUnlessResumed { navController.popBackStack() },
                    onOpenSettings = dropUnlessResumed { navController.navigate(Settings) },
                    onOpenRecipe = { id -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) navController.openRecipe(id) },
                    onOpenRecipeForm = { token -> navController.navigate(RecipeForm(importToken = token)) },
                    onComposeMeal = { cuisineId ->
                        if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) navController.navigate(ComposeMeal(cuisineId = cuisineId))
                    },
                )
            }
            // Reached from Settings; debug builds also open it by deep link for device checks.
            composable<CuisinesAndTags>(deepLinks = debugDeepLinks<CuisinesAndTags>(CUISINES_AND_TAGS_DEEP_LINK)) {
                CuisinesAndTagsScreen(onBack = dropUnlessResumed { navController.popBackStack() })
            }
        }
    }
}

@Composable
private fun SousBottomBar(currentDestination: NavDestination?, onSelect: (TopLevelTab) -> Unit) {
    NavigationBar {
        TopLevelTab.entries.forEach { tab ->
            val label = stringResource(tab.label)
            NavigationBarItem(
                selected = currentDestination.isIn(tab),
                onClick = { onSelect(tab) },
                icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                label = { Text(label) },
            )
        }
    }
}

/** Opens Settings in debug builds: `adb shell am start -a android.intent.action.VIEW -d sous://settings`. */
internal const val SETTINGS_DEEP_LINK = "sous://settings"

/** Opens Stats in debug builds: `adb shell am start -a android.intent.action.VIEW -d sous://stats`. */
internal const val STATS_DEEP_LINK = "sous://stats"

/** Opens Ask Sous in debug builds: `adb shell am start -a android.intent.action.VIEW -d sous://ask-sous`. */
internal const val ASK_SOUS_DEEP_LINK = "sous://ask-sous"

/** Opens Cuisines & tags in debug builds: `adb shell am start -a android.intent.action.VIEW -d sous://cuisines-tags`. */
internal const val CUISINES_AND_TAGS_DEEP_LINK = "sous://cuisines-tags"

/**
 * Opens the Mark as cooked review in debug builds: `adb shell am start -a android.intent.action.VIEW
 * -d "sous://mark-cooked?recipeId=<id>&portions=<n>"` (or `?mealId=<id>` for a planned meal).
 */
internal const val MARK_COOKED_DEEP_LINK = "sous://mark-cooked"

/**
 * Opens cook mode in debug builds: `adb shell am start -a android.intent.action.VIEW -d
 * "sous://cook?recipeId=<id>&portions=<n>"` (or `?mealId=<id>` for a planned meal).
 */
internal const val COOK_MODE_DEEP_LINK = "sous://cook"

/**
 * Opens a recipe in debug builds: `adb shell am start -a android.intent.action.VIEW -d
 * "sous://recipe/<recipeId>"`, or `"sous://recipe/<recipeId>?mealId=<id>"` as opened from a planned meal.
 */
internal const val RECIPE_DETAIL_DEEP_LINK = "sous://recipe"

/**
 * Opens the library searched by ingredient: `adb shell am start -a android.intent.action.VIEW -d
 * sous://recipes-using/<ingredientId>`.
 */
internal const val RECIPES_USING_DEEP_LINK = "sous://recipes-using"

/**
 * Opens Compose a meal in debug builds: `adb shell am start -a android.intent.action.VIEW -d
 * "sous://compose-meal"`, optionally with `?cuisineId=<id>`, `mainId=<id>`, and `date=<yyyy-mm-dd>&mealType=<LUNCH|DINNER>`.
 */
internal const val COMPOSE_MEAL_DEEP_LINK = "sous://compose-meal"

/** Opens the digest screen in debug builds: `adb shell am start -a android.intent.action.VIEW -d sous://digest`. */
internal const val DIGEST_DEEP_LINK = "sous://digest"

/**
 * [basePath] as a deep link in debug builds only. Release builds get none, so an intent sent to the
 * exported launcher activity can't open the route. (The intent filter is in the debug manifest.)
 */
private inline fun <reified T : Any> debugDeepLinks(basePath: String): List<NavDeepLink> =
    if (BuildConfig.DEBUG) listOf(navDeepLink<T>(basePath = basePath)) else emptyList()

private fun NavDestination?.isIn(tab: TopLevelTab): Boolean =
    this?.hierarchy?.any { it.hasRoute(tab.graph::class) } == true

internal fun NavDestination?.isTabHome(): Boolean =
    this != null && TopLevelTab.entries.any { hasRoute(it.home::class) }

/**
 * Switches to [tab]'s graph, saving the current tab's back stack and restoring the target's,
 * so each tab resumes where it was left.
 *
 * Pops up to Today's home rather than the graph's start destination, which is [Setup] (no longer
 * on the back stack) when the app opened on first launch.
 */
internal fun NavHostController.navigateToTab(tab: TopLevelTab) {
    navigate(tab.graph) {
        popUpTo<TodayHome> { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * Opens recipe [recipeId]'s detail from a screen that suggests it (Today); suggested for [slot], the
 * detail says why (#32 AC3).
 */
internal fun NavHostController.openRecipe(recipeId: Long, slot: SlotRef? = null) {
    navigate(if (slot == null) RecipeDetail(recipeId) else RecipeDetail(recipeId, slot))
}

/**
 * Opens the Mark as cooked review of recipe [recipeId] at [portions] over the current screen
 * (recipe detail, Today), starting with the [substitutes] chosen on the recipe view and cooking
 * the rub or marinade [seasoningId] chosen there and the [sides] with it. Confirming or closing it
 * returns there; the shell offers the undo.
 */
internal fun NavHostController.openMarkCooked(
    recipeId: Long,
    portions: Int,
    substitutes: Map<Long, Long?> = emptyMap(),
    seasoningId: Long? = null,
    sides: List<Long> = emptyList(),
) {
    val encoded = substitutes.takeIf { it.isNotEmpty() }?.let { RecipeDetailViewModel.encodeChosen(it) }
    navigate(
        MarkCooked(
            recipeId = recipeId,
            portions = portions,
            substitutes = encoded,
            seasoningId = seasoningId,
            sideRecipeIds = sides,
        ),
    )
}

/**
 * Goes on from a suggested meal saved (#399): Compose a meal with its main, sides and portions, to
 * cook now (Eat at, Start cooking); Add to plan's day and slot picker with them; or the recipe form
 * for one of its recipes.
 */
private fun NavController.openMealAction(action: MealAction) {
    when (action) {
        is MealAction.Cook -> navigate(ComposeMeal(mainId = action.mainId, cookNow = true, sideIds = action.sideIds, portions = action.portions))
        is MealAction.Plan -> navigate(AddToPlan(action.mainId, action.sideIds, action.portions))
        is MealAction.Edit -> navigate(RecipeForm(recipeId = action.recipeId))
    }
}

/**
 * Leaves the Mark as cooked review once it's done, and the [ComposeMeal] it was opened from (straight,
 * or through cook mode) with it: the meal is cooked, so composing it is over.
 */
private fun NavHostController.popMarkCooked() {
    val below = previousBackStackEntry
    if (below != null && below.destination.hasRoute<ComposeMeal>()) {
        popBackStack<ComposeMeal>(inclusive = true)
    } else {
        popBackStack()
    }
}

/**
 * Cook mode for a composed meal (#34 AC6, #47 AC5): its main, sides, rub or marinade and each
 * side's seasoning, glaze or dressing (#364) at its portions, off-plan, to eat at [eatAt] (#394)
 * when one was chosen.
 */
internal fun ComposedMeal.toCookMode(eatAt: Instant? = null) = CookMode(
    recipeId = mainId,
    portions = portions,
    seasoningId = seasoningId,
    sideRecipeIds = sideIds,
    sideSeasoningIds = sideSeasoningList(),
    eatAt = eatAt?.toEpochMilli(),
)

/** The Mark as cooked review of a composed meal, as [toCookMode]'s Done opens it. */
internal fun ComposedMeal.toMarkCooked() = MarkCooked(
    recipeId = mainId,
    portions = portions,
    seasoningId = seasoningId,
    sideRecipeIds = sideIds,
    sideSeasoningIds = sideSeasoningList(),
)

/** The cook mode a timer started from this route opens again. */
fun CookMode.toTimerTarget() = CookTimerTarget(
    recipeId = recipeId,
    mealId = mealId,
    portions = portions,
    substitutes = substitutes?.toList(),
    seasoningId = seasoningId,
    sideRecipeIds = sideRecipeIds,
    sideSeasoningIds = sideSeasoningIds,
    eatAt = eatAt,
)

internal fun CookTimerTarget.toCookMode() = CookMode(
    recipeId = recipeId,
    mealId = mealId,
    portions = portions,
    substitutes = substitutes?.toLongArray(),
    seasoningId = seasoningId,
    sideRecipeIds = sideRecipeIds,
    sideSeasoningIds = sideSeasoningIds,
    eatAt = eatAt,
)

/**
 * Opens cook mode for recipe [recipeId] off-plan at [portions] over the current screen (recipe
 * detail), with the [substitutes] and the rub or marinade [seasoningId] chosen there, as
 * [openMarkCooked] starts the review. Finishing replaces it with that review; Back returns there.
 */
internal fun NavHostController.openCookMode(
    recipeId: Long,
    portions: Int,
    substitutes: Map<Long, Long?> = emptyMap(),
    seasoningId: Long? = null,
) {
    val encoded = substitutes.takeIf { it.isNotEmpty() }?.let { RecipeDetailViewModel.encodeChosen(it) }
    navigate(CookMode(recipeId = recipeId, portions = portions, substitutes = encoded, seasoningId = seasoningId))
}

/**
 * Opens the recipes that use ingredient [ingredientId] over the current screen (Kitchen item
 * detail, Use soon); Back returns to it. The Recipes tab's own search and filters are untouched.
 */
internal fun NavHostController.openRecipesUsing(ingredientId: Long) {
    navigate(RecipesUsing(ingredientId))
}

/** Whether first-launch setup is on the back stack: its welcome, or Bulk add opened from it. */
private fun NavHostController.inSetup(): Boolean = runCatching { getBackStackEntry<Setup>() }.isSuccess

/** Replaces the first-launch welcome with Today, the normal start. */
private fun NavHostController.leaveSetup() {
    navigate(TodayGraph) {
        popUpTo<Setup> { inclusive = true }
    }
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Light", uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun SousNavHostPreview() {
    SousTheme {
        SousNavHost()
    }
}
