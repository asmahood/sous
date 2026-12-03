package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.catalog.AddIngredientResult
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.engine.catalog.newIngredient
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Adds a custom ingredient. The name comes pre-filled from the route (the text a picker searched
 * for); picking a category fills tracking, unit and shelf lives from its defaults. The name is
 * checked for duplicates as it is typed.
 */
@HiltViewModel
class NewIngredientViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CatalogRepository,
) : ViewModel() {

    private val initialForm = NewIngredientForm(name = savedStateHandle.get<String>(NAME_ARG).orEmpty())

    /** Compose state, so text fields update synchronously while typing. */
    var uiState by mutableStateOf(NewIngredientUiState(form = initialForm))
        private set

    private val _saveFailures = Channel<Unit>(Channel.BUFFERED)

    /** Emits when a save fails in the database; the screen says so and the form stays as it was. */
    val saveFailures: Flow<Unit> = _saveFailures.receiveAsFlow()

    /** The name as typed, for the debounced duplicate check. */
    private val names = MutableStateFlow(initialForm.name)

    init {
        viewModelScope.launch {
            repository.observeCatalog().collect { groups ->
                uiState = uiState.copy(categories = groups.map { it.category })
            }
        }
        viewModelScope.launch {
            names.map { it.trim() }.distinctUntilChanged().collectLatest { name ->
                if (name.isEmpty()) return@collectLatest
                delay(DUPLICATE_CHECK_DELAY_MILLIS)
                val duplicate = repository.findDuplicate(name)
                if (uiState.form.name.trim() == name) uiState = uiState.copy(duplicate = duplicate)
            }
        }
    }

    fun onNameChange(name: String) {
        val nameChanged = name.trim() != uiState.form.name.trim()
        updateForm(uiState.form.copy(name = name))
        // The warning was for the old name; the check for the new one follows shortly.
        if (nameChanged) uiState = uiState.copy(duplicate = null)
        names.value = name
    }

    /** Picks [categoryId] and fills tracking, unit and shelf lives from its defaults, replacing edits. */
    fun onCategorySelected(categoryId: Long) {
        val category = uiState.categories.find { it.id == categoryId } ?: return
        val form = uiState.form
        updateForm(
            form.copy(
                categoryId = category.id,
                trackingMode = category.defaultTrackingMode,
                baseUnit = category.defaultBaseUnit,
                eachUnitName = form.eachUnitName.takeIf { form.baseUnit == category.defaultBaseUnit }.orEmpty(),
                pantryDays = category.defaultPantryDays,
                fridgeDays = category.defaultFridgeDays,
                freezerDays = category.defaultFreezerDays,
            ),
        )
    }

    fun onTrackingModeChange(mode: TrackingMode) = updateForm(uiState.form.copy(trackingMode = mode))

    fun onBaseUnitChange(unit: BaseUnit) = updateForm(uiState.form.copy(baseUnit = unit))

    fun onEachUnitNameChange(name: String) = updateForm(uiState.form.copy(eachUnitName = name))

    /** Sets [location]'s shelf life in days; null means it isn't stored there. */
    fun onShelfLifeChange(location: Location, days: Int?) {
        require(days == null || days > 0) { "shelf life must be at least a day, was $days" }
        updateForm(uiState.form.withShelfLife(location, days))
    }

    fun save() {
        val state = uiState
        if (!state.canSave) return
        val category = state.category ?: return
        uiState = state.copy(isSaving = true)
        viewModelScope.launch {
            try {
                uiState = when (val result = repository.addIngredient(state.form.toIngredient(category))) {
                    is AddIngredientResult.Added -> uiState.copy(result = NewIngredientResult.Saved(result.id))
                    is AddIngredientResult.Duplicate -> uiState.copy(duplicate = result.duplicate)
                }
            } catch (e: SQLiteException) {
                // Nothing was saved; the form stays as entered so the user can try again.
                _saveFailures.send(Unit)
            } finally {
                uiState = uiState.copy(isSaving = false)
            }
        }
    }

    /** Finishes with the existing ingredient the name duplicates instead of adding a new one. */
    fun useExisting() {
        val duplicate = uiState.duplicate ?: return
        if (uiState.result != null) return
        uiState = uiState.copy(result = NewIngredientResult.UseExisting(duplicate.ingredient.id))
    }

    private fun updateForm(form: NewIngredientForm) {
        uiState = uiState.copy(form = form, isDirty = form != initialForm)
    }

    companion object {
        /** The [com.asmahood.sous.ui.navigation.NewIngredient] route's argument. */
        const val NAME_ARG = "name"
        const val DUPLICATE_CHECK_DELAY_MILLIS = 300L
    }
}

/**
 * The ingredient to save: [category]'s defaults overlaid with the form. The usual location stays
 * the category's unless the form blanks that location's shelf life; it then moves to the first
 * location that still has one (fridge, pantry, freezer).
 */
internal fun NewIngredientForm.toIngredient(category: Category) = category.newIngredient(name.trim()).copy(
    trackingMode = trackingMode,
    baseUnit = baseUnit,
    eachUnitName = eachUnitName.trim().takeIf { baseUnit == BaseUnit.EACH && it.isNotEmpty() },
    pantryDays = pantryDays,
    fridgeDays = fridgeDays,
    freezerDays = freezerDays,
    usualLocation = usualLocation(category.defaultLocation),
)

private fun NewIngredientForm.usualLocation(default: Location): Location =
    if (shelfLifeDays(default) != null) {
        default
    } else {
        listOf(Location.FRIDGE, Location.PANTRY, Location.FREEZER).firstOrNull { shelfLifeDays(it) != null } ?: default
    }
