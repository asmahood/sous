package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.substitution.NamedAmount
import com.asmahood.sous.data.substitution.SaveSubstitutionResult
import com.asmahood.sous.data.substitution.SubstitutionRepository
import com.asmahood.sous.data.substitution.problems
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.ui.grocery.amountFieldText
import com.asmahood.sous.ui.grocery.unitChoicesWith
import com.asmahood.sous.ui.kitchen.addItemUnits
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import com.asmahood.sous.ui.navigation.SubstitutionForm as SubstitutionFormRoute

/**
 * Adds a substitution for an ingredient, or edits one listed on its screen. The ingredient replaced
 * is fixed; its amount starts at 1 of its base unit. Parts are picked from the catalog, each
 * starting at 1 of its base unit. Problems show once Save is tried.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SubstitutionFormViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val catalog: CatalogRepository,
    private val substitutions: SubstitutionRepository,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<SubstitutionFormRoute>()

    /** Compose state, so text fields update synchronously while typing. */
    var uiState: SubstitutionFormUiState by mutableStateOf(SubstitutionFormUiState.Loading)
        private set

    private val _messages = Channel<SubstitutionFormMessage>(Channel.BUFFERED)
    val messages: Flow<SubstitutionFormMessage> = _messages.receiveAsFlow()

    /** The form as it opened, for [SubstitutionFormUiState.Loaded.isDirty]. */
    private var initialFields: SubstitutionFormFields? = null

    private var nextPartKey = 1L
    private val pickerQuery = MutableStateFlow("")
    private var pickerJob: Job? = null

    /** "Add as a new ingredient" was chosen in the picker; the new ingredient becomes a part. */
    private var awaitingNewIngredient = false

    private val loaded: SubstitutionFormUiState.Loaded? get() = uiState as? SubstitutionFormUiState.Loaded

    init {
        viewModelScope.launch { uiState = load() ?: SubstitutionFormUiState.Gone }
    }

    private suspend fun load(): SubstitutionFormUiState.Loaded? {
        val id = route.substitutionId
        val state = if (id == null) {
            val original = field(route.ingredientId, key = 0, amount = 1.0, storedUnit = null) ?: return null
            SubstitutionFormUiState.Loaded(fields = SubstitutionFormFields(original))
        } else {
            val shown = substitutions.observeFor(route.ingredientId).first().substitutions
                .firstOrNull { it.id == id } ?: return null
            // A two-way one listed from its part's side: back the way it's stored, so it saves that way.
            val (original, parts) = if (shown.reversed) {
                shown.parts.single() to listOf(shown.original)
            } else {
                shown.original to shown.parts
            }
            SubstitutionFormUiState.Loaded(
                fields = SubstitutionFormFields(
                    original = field(original, key = 0) ?: return null,
                    parts = parts.map { field(it, key = nextPartKey++) ?: return null },
                    note = shown.note.orEmpty(),
                    twoWay = shown.twoWay,
                ),
                isEdit = true,
                showSeedWarning = shown.source == SubstitutionSource.SEED,
            )
        }
        initialFields = state.fields
        return state
    }

    private suspend fun field(amount: NamedAmount, key: Long): SubstitutionAmountField? =
        field(amount.ingredientId, key, amount.amount, amount.unit)

    /**
     * A field for [amount] of [ingredientId] in [storedUnit], or in its base unit when that's null;
     * null if the ingredient no longer exists.
     */
    private suspend fun field(ingredientId: Long, key: Long, amount: Double, storedUnit: String?): SubstitutionAmountField? {
        val detail = catalog.observeIngredient(ingredientId).first() ?: return null
        val choices = addItemUnits(detail.ingredient, detail.units)
        val (unit, units) = when {
            storedUnit == null -> choices.firstOrNull() to choices
            else -> {
                // A stored "each" is a plain count (null) where the choices offer one.
                val wanted = UnitNames.normalise(storedUnit)
                val match = choices.firstOrNull { UnitNames.normalise(it ?: UnitConverter.PLAIN_COUNT_UNIT) == wanted }
                if (match != null || (null in choices && wanted == UnitConverter.PLAIN_COUNT_UNIT)) {
                    match to choices
                } else {
                    storedUnit to unitChoicesWith(choices, storedUnit)
                }
            }
        }
        return SubstitutionAmountField(
            key = key,
            ingredientId = ingredientId,
            name = detail.ingredient.name,
            amount = amountFieldText(amount),
            unit = unit,
            units = units,
        )
    }

    // ---- Fields ------------------------------------------------------------------------------

    fun onOriginalAmountChange(text: String) = updateFields { it.copy(original = it.original.copy(amount = text)) }

    fun onOriginalUnitChange(unit: String?) = updateFields { it.copy(original = it.original.copy(unit = unit)) }

    fun onPartAmountChange(key: Long, text: String) = updatePart(key) { it.copy(amount = text) }

    fun onPartUnitChange(key: Long, unit: String?) = updatePart(key) { it.copy(unit = unit) }

    fun onRemovePart(key: Long) = updateFields { fields -> fields.copy(parts = fields.parts.filterNot { it.key == key }) }

    fun onNoteChange(note: String) = updateFields { it.copy(note = note) }

    fun onTwoWayChange(twoWay: Boolean) = updateFields { if (it.twoWayAvailable) it.copy(twoWay = twoWay) else it }

    private fun updatePart(key: Long, change: (SubstitutionAmountField) -> SubstitutionAmountField) = updateFields { fields ->
        fields.copy(parts = fields.parts.map { if (it.key == key) change(it) else it })
    }

    private fun updateFields(change: (SubstitutionFormFields) -> SubstitutionFormFields) {
        val state = loaded ?: return
        if (state.saved) return
        val fields = change(state.fields)
        uiState = state.copy(fields = fields, isDirty = fields != initialFields)
    }

    /** Adds [ingredientId] as a part, at 1 of its base unit. Two-way goes off with a second part. */
    private fun addPart(ingredientId: Long) {
        val state = loaded ?: return
        if (ingredientId == state.fields.original.ingredientId || state.fields.parts.any { it.ingredientId == ingredientId }) return
        val key = nextPartKey++
        viewModelScope.launch {
            val part = field(ingredientId, key, amount = 1.0, storedUnit = null) ?: return@launch
            updateFields { fields ->
                if (fields.parts.any { it.ingredientId == ingredientId }) {
                    fields
                } else {
                    val parts = fields.parts + part
                    fields.copy(parts = parts, twoWay = fields.twoWay && parts.size == 1)
                }
            }
        }
    }

    // ---- Picker ------------------------------------------------------------------------------

    fun onOpenPicker() {
        val state = loaded ?: return
        if (state.saved) return
        uiState = state.copy(picker = PartPickerState())
        pickerQuery.value = ""
        pickerJob?.cancel()
        pickerJob = viewModelScope.launch {
            val searches = pickerQuery.map { it.trim() }.distinctUntilChanged().flatMapLatest { q ->
                if (q.isEmpty()) flowOf(emptyList()) else catalog.search(q)
            }
            combine(searches, catalog.observeAliases(), catalog.observeCatalog()) { matches, aliases, groups ->
                val categories = groups.associate { it.category.id to it.category.name }
                matches.map { ingredient ->
                    IngredientPickerRow(
                        id = ingredient.id,
                        name = ingredient.name,
                        aliases = aliases[ingredient.id].orEmpty(),
                        detail = categories[ingredient.categoryId],
                    )
                }
            }.collect { rows ->
                val current = loaded ?: return@collect
                val picker = current.picker ?: return@collect
                // Not the ingredient replaced, nor one already listed.
                val taken = current.fields.parts.map { it.ingredientId }.toSet() + current.fields.original.ingredientId
                uiState = current.copy(picker = picker.copy(rows = rows.filterNot { it.id in taken }))
            }
        }
    }

    fun onPickerQueryChange(query: String) {
        val state = loaded ?: return
        val picker = state.picker ?: return
        uiState = state.copy(picker = picker.copy(query = query))
        pickerQuery.value = query
    }

    fun onPick(ingredientId: Long) {
        onDismissPicker()
        addPart(ingredientId)
    }

    fun onDismissPicker() {
        pickerJob?.cancel()
        pickerJob = null
        loaded?.let { uiState = it.copy(picker = null) }
    }

    /** "Add as a new ingredient": closes the picker; [onNewIngredient] adds it once New ingredient returns. */
    fun onAddNewIngredient() {
        awaitingNewIngredient = true
        onDismissPicker()
    }

    /** New ingredient returned [ingredientId] (a new one, or the existing one the name matched). */
    fun onNewIngredient(ingredientId: Long) {
        if (!awaitingNewIngredient) return
        awaitingNewIngredient = false
        addPart(ingredientId)
    }

    // ---- Save --------------------------------------------------------------------------------

    fun save() {
        val state = loaded ?: return
        if (!state.canSave) return
        val draft = state.fields.toDraft()
        if (state.fields.errors.any || draft == null || draft.problems().isNotEmpty()) {
            uiState = state.copy(showErrors = true)
            return
        }
        uiState = state.copy(isSaving = true, showErrors = true)
        viewModelScope.launch {
            try {
                val id = route.substitutionId
                val found = if (id == null) {
                    substitutions.create(draft)
                    true
                } else {
                    substitutions.update(id, draft) == SaveSubstitutionResult.Saved
                }
                uiState = if (found) {
                    loaded?.copy(saved = true, isSaving = false) ?: return@launch
                } else {
                    SubstitutionFormUiState.Gone
                }
            } catch (e: SQLiteException) {
                // Nothing was saved (e.g. an ingredient it uses was deleted); the form stays as entered.
                loaded?.let { uiState = it.copy(isSaving = false) }
                _messages.send(SubstitutionFormMessage.SaveFailed)
            }
        }
    }
}
