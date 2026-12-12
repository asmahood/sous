package com.asmahood.sous.ui.cook

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import com.asmahood.sous.R
import com.asmahood.sous.engine.cook.CookStep
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.ui.navigation.MarkCooked
import com.asmahood.sous.ui.recipes.DetailLine
import com.asmahood.sous.ui.recipes.LineStatusView
import com.asmahood.sous.ui.recipes.SubstituteOptionView
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Cook mode (#47 AC1, AC2, AC3, AC7), full screen with the system bars hidden and the screen kept
 * on: the ingredient checklist, then the steps one page each. Done on the last step opens the Mark
 * cooked review ([onDone], given the route to open); [onClose] leaves, and runs by itself when the
 * recipe or meal is gone.
 */
@Composable
fun CookModeScreen(
    onClose: () -> Unit,
    onDone: (MarkCooked) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CookModeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnClose by rememberUpdatedState(onClose)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state is CookModeUiState.Gone) {
        if (state !is CookModeUiState.Gone) return@LaunchedEffect
        lifecycle.withResumed {}
        currentOnClose()
    }
    CookModeScreen(
        state = state,
        actions = CookModeActions(
            onClose = onClose,
            onTickedChange = viewModel::onTickedChange,
            onPageChange = viewModel::onPageChange,
            onDone = { onDone(viewModel.markCookedRoute()) },
        ),
        modifier = modifier,
    )
}

internal data class CookModeActions(
    val onClose: () -> Unit = {},
    /** Line [Long] is ticked off the checklist (true) or back on (false). */
    val onTickedChange: (Long, Boolean) -> Unit = { _, _ -> },
    /** The tab in view settled on page [Int]: 0 is the checklist, n is step n. */
    val onPageChange: (Int) -> Unit = {},
    /** Done on the last step: open the Mark cooked review. */
    val onDone: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CookModeScreen(
    state: CookModeUiState,
    actions: CookModeActions,
    modifier: Modifier = Modifier,
) {
    KeepScreenOnFullScreen()
    val loaded = state as? CookModeUiState.Loaded
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    if (loaded != null) {
                        Column {
                            Text(
                                loaded.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(
                                pluralStringResource(R.plurals.cook_mode_portions, loaded.portions, loaded.portions),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = actions.onClose) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cook_mode_close))
                    }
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
        val tab = loaded.tabs[loaded.tab]
        // A tab of its own pager: each dish keeps its page (#301 adds the switcher).
        key(tab.recipeId) {
            CookTabPager(tab, loaded.ticked, actions, Modifier.padding(innerPadding))
        }
    }
}

@Composable
private fun CookTabPager(tab: CookModeTab, ticked: Set<Long>, actions: CookModeActions, modifier: Modifier = Modifier) {
    val pagerState = rememberPagerState(initialPage = tab.page) { tab.pageCount }
    val currentOnPageChange by rememberUpdatedState(actions.onPageChange)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.distinctUntilChanged().collect { currentOnPageChange(it) }
    }
    Column(modifier.fillMaxSize()) {
        HorizontalPager(state = pagerState, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
            if (page == 0) {
                Checklist(tab.lines, ticked, actions.onTickedChange)
            } else {
                StepPage(number = page, count = tab.steps.size, step = tab.steps[page - 1])
            }
        }
        PagerButtons(pagerState, actions.onDone)
    }
}

@Composable
private fun Checklist(lines: List<DetailLine>, ticked: Set<Long>, onTickedChange: (Long, Boolean) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), modifier = Modifier.fillMaxSize()) {
        item(key = "heading") {
            Column(Modifier.padding(bottom = 8.dp)) {
                Text(
                    stringResource(R.string.cook_mode_ingredients),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    stringResource(R.string.cook_mode_ingredients_hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (lines.isEmpty()) {
            item(key = "empty") {
                Text(stringResource(R.string.cook_mode_no_ingredients), style = LargeBody, modifier = Modifier.padding(vertical = 12.dp))
            }
        }
        items(lines, key = { it.lineId }) { line ->
            ChecklistRow(line, checked = line.lineId in ticked, onCheckedChange = { onTickedChange(line.lineId, it) })
        }
    }
}

@Composable
private fun ChecklistRow(line: DetailLine, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val textColor = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(line.text, style = LargeBody, color = textColor)
            (line.status as? LineStatusView.Substitute)?.option?.let { option ->
                Text(
                    substituteText(option),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                option.note?.let { note ->
                    Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** "Use onion instead · 1 onion", worded as the recipe view words it. */
@Composable
private fun substituteText(option: SubstituteOptionView): String {
    val use = stringResource(R.string.recipe_status_substitute, option.names)
    return option.amounts?.let { "$use · $it" } ?: use
}

@Composable
private fun StepPage(number: Int, count: Int, step: CookStep) {
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Text(
            stringResource(R.string.cook_mode_step_of, number, count),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        val text = when (step) {
            is CookStep.Text -> step.text
            is CookStep.UseMadeAhead -> stringResource(R.string.cook_mode_use_made_ahead)
            is CookStep.NoSteps -> stringResource(R.string.cook_mode_no_steps)
        }
        Text(text, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun PagerButtons(pagerState: PagerState, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val page = pagerState.currentPage
    val last = page == pagerState.pageCount - 1
    Surface(tonalElevation = 3.dp) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
        ) {
            if (page > 0) {
                OutlinedButton(
                    onClick = { scope.launch { pagerState.animateScrollToPage(page - 1) } },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.cook_mode_back), style = MaterialTheme.typography.titleMedium)
                }
            }
            Button(
                onClick = { if (last) onDone() else scope.launch { pagerState.animateScrollToPage(page + 1) } },
                modifier = Modifier.weight(1f),
            ) {
                val label = when {
                    last -> R.string.cook_mode_done
                    page == 0 -> R.string.cook_mode_start_steps
                    else -> R.string.cook_mode_next
                }
                Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/**
 * Keeps the screen on and hides the system bars (a swipe from the edge shows them for a moment)
 * while in composition; both are restored when it leaves.
 */
@Composable
private fun KeepScreenOnFullScreen() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        val controller = view.context.findActivity()?.window?.let { WindowCompat.getInsetsController(it, view) }
        val behavior = controller?.systemBarsBehavior
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            view.keepScreenOn = false
            controller?.show(WindowInsetsCompat.Type.systemBars())
            behavior?.let { controller.systemBarsBehavior = it }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Checklist lines, large enough to read at arm's length. */
private val LargeBody
    @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp)

@Preview(showBackground = true)
@Composable
private fun CookModeScreenPreview() {
    SousTheme {
        CookModeScreen(
            state = CookModeUiState.Loaded(
                title = "Garlic chicken",
                portions = 2,
                tabs = listOf(
                    CookModeTab(
                        recipeId = 1,
                        name = "Garlic chicken",
                        role = DishRole.MAIN,
                        lines = emptyList(),
                        steps = listOf(CookStep.Text(1, "Roast for 40 minutes.", emptyList())),
                        seasonings = emptyMap(),
                        latestNote = null,
                        page = 1,
                    ),
                ),
                tab = 0,
                ticked = emptySet(),
            ),
            actions = CookModeActions(),
        )
    }
}
