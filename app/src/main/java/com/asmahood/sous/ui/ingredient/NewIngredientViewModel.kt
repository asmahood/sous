package com.asmahood.sous.ui.ingredient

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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
                pantryDays = category.defaultPantryDays?.toString().orEmpty(),
                fridgeDays = category.defaultFridgeDays?.toString().orEmpty(),
                freezerDays = category.defaultFreezerDays?.toString().orEmpty(),
            ),
        )
    }

    fun onTrackingModeChange(mode: TrackingMode) = updateForm(uiState.form.copy(trackingMode = mode))

    fun onBaseUnitChange(unit: BaseUnit) = updateForm(uiState.form.copy(baseUnit = unit))

    fun onEachUnitNameChange(name: String) = updateForm(uiState.form.copy(eachUnitName = name))

    /** Sets [location]'s shelf life; anything but digits is dropped, up to [MAX_DAYS_DIGITS]. */
    fun onDaysChange(location: Location, text: String) {
        val digits = text.filter { it.isDigit() }.take(MAX_DAYS_DIGITS)
        updateForm(uiState.form.withDaysText(location, digits))
    }

    fun save() {
        val state = uiState
        if (!state.canSave) return
        val category = state.category ?: return
        uiState = state.copy(isSaving = true)
        viewModelScope.launch {
            val result = repository.addIngredient(state.form.toIngredient(category))
            uiState = when (result) {
                is AddIngredientResult.Added ->
                    uiState.copy(isSaving = false, result = NewIngredientResult.Saved(result.id))
                is AddIngredientResult.Duplicate -> uiState.copy(isSaving = false, duplicate = result.duplicate)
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
        const val MAX_DAYS_DIGITS = 4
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
    pantryDays = days(Location.PANTRY),
    fridgeDays = days(Location.FRIDGE),
    freezerDays = days(Location.FREEZER),
    usualLocation = usualLocation(category.defaultLocation),
)

private fun NewIngredientForm.usualLocation(default: Location): Location =
    if (days(default) != null) {
        default
    } else {
        listOf(Location.FRIDGE, Location.PANTRY, Location.FREEZER).firstOrNull { days(it) != null } ?: default
    }
