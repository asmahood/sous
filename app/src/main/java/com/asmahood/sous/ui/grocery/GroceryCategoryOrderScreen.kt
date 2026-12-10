package com.asmahood.sous.ui.grocery

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Reorder categories (#27 AC2), opened from the Grocery tab's overflow. */
@Composable
fun GroceryCategoryOrderScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GroceryCategoryOrderViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    GroceryCategoryOrderContent(
        state = state,
        onBack = onBack,
        onDragMove = viewModel::onDragMove,
        onDragEnd = viewModel::onDragEnd,
        onMoveUp = viewModel::onMoveUp,
        onMoveDown = viewModel::onMoveDown,
        onReset = viewModel::onReset,
        modifier = modifier,
    )
}

/**
 * The categories in store order, each with a drag handle and Move up / Move down actions for
 * TalkBack. Reset to default (overflow) goes back to the catalog's order.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroceryCategoryOrderContent(
    state: CategoryOrderUiState,
    onBack: () -> Unit,
    onDragMove: (id: Long, step: Int) -> Unit,
    onDragEnd: () -> Unit,
    onMoveUp: (Long) -> Unit,
    onMoveDown: (Long) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.grocery_action_reorder_categories), modifier = Modifier.semantics { heading() })
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = { CategoryOrderOverflow(resetEnabled = !state.isDefault, onReset = onReset) },
            )
        },
    ) { padding ->
        if (!state.isLoaded) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.grocery_category_order_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
                CategoryRows(state.rows, onDragMove, onDragEnd, onMoveUp, onMoveDown)
            }
        }
    }
}

/**
 * The rows. The one being dragged follows the finger: as it passes halfway over a neighbour the
 * two swap and the offset drops by the neighbour's height, so the row stays under the finger.
 */
@Composable
private fun CategoryRows(
    rows: List<CategoryOrderRow>,
    onDragMove: (Long, Int) -> Unit,
    onDragEnd: () -> Unit,
    onMoveUp: (Long) -> Unit,
    onMoveDown: (Long) -> Unit,
) {
    val currentRows by rememberUpdatedState(rows)
    val currentOnDragMove by rememberUpdatedState(onDragMove)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Long, Int>() }
    val scope = rememberCoroutineScope()
    var settleJob by remember { mutableStateOf<Job?>(null) }
    val haptics = LocalHapticFeedback.current

    fun onDrag(id: Long, delta: Float) {
        dragOffset += delta
        val list = currentRows
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return
        val next = list.getOrNull(index + 1)
        val previous = list.getOrNull(index - 1)
        if (dragOffset > 0 && next != null) {
            val distance = heights[next.id] ?: return
            if (dragOffset > distance / 2f) {
                dragOffset -= distance
                currentOnDragMove(id, 1)
            }
        } else if (dragOffset < 0 && previous != null) {
            val distance = heights[previous.id] ?: return
            if (-dragOffset > distance / 2f) {
                dragOffset += distance
                currentOnDragMove(id, -1)
            }
        }
    }

    fun settle() {
        currentOnDragEnd()
        settleJob = scope.launch {
            animate(dragOffset, 0f) { value, _ -> dragOffset = value }
            draggingId = null
        }
    }

    rows.forEachIndexed { index, row ->
        key(row.id) {
            val dragging = row.id == draggingId
            CategoryRow(
                row = row,
                index = index,
                count = rows.size,
                dragging = dragging,
                onMoveUp = onMoveUp,
                onMoveDown = onMoveDown,
                modifier = Modifier
                    .onSizeChanged { heights[row.id] = it.height }
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { translationY = if (dragging) dragOffset else 0f },
                handleModifier = Modifier.pointerInput(row.id) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            settleJob?.cancel()
                            draggingId = row.id
                            dragOffset = 0f
                            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                        },
                        onDragEnd = ::settle,
                        onDragCancel = ::settle,
                        onVerticalDrag = { change, delta ->
                            change.consume()
                            onDrag(row.id, delta)
                        },
                    )
                },
            )
        }
    }
}

/** One category: its name and a drag handle; Move up / Move down for TalkBack. */
@Composable
private fun CategoryRow(
    row: CategoryOrderRow,
    index: Int,
    count: Int,
    dragging: Boolean,
    onMoveUp: (Long) -> Unit,
    onMoveDown: (Long) -> Unit,
    modifier: Modifier = Modifier,
    handleModifier: Modifier = Modifier,
) {
    val moveUp = stringResource(R.string.grocery_category_move_up)
    val moveDown = stringResource(R.string.grocery_category_move_down)
    val moveActions = buildList {
        if (index > 0) add(CustomAccessibilityAction(moveUp) { onMoveUp(row.id); true })
        if (index < count - 1) add(CustomAccessibilityAction(moveDown) { onMoveDown(row.id); true })
    }
    val lifted = if (dragging) {
        Modifier.shadow(6.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh)
    } else {
        Modifier.background(MaterialTheme.colorScheme.surface)
    }
    Column(modifier.then(lifted)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics(mergeDescendants = true) { customActions = moveActions }
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(row.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Box(handleModifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_drag_handle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!dragging) HorizontalDivider()
    }
}

@Composable
private fun CategoryOrderOverflow(resetEnabled: Boolean, onReset: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.grocery_action_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.grocery_category_order_reset)) },
                enabled = resetEnabled,
                onClick = {
                    open = false
                    onReset()
                },
            )
        }
    }
}

@PreviewLightDark
@Composable
private fun GroceryCategoryOrderPreview() {
    SousTheme {
        GroceryCategoryOrderContent(
            state = CategoryOrderUiState(
                isLoaded = true,
                rows = listOf("Produce", "Dairy & Eggs", "Meat & Poultry", "Frozen", "Other").mapIndexed { i, n ->
                    CategoryOrderRow(i.toLong(), n)
                },
                isDefault = false,
            ),
            onBack = {},
            onDragMove = { _, _ -> },
            onDragEnd = {},
            onMoveUp = {},
            onMoveDown = {},
            onReset = {},
        )
    }
}
