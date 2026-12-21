package com.asmahood.sous.ui.plan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.ui.navigation.AddMeal
import com.asmahood.sous.ui.theme.SousTheme
import java.time.Instant
import java.time.LocalDate

/**
 * Add to plan (#36 AC1), full screen: the day and slot for a recipe. [onAddMeal] opens Add meal for
 * the picked slot, pre-filled; [onGone] leaves when the recipe is gone.
 */
@Composable
fun AddToPlanScreen(
    onBack: () -> Unit,
    onAddMeal: (AddMeal) -> Unit,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AddToPlanViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnGone by rememberUpdatedState(onGone)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state is AddToPlanUiState.Gone) {
        if (state !is AddToPlanUiState.Gone) return@LaunchedEffect
        lifecycle.withResumed {}
        currentOnGone()
    }
    AddToPlanScreen(
        state = state,
        onBack = onBack,
        onPick = { slot -> viewModel.addMealFor(slot)?.let(onAddMeal) },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddToPlanScreen(
    state: AddToPlanUiState,
    onBack: () -> Unit,
    onPick: (SlotRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val loaded = state as? AddToPlanUiState.Loaded
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (loaded != null) stringResource(R.string.add_to_plan_title, loaded.recipeName) else "",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        if (loaded == null) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            SlotPickerList(
                days = loaded.days,
                today = loaded.today,
                onPick = onPick,
                modifier = Modifier.fillMaxSize().padding(innerPadding).navigationBarsPadding(),
            )
        }
    }
}

@PreviewLightDark
@Composable
private fun AddToPlanScreenPreview() {
    val today = LocalDate.of(2026, 12, 8)
    val meal = Meal(id = 1, status = MealStatus.PLANNED, portions = 4, createdAt = Instant.EPOCH)
    fun dish(name: String, role: DishRole) = MealDish(id = name.length.toLong(), mealId = 1, recipeId = null, recipeName = name, role = role)
    val entries = listOf(
        PlanEntry(PlanSlot(today, MealType.DINNER, SlotKind.COOK, 1), meal, listOf(dish("Garlic chicken", DishRole.MAIN), dish("Rice", DishRole.SIDE))),
        PlanEntry(PlanSlot(today.plusDays(1), MealType.LUNCH, SlotKind.LEFTOVERS, 1), meal, listOf(dish("Garlic chicken", DishRole.MAIN))),
        PlanEntry(PlanSlot(today.plusDays(2), MealType.DINNER, SlotKind.SKIP), null, emptyList()),
    )
    SousTheme {
        AddToPlanScreen(
            state = AddToPlanUiState.Loaded("Chili", RecipeType.MAIN, today, buildSlotChoices((0L until 7L).map(today::plusDays), entries)),
            onBack = {},
            onPick = {},
        )
    }
}
