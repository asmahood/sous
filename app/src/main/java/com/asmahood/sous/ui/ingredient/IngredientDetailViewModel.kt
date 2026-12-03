package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.catalog.ResetIngredientResult
import com.asmahood.sous.data.catalog.StockCount
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.catalog.SourceBadge
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.asmahood.sous.ui.navigation.IngredientDetail as IngredientDetailRoute

/**
 * Views and edits one catalog ingredient. Edits are kept in an [IngredientForm] and saved
 * only by [onSave]; later changes to the stored ingredient don't overwrite them.
 */
@HiltViewModel
class IngredientDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CatalogRepository,
) : ViewModel() {

    private val ingredientId = savedStateHandle.toRoute<IngredientDetailRoute>().ingredientId

    /** The stored ingredient: null until loaded, then [Stored.Missing] or [Stored.Found]. */
    private sealed interface Stored {
        data object Missing : Stored

        data class Found(val detail: IngredientDetail) : Stored
    }

    private val stored = MutableStateFlow<Stored?>(null)

    /** The in-stock batches, oldest first; null until loaded. */
    private val stock = MutableStateFlow<List<InventoryItem>?>(null)

    private data class Editor(
        /** The form as loaded; what [form] is compared with. */
        val initial: IngredientForm,
        val form: IngredientForm,
        val dialog: DetailDialog? = null,
        val busy: Boolean = false,
    )

    private val editor = MutableStateFlow<Editor?>(null)

    private val _events = Channel<DetailEvent>(Channel.BUFFERED)
    val events: Flow<DetailEvent> = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            repository.observeIngredient(ingredientId).collect { detail ->
                stored.value = detail?.let(Stored::Found) ?: Stored.Missing
                if (detail != null && editor.value == null) loadForm(detail)
            }
        }
        viewModelScope.launch {
            repository.observeStock(ingredientId).collect { stock.value = it }
        }
    }

    private val categories = repository.observeCatalog().map { groups ->
        groups.map { CategoryOption(it.category.id, it.category.name) }
    }

    val uiState: StateFlow<IngredientDetailUiState> = combine(stored, editor, stock, categories) { stored, editor, stock, categories ->
        when {
            stored == null -> IngredientDetailUiState.Loading
            stored is Stored.Missing -> IngredientDetailUiState.NotFound
            // Edits that depend on stock (the tracking switch, saving it) wait until stock is known.
            editor == null || stock == null -> IngredientDetailUiState.Loading
            else -> loaded((stored as Stored.Found).detail, editor, categories)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), IngredientDetailUiState.Loading)

    private fun loaded(detail: IngredientDetail, editor: Editor, categories: List<CategoryOption>): IngredientDetailUiState.Loaded {
        val ingredient = detail.ingredient
        val form = editor.form
        val isDirty = form.differsFrom(editor.initial)
        // Saving a shelf-life change makes the source Custom.
        val shelfLifeBadge = if (form.shelfLifeDiffers(editor.initial)) SourceBadge.CUSTOM else ingredient.shelfLifeBadge()
        return IngredientDetailUiState.Loaded(
            name = ingredient.name,
            isEdited = ingredient.canResetToDefault,
            baseUnit = ingredient.baseUnit,
            eachUnitName = ingredient.eachUnitName,
            neverExpires = ingredient.neverExpires,
            categories = categories,
            form = form,
            shelfLifeBadge = shelfLifeBadge,
            isDirty = isDirty,
            canSave = isDirty && !form.keepStockedMinInvalid && !editor.busy,
            canReset = ingredient.canResetToDefault,
            isBusy = editor.busy,
            dialog = editor.dialog,
        )
    }

    private fun loadForm(detail: IngredientDetail) {
        val form = IngredientForm.from(detail)
        editor.value = Editor(initial = form, form = form)
    }

    private fun editForm(change: (IngredientForm) -> IngredientForm) {
        editor.update { it?.copy(form = change(it.form)) }
    }

    private fun setDialog(dialog: DetailDialog?) {
        editor.update { it?.copy(dialog = dialog) }
    }

    fun onCategoryChange(categoryId: Long) = editForm { it.copy(categoryId = categoryId) }

    fun onProteinChange(protein: Protein?) = editForm { it.copy(protein = protein) }

    fun onUsualLocationChange(location: Location) = editForm { it.copy(usualLocation = location) }

    /** Sets the shelf life at [location]; null means not stored there. */
    fun onShelfLifeChange(location: Location, days: Int?) = editForm { it.withShelfLife(location, days) }

    fun onKeepStockedChange(keepStocked: Boolean) = editForm { it.copy(keepStocked = keepStocked) }

    fun onKeepStockedMinChange(text: String) = editForm { it.copy(keepStockedMinText = text) }

    /**
     * Switches the tracking mode. Going back to the saved mode needs nothing; going away from
     * it while the ingredient is in stock first asks for each batch's new amount or level.
     */
    fun onTrackingModeChange(mode: TrackingMode) {
        val current = editor.value ?: return
        if (mode == current.form.trackingMode) return
        val initial = current.initial
        if (mode == initial.trackingMode) {
            editForm {
                it.copy(
                    trackingMode = mode,
                    stock = emptyMap(),
                    keepStocked = initial.keepStocked,
                    keepStockedMinText = initial.keepStockedMinText,
                )
            }
            return
        }
        val batches = stock.value ?: return
        if (batches.isEmpty()) {
            switchTracking(mode, emptyMap())
        } else {
            setDialog(stockPrompt(mode, batches))
        }
    }

    private fun switchTracking(mode: TrackingMode, counts: Map<Long, StockCount>) {
        editForm {
            it.copy(
                trackingMode = mode,
                stock = counts,
                // Only exact-tracked ingredients can be kept stocked.
                keepStocked = it.keepStocked && mode == TrackingMode.EXACT,
            )
        }
    }

    private fun storedIngredient(): Ingredient? = (stored.value as? Stored.Found)?.detail?.ingredient

    /** Asks for each batch's count for a tracking switch to [target] in the form (same base unit). */
    private fun stockPrompt(target: TrackingMode, batches: List<InventoryItem>): DetailDialog.StockPrompt {
        val ingredient = storedIngredient()
        return DetailDialog.StockPrompt(
            target = target,
            baseUnit = ingredient?.baseUnit ?: BaseUnit.GRAM,
            eachUnitName = ingredient?.eachUnitName,
            currentBaseUnit = ingredient?.baseUnit ?: BaseUnit.GRAM,
            currentEachUnitName = ingredient?.eachUnitName,
            batches = batches.toStockBatches(),
        )
    }

    /** Asks for each batch's count in the tracking mode and base unit a reset restores. */
    private fun resetStockPrompt(result: ResetIngredientResult.NeedsStock): DetailDialog.StockPrompt {
        val ingredient = storedIngredient()
        return DetailDialog.StockPrompt(
            target = result.trackingMode,
            baseUnit = result.baseUnit,
            // The seed's unit name isn't known here; the current one is the best label.
            eachUnitName = ingredient?.eachUnitName?.takeIf { result.baseUnit == BaseUnit.EACH },
            currentBaseUnit = ingredient?.baseUnit ?: result.baseUnit,
            currentEachUnitName = ingredient?.eachUnitName,
            batches = result.batches.toStockBatches(),
            forReset = true,
        )
    }

    private fun List<InventoryItem>.toStockBatches() = map { StockBatch(it.id, it.location, it.amount, it.level) }

    /** The stock prompt was answered with each batch's new count. */
    fun onStockConfirmed(counts: Map<Long, StockCount>) {
        val dialog = editor.value?.dialog as? DetailDialog.StockPrompt ?: return
        setDialog(null)
        if (dialog.forReset) {
            reset(counts)
        } else {
            switchTracking(dialog.target, counts)
        }
    }

    fun onDialogDismissed() = setDialog(null)

    fun onRemoveUnit(unit: String) = editForm { form -> form.copy(units = form.units.filterNot { it.unit == unit }) }

    /** Adds a unit worth [factor] base units; ignored if the name is blank or already listed, or [factor] isn't positive. */
    fun onAddUnit(name: String, factor: Double) {
        val form = editor.value?.form ?: return
        if (!form.canAddUnit(name) || factor <= 0 || !factor.isFinite()) return
        val learned = storedIngredient()?.isSeeded == true
        editForm { it.copy(units = it.units + UnitRow(name.trim().lowercase(), factor, learned)) }
    }

    fun onRemoveAlias(alias: String) = editForm { form -> form.copy(aliases = form.aliases.filterNot { it.alias == alias }) }

    fun onAddAliasClick() = setDialog(DetailDialog.AddAlias())

    /**
     * Adds [text] as an alias unless another ingredient already has that name or alias, in which
     * case the dialog says which. An alias the ingredient already has is ignored.
     */
    fun onAddAlias(text: String) {
        val alias = IngredientForm.normaliseAlias(text)
        val current = editor.value ?: return
        if (alias.isEmpty()) return
        if (current.form.aliases.any { it.alias == alias }) {
            setDialog(null)
            return
        }
        viewModelScope.launch {
            val duplicate = repository.findDuplicate(alias)
            if (duplicate != null && duplicate.ingredient.id != ingredientId) {
                setDialog(DetailDialog.AddAlias(takenBy = duplicate.ingredient.name))
                return@launch
            }
            val learned = storedIngredient()?.isSeeded == true
            editor.update {
                // Checked again here: a second tap may have added it while findDuplicate ran.
                if (it == null || it.form.aliases.any { a -> a.alias == alias }) {
                    it?.copy(dialog = null)
                } else {
                    it.copy(form = it.form.copy(aliases = it.form.aliases + AliasChip(alias, learned)), dialog = null)
                }
            }
        }
    }

    fun onSave() {
        val current = editor.value ?: return
        val base = storedIngredient() ?: return
        val form = current.form
        if (current.busy || !form.differsFrom(current.initial) || form.keepStockedMinInvalid) return
        // Stock added since the switch would have no count: ask again for every batch.
        val batches = stock.value ?: return
        if (form.trackingMode != base.trackingMode && batches.any { it.id !in form.stock }) {
            setDialog(stockPrompt(form.trackingMode, batches))
            return
        }
        editor.update { it?.copy(busy = true) }
        viewModelScope.launch {
            try {
                repository.updateIngredient(
                    ingredient = form.toIngredient(base),
                    aliases = form.aliasesToSave(current.initial),
                    units = form.unitsToSave(current.initial),
                    stock = if (form.trackingMode != base.trackingMode) form.stock else emptyMap(),
                )
                _events.send(DetailEvent.Saved)
            } catch (e: SQLiteConstraintException) {
                _events.send(DetailEvent.Message(DetailMessage.AliasTaken))
            } catch (e: SQLiteException) {
                _events.send(DetailEvent.Message(DetailMessage.SaveFailed))
            } catch (e: IllegalArgumentException) {
                // The repository refused the edit (e.g. stock changed under it); nothing was saved.
                _events.send(DetailEvent.Message(DetailMessage.SaveFailed))
            } finally {
                editor.update { it?.copy(busy = false) }
            }
        }
    }

    /** "Reset to default" was tapped: confirm first. */
    fun onResetClick() {
        val current = editor.value ?: return
        setDialog(DetailDialog.ConfirmReset(discardsEdits = current.form.differsFrom(current.initial)))
    }

    fun onResetConfirmed() {
        setDialog(null)
        reset(emptyMap())
    }

    private fun reset(counts: Map<Long, StockCount>) {
        if (editor.value?.busy != false) return
        editor.update { it?.copy(busy = true) }
        viewModelScope.launch {
            try {
                when (val result = repository.resetIngredient(ingredientId, counts)) {
                    ResetIngredientResult.Reset -> {
                        // The stored ingredient updates through observeIngredient; reload the form from it.
                        val detail = repository.observeIngredient(ingredientId).first()
                        if (detail != null) loadForm(detail)
                        _events.send(DetailEvent.Message(DetailMessage.ResetDone))
                    }
                    is ResetIngredientResult.NeedsStock -> setDialog(
                        resetStockPrompt(result),
                    )
                    is ResetIngredientResult.Conflict -> {
                        val names = (listOfNotNull(result.name) + result.aliases).map { it.ingredient.name }.distinct()
                        _events.send(DetailEvent.Message(DetailMessage.ResetConflict(names)))
                    }
                    ResetIngredientResult.NotInSeed -> _events.send(DetailEvent.Message(DetailMessage.ResetNotInSeed))
                    ResetIngredientResult.NotFound, ResetIngredientResult.NotResettable ->
                        _events.send(DetailEvent.Message(DetailMessage.ResetNotPossible))
                }
            } catch (e: SQLiteException) {
                _events.send(DetailEvent.Message(DetailMessage.SaveFailed))
            } catch (e: IllegalArgumentException) {
                _events.send(DetailEvent.Message(DetailMessage.SaveFailed))
            } finally {
                editor.update { it?.copy(busy = false) }
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/** The shelf-life source as a badge: where the values come from, for seeded and custom ingredients alike. */
internal fun Ingredient.shelfLifeBadge(): SourceBadge = when (shelfLifeSource) {
    ShelfLifeSource.FOODKEEPER -> SourceBadge.FOODKEEPER
    ShelfLifeSource.HEALTH_CANADA -> SourceBadge.HEALTH_CANADA
    ShelfLifeSource.SOUS_ESTIMATE -> SourceBadge.ESTIMATE
    ShelfLifeSource.CUSTOM -> SourceBadge.CUSTOM
}
