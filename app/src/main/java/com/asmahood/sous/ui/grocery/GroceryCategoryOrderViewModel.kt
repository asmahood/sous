package com.asmahood.sous.ui.grocery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.grocery.GroceryRepository
import com.asmahood.sous.engine.model.Category
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One category on the reorder screen. */
data class CategoryOrderRow(val id: Long, val name: String)

/** The grocery categories in store order; [isDefault] when that is the catalog's own order. */
data class CategoryOrderUiState(
    val isLoaded: Boolean = false,
    val rows: List<CategoryOrderRow> = emptyList(),
    val isDefault: Boolean = true,
)

/**
 * Reorder categories (#27 AC2): the grocery categories in store order, moved by dragging or by
 * Move up / Move down, saved as they change. The Grocery tab follows the saved order.
 *
 * A drag moves rows in a local draft ([onDragMove]) and saves once, on [onDragEnd]. The draft
 * stays on screen until the saved order comes back, so the rows don't jump back for a frame.
 */
@HiltViewModel
class GroceryCategoryOrderViewModel @Inject constructor(
    private val grocery: GroceryRepository,
) : ViewModel() {

    /** The order being dragged (and saved), until the repository reports it. */
    private val draft = MutableStateFlow<List<Long>?>(null)

    private var saved: List<Category> = emptyList()

    private val order = grocery.observeCategoryOrder().onEach { categories ->
        saved = categories
        if (draft.value == categories.map { it.id }) draft.value = null
    }

    val uiState: StateFlow<CategoryOrderUiState> =
        combine(order, draft) { categories, draftIds ->
            CategoryOrderUiState(
                isLoaded = true,
                rows = arrange(categories, draftIds).map { CategoryOrderRow(it.id, it.name) },
                isDefault = categories == catalogOrder(categories),
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), CategoryOrderUiState())

    private val currentIds: List<Long> get() = draft.value ?: saved.map { it.id }

    /**
     * Moves category [id] [step] places (negative is up) while it is dragged; nothing is saved
     * until [onDragEnd]. Relative, so a drag event that arrives before the screen has the last
     * move still lands in the right place.
     */
    fun onDragMove(id: Long, step: Int) {
        val ids = currentIds
        draft.value = ids.moved(id, ids.indexOf(id) + step) ?: return
    }

    /** Saves the dragged order, if the drag changed it. */
    fun onDragEnd() {
        val ids = draft.value ?: return
        if (ids == saved.map { it.id }) {
            draft.value = null
            return
        }
        viewModelScope.launch { grocery.setCategoryOrder(ids) }
    }

    /** Moves category [id] one place up and saves (Move up). */
    fun onMoveUp(id: Long) = moveBy(id, -1)

    /** Moves category [id] one place down and saves (Move down). */
    fun onMoveDown(id: Long) = moveBy(id, 1)

    /** Goes back to the catalog's order. */
    fun onReset() {
        draft.value = null
        viewModelScope.launch { grocery.resetCategoryOrder() }
    }

    private fun moveBy(id: Long, step: Int) {
        val ids = currentIds
        val ordered = ids.moved(id, ids.indexOf(id) + step) ?: return
        draft.update { ordered }
        viewModelScope.launch { grocery.setCategoryOrder(ordered) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** [categories] in [draftIds] order, any the draft doesn't name after it. */
        fun arrange(categories: List<Category>, draftIds: List<Long>?): List<Category> {
            if (draftIds == null) return categories
            val byId = categories.associateBy { it.id }
            val inDraft = draftIds.mapNotNull { byId[it] }
            return inDraft + categories.filter { it.id !in draftIds }
        }

        fun catalogOrder(categories: List<Category>) = categories.sortedWith(compareBy({ it.sortOrder }, { it.id }))
    }
}

/** This list with [id] moved to [toIndex], or null when [id] is missing or [toIndex] is out of range or unchanged. */
internal fun List<Long>.moved(id: Long, toIndex: Int): List<Long>? {
    val from = indexOf(id)
    if (from < 0 || toIndex !in indices || toIndex == from) return null
    return toMutableList().apply { add(toIndex, removeAt(from)) }
}
