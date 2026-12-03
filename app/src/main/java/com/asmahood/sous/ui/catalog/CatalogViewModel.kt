package com.asmahood.sous.ui.catalog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.ui.ingredient.offersNewIngredient
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Browses and searches the ingredient catalog. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CatalogViewModel @Inject constructor(
    repository: CatalogRepository,
) : ViewModel() {

    /**
     * The search field's text. Held as Compose state so the field updates synchronously while
     * typing; [queryFlow] feeds the same text to the search.
     */
    var query by mutableStateOf("")
        private set

    private val queryFlow = MutableStateFlow("")
    private val selectedCategoryId = MutableStateFlow<Long?>(null)

    /** Search matches for the trimmed query, paired with it; null when the query is blank. */
    private val searchResults = queryFlow
        .map { it.trim() }
        .distinctUntilChanged()
        .flatMapLatest { q ->
            if (q.isEmpty()) flowOf(null) else repository.search(q).map { q to it }
        }

    val uiState: StateFlow<CatalogUiState> = combine(
        repository.observeCatalog(),
        repository.observeAliases(),
        selectedCategoryId,
        searchResults,
    ) { catalog, aliases, categoryId, search ->
        fun Ingredient.row() = toRow(aliases[id].orEmpty())

        val content = if (search == null) {
            CatalogContent.Browse(
                catalog
                    .filter { categoryId == null || it.category.id == categoryId }
                    .filter { it.ingredients.isNotEmpty() }
                    .map { group ->
                        CatalogSection(group.category.id, group.category.name, group.ingredients.map { it.row() })
                    },
            )
        } else {
            val (q, matches) = search
            CatalogContent.Results(
                query = q,
                rows = matches.filter { categoryId == null || it.categoryId == categoryId }.map { it.row() },
                // Against every match, not just the filtered ones: adding a name another category
                // already has would only hit the duplicate warning.
                offerNewIngredient = offersNewIngredient(q, matches.flatMap { listOf(it.name) + aliases[it.id].orEmpty() }),
            )
        }
        CatalogUiState(
            isLoaded = true,
            categories = catalog.map { it.category.toFilter() },
            selectedCategoryId = categoryId,
            content = content,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), CatalogUiState())

    fun onQueryChange(text: String) {
        query = text
        queryFlow.value = text
    }

    /** Selects [categoryId]'s filter chip, or clears the filter when it is already selected or null. */
    fun onCategorySelected(categoryId: Long?) {
        selectedCategoryId.value = if (categoryId == selectedCategoryId.value) null else categoryId
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
