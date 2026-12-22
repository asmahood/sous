package com.asmahood.sous.ui.ingredient

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.DeleteIngredientResult
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.catalog.LearnUnitResult
import com.asmahood.sous.data.catalog.ResetIngredientResult
import com.asmahood.sous.data.catalog.StockCount
import com.asmahood.sous.data.catalog.fitsAfterAlwaysOnHand
import com.asmahood.sous.data.nutrition.LinkNutritionResult
import com.asmahood.sous.data.nutrition.NutritionRepository
import com.asmahood.sous.data.seed.CnfFood
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.data.substitution.DeleteSubstitutionResult
import com.asmahood.sous.data.substitution.IngredientSubstitution
import com.asmahood.sous.data.substitution.IngredientSubstitutions
import com.asmahood.sous.data.substitution.SubstitutionRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.nutrition.IngredientFacts
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.ui.catalog.SourceBadge
import com.asmahood.sous.ui.nutrition.NutritionView
import com.asmahood.sous.ui.nutrition.toRows
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
 *
 * Its substitutions are listed too; deleting (with undo) and restoring them saves at once,
 * apart from the form. So do changes to its nutrition link and the weight of one unit.
 */
@HiltViewModel
class IngredientDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CatalogRepository,
    private val substitutionRepository: SubstitutionRepository,
    private val nutritionRepository: NutritionRepository,
    settingsRepository: SettingsRepository,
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

    /** Set once the ingredient is deleted, so the screen keeps showing it while it leaves. */
    private var deleted = false

    private val _events = Channel<DetailEvent>(Channel.BUFFERED)
    val events: Flow<DetailEvent> = _events.receiveAsFlow()

    /** The stored substitutions; null until loaded. */
    private val substitutions = MutableStateFlow<IngredientSubstitutions?>(null)

    /** What the substitutions section is doing: a change running, and the delete offered for undo. */
    private data class SubstitutionActivity(val busy: Boolean = false, val pendingUndo: PendingUndo? = null)

    private val substitutionActivity = MutableStateFlow(SubstitutionActivity())

    /** The result of the delete in [SubstitutionActivity.pendingUndo], for `undoDelete`. */
    private var undoable: DeleteSubstitutionResult? = null
    private var nextUndoToken = 0L

    private val substitutionsSection: Flow<SubstitutionsSection?> =
        combine(substitutions, substitutionActivity) { stored, activity ->
            stored?.let {
                SubstitutionsSection(
                    rows = it.substitutions.map(IngredientSubstitution::toRow),
                    hiddenSeeded = it.hiddenSeeded,
                    isBusy = activity.busy,
                    pendingUndo = activity.pendingUndo,
                )
            }
        }

    /** The stored nutrition and the CNF food it's linked to (for its serving measure); null until loaded. */
    private data class StoredNutrition(val nutrition: IngredientNutrition?, val food: CnfFood?)

    private val storedNutrition = MutableStateFlow<StoredNutrition?>(null)

    /** What the Nutrition section is doing: the basis shown, a change running, the picker open. */
    private data class NutritionActivity(
        val perServing: Boolean = true,
        val busy: Boolean = false,
        val pickerOpen: Boolean = false,
    )

    private val nutritionActivity = MutableStateFlow(NutritionActivity())

    private val cnfSearch = CnfSearch(nutritionRepository, viewModelScope)

    private val proteinThreshold = settingsRepository.settings
        .map { it.proteinThresholdGrams.coerceAtLeast(1) }
        .distinctUntilChanged()

    private val nutritionSection: Flow<NutritionSection?> = combine(
        storedNutrition,
        stored,
        proteinThreshold,
        nutritionActivity,
        cnfSearch.state,
    ) { nutrition, stored, threshold, activity, search ->
        val detail = (stored as? Stored.Found)?.detail
        if (nutrition == null || detail == null) return@combine null
        nutritionSection(nutrition, detail, threshold, activity, search)
    }

    init {
        viewModelScope.launch {
            repository.observeIngredient(ingredientId).collect { detail ->
                if (detail == null && deleted) return@collect
                stored.value = detail?.let(Stored::Found) ?: Stored.Missing
                if (detail != null && editor.value == null) loadForm(detail)
            }
        }
        viewModelScope.launch {
            repository.observeStock(ingredientId).collect { stock.value = it }
        }
        viewModelScope.launch {
            substitutionRepository.observeFor(ingredientId).collect { substitutions.value = it }
        }
        viewModelScope.launch {
            nutritionRepository.observeFor(ingredientId).collectLatest { nutrition ->
                val food = nutrition?.cnfFoodCode?.let { code -> cnfFoodOrNull(code) }
                storedNutrition.value = StoredNutrition(nutrition, food)
            }
        }
    }

    /** The CNF food with [code], or null if the bundled list can't be read: the measure is only a label. */
    private suspend fun cnfFoodOrNull(code: Int): CnfFood? = try {
        nutritionRepository.cnfFood(code)
    } catch (e: SQLiteException) {
        null
    }

    private val categories = repository.observeCatalog().map { groups ->
        groups.map { CategoryOption(it.category.id, it.category.name) }
    }

    val uiState: StateFlow<IngredientDetailUiState> = combine(
        stored,
        editor,
        stock,
        categories,
        combine(substitutionsSection, nutritionSection, ::Pair),
    ) { stored, editor, stock, categories, (substitutions, nutrition) ->
        when {
            stored == null -> IngredientDetailUiState.Loading
            stored is Stored.Missing -> IngredientDetailUiState.NotFound
            // Edits that depend on stock (the tracking switch, saving it) wait until stock is known.
            editor == null || stock == null -> IngredientDetailUiState.Loading
            else -> loaded((stored as Stored.Found).detail, editor, categories)
                .copy(substitutions = substitutions, nutrition = nutrition)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), IngredientDetailUiState.Loading)

    private fun loaded(detail: IngredientDetail, editor: Editor, categories: List<CategoryOption>): IngredientDetailUiState.Loaded {
        val ingredient = detail.ingredient
        val form = editor.form
        val initial = editor.initial
        val isDirty = form.differsFrom(initial)
        // Saving a shelf-life change makes the source Custom.
        val shelfLifeBadge = if (form.shelfLifeDiffers(editor.initial)) SourceBadge.CUSTOM else ingredient.shelfLifeBadge()
        return IngredientDetailUiState.Loaded(
            name = ingredient.name,
            isEdited = ingredient.canResetToDefault,
            neverExpires = ingredient.neverExpires,
            categories = categories,
            form = form,
            shelfLifeBadge = shelfLifeBadge,
            isDirty = isDirty,
            canSave = isDirty && !form.keepStockedMinInvalid && !form.eachUnitNameMissing && !editor.busy,
            canReset = ingredient.canResetToDefault,
            canDelete = !ingredient.isSeeded,
            isBusy = editor.busy,
            dialog = editor.dialog,
            unitsClearedFrom = SavedUnit(initial.baseUnit, initial.eachUnitNameToSave)
                .takeIf { form.baseUnit != initial.baseUnit && initial.units.isNotEmpty() },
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
     * Turns Always on hand on or off. On leaves the kitchen's batches as they are (they stop
     * counting). Off goes back to the saved mode, or for an ingredient saved as always on hand,
     * to Level if every batch is a level batch and Exact otherwise, so its batches count again.
     */
    fun onAlwaysOnHandChange(alwaysOnHand: Boolean) {
        val current = editor.value ?: return
        val saved = storedIngredient() ?: return
        if (alwaysOnHand == (current.form.trackingMode == TrackingMode.ALWAYS_ON_HAND)) return
        val mode = when {
            alwaysOnHand -> TrackingMode.ALWAYS_ON_HAND
            !saved.alwaysOnHand -> saved.trackingMode
            else -> {
                val batches = stock.value.orEmpty()
                if (batches.isNotEmpty() && batches.all { it.level != null }) TrackingMode.LEVEL else TrackingMode.EXACT
            }
        }
        changeStock(mode, current.form.baseUnit)
    }

    /**
     * Switches the tracking mode. Going back to the saved mode needs nothing; going away from
     * it while the ingredient is in stock first asks for each batch's new amount or level.
     */
    fun onTrackingModeChange(mode: TrackingMode) {
        val current = editor.value ?: return
        if (mode == current.form.trackingMode) return
        changeStock(mode, current.form.baseUnit)
    }

    /**
     * Changes the base unit. Units and the keep-stocked minimum are in the saved unit, so a new
     * unit drops them and going back to the saved unit restores them. An exact-tracked ingredient
     * in stock first asks for each batch's amount in the new unit.
     */
    fun onBaseUnitChange(unit: BaseUnit) {
        val current = editor.value ?: return
        if (unit == current.form.baseUnit) return
        changeStock(current.form.trackingMode, unit)
    }

    fun onEachUnitNameChange(name: String) = editForm { it.copy(eachUnitName = name) }

    /**
     * Moves the form to [mode] and [unit], asking for each batch's new count first when that
     * needs them and the ingredient is in stock.
     */
    private fun changeStock(mode: TrackingMode, unit: BaseUnit) {
        val saved = storedIngredient() ?: return
        val batches = stock.value ?: return
        val form = editor.value?.form ?: return
        val needing = batchesNeedingCounts(saved, mode, unit, batches)
        when {
            needing.isEmpty() -> applyChange(mode, unit, emptyMap())
            // Levels don't depend on the unit: ones already given still hold.
            mode == TrackingMode.LEVEL && form.trackingMode == TrackingMode.LEVEL && needing.all { it.id in form.stock } ->
                applyChange(mode, unit, form.stock)
            else -> setDialog(stockPrompt(mode, unit, needing))
        }
    }

    private fun applyChange(mode: TrackingMode, unit: BaseUnit, counts: Map<Long, StockCount>) {
        val initial = editor.value?.initial ?: return
        editForm {
            var form = it
            if (unit != form.baseUnit) {
                form = if (unit == initial.baseUnit) {
                    form.copy(
                        baseUnit = unit,
                        eachUnitName = initial.eachUnitName,
                        units = initial.units,
                        keepStockedMinText = initial.keepStockedMinText,
                    )
                } else {
                    // Factors and the minimum were in the saved unit: they'd be wrong in this one.
                    form.copy(baseUnit = unit, eachUnitName = "", units = emptyList(), keepStockedMinText = "")
                }
            }
            if (mode != form.trackingMode) {
                // Only exact-tracked ingredients can be kept stocked.
                form = form.copy(trackingMode = mode, keepStocked = form.keepStocked && mode == TrackingMode.EXACT)
            }
            if (mode == initial.trackingMode && unit == initial.baseUnit) {
                // Back to the saved mode and unit, whichever change got here: keep stocked as saved.
                form = form.copy(keepStocked = initial.keepStocked, keepStockedMinText = initial.keepStockedMinText)
            }
            form.copy(stock = counts)
        }
    }

    private fun storedIngredient(): Ingredient? = (stored.value as? Stored.Found)?.detail?.ingredient

    /** Asks for each batch's count for the form's change to [target] and [unit]. */
    private fun stockPrompt(target: TrackingMode, unit: BaseUnit, batches: List<InventoryItem>): DetailDialog.StockPrompt {
        val ingredient = storedIngredient()
        val form = editor.value?.form
        // A unit name already typed for this unit labels the new amounts; otherwise "each".
        val eachUnitName = form?.takeIf { it.baseUnit == unit }?.eachUnitNameToSave
            ?: ingredient?.eachUnitName?.takeIf { ingredient.baseUnit == unit }
        return DetailDialog.StockPrompt(
            target = target,
            baseUnit = unit,
            eachUnitName = eachUnitName,
            currentBaseUnit = ingredient?.baseUnit ?: unit,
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
            applyChange(dialog.target, dialog.baseUnit, counts)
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
        if (form.eachUnitNameMissing) return
        // Stock added since the change would have no count: ask again for every batch.
        val batches = stock.value ?: return
        val needing = batchesNeedingCounts(base, form.trackingMode, form.baseUnit, batches)
        val needsCounts = needing.isNotEmpty()
        if (needing.any { it.id !in form.stock }) {
            setDialog(stockPrompt(form.trackingMode, form.baseUnit, needing))
            return
        }
        editor.update { it?.copy(busy = true) }
        viewModelScope.launch {
            try {
                repository.updateIngredient(
                    ingredient = form.toIngredient(base),
                    aliases = form.aliasesToSave(current.initial),
                    units = form.unitsToSave(current.initial),
                    stock = if (needsCounts) form.stock else emptyMap(),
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

    /**
     * Delete was tapped: confirm if nothing uses the ingredient, otherwise say where it's used.
     * Seeded ingredients can't be deleted.
     */
    fun onDeleteClick() {
        val current = editor.value ?: return
        if (current.busy || storedIngredient()?.isSeeded != false) return
        editor.update { it?.copy(busy = true) }
        viewModelScope.launch {
            try {
                val usage = repository.getUsage(ingredientId)
                editor.update {
                    val dialog = if (usage.isUnused) {
                        DetailDialog.ConfirmDelete(discardsEdits = it?.form?.differsFrom(it.initial) == true)
                    } else {
                        DetailDialog.DeleteBlocked(usage)
                    }
                    it?.copy(dialog = dialog)
                }
            } catch (e: SQLiteException) {
                _events.send(DetailEvent.Message(DetailMessage.DeleteFailed))
            } finally {
                editor.update { it?.copy(busy = false) }
            }
        }
    }

    fun onDeleteConfirmed() {
        setDialog(null)
        if (editor.value?.busy != false || storedIngredient()?.isSeeded != false) return
        editor.update { it?.copy(busy = true) }
        // Set before the delete: the stored ingredient may disappear before deleteIngredient returns.
        deleted = true
        viewModelScope.launch {
            try {
                when (val result = repository.deleteIngredient(ingredientId)) {
                    // Already gone counts as deleted: either way there's nothing left to show.
                    DeleteIngredientResult.Deleted, DeleteIngredientResult.NotFound -> _events.send(DetailEvent.Deleted)
                    // Something started using it since Delete was tapped.
                    is DeleteIngredientResult.InUse -> {
                        deleted = false
                        setDialog(DetailDialog.DeleteBlocked(result.usage))
                    }
                    DeleteIngredientResult.Seeded -> {
                        deleted = false
                        _events.send(DetailEvent.Message(DetailMessage.DeleteFailed))
                    }
                }
            } catch (e: SQLiteException) {
                deleted = false
                _events.send(DetailEvent.Message(DetailMessage.DeleteFailed))
            } finally {
                editor.update { it?.copy(busy = false) }
            }
        }
    }

    // ---- Substitutions ----------------------------------------------------------------------

    /**
     * Deletes substitution [id] (a seeded one is hidden instead) and offers it for undo,
     * replacing any earlier offer.
     */
    fun onDeleteSubstitution(id: Long) {
        if (substitutionActivity.value.busy) return
        substitutionActivity.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                when (val result = substitutionRepository.delete(id)) {
                    is DeleteSubstitutionResult.Deleted, is DeleteSubstitutionResult.Hidden -> {
                        undoable = result
                        val undo = PendingUndo(++nextUndoToken, hidden = result is DeleteSubstitutionResult.Hidden)
                        substitutionActivity.update { it.copy(pendingUndo = undo) }
                    }
                    // Already gone: the list updates by itself and there's nothing to undo.
                    DeleteSubstitutionResult.NotFound -> Unit
                }
            } catch (e: SQLiteException) {
                _events.send(DetailEvent.Message(DetailMessage.SubstitutionChangeFailed))
            } finally {
                substitutionActivity.update { it.copy(busy = false) }
            }
        }
    }

    /** Undo was tapped on the delete with [token]: put it back. Ignored if a newer delete replaced it. */
    fun onUndoDeleteSubstitution(token: Long) {
        val result = undoable
        if (result == null || substitutionActivity.value.pendingUndo?.token != token) return
        undoable = null
        substitutionActivity.update { it.copy(busy = true, pendingUndo = null) }
        viewModelScope.launch {
            try {
                if (!substitutionRepository.undoDelete(result)) {
                    _events.send(DetailEvent.Message(DetailMessage.SubstitutionUndoFailed))
                }
            } catch (e: SQLiteException) {
                _events.send(DetailEvent.Message(DetailMessage.SubstitutionUndoFailed))
            } finally {
                substitutionActivity.update { it.copy(busy = false) }
            }
        }
    }

    /** The undo snackbar for the delete with [token] went without Undo: the delete stays. */
    fun onUndoSubstitutionDismissed(token: Long) {
        if (substitutionActivity.value.pendingUndo?.token != token) return
        undoable = null
        substitutionActivity.update { it.copy(pendingUndo = null) }
    }

    /** Brings back the seeded substitutions the user deleted from this ingredient. */
    fun onRestoreHiddenSubstitutions() {
        if (substitutionActivity.value.busy) return
        substitutionActivity.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val count = substitutionRepository.restoreHidden(ingredientId)
                if (count > 0) _events.send(DetailEvent.Message(DetailMessage.SubstitutionsRestored(count)))
            } catch (e: SQLiteException) {
                _events.send(DetailEvent.Message(DetailMessage.SubstitutionChangeFailed))
            } finally {
                substitutionActivity.update { it.copy(busy = false) }
            }
        }
    }

    // ---- Nutrition --------------------------------------------------------------------------

    private fun nutritionSection(
        stored: StoredNutrition,
        detail: IngredientDetail,
        proteinThreshold: Int,
        activity: NutritionActivity,
        search: CnfPickerView,
    ): NutritionSection {
        val nutrition = stored.nutrition
        val picker = search.takeIf { activity.pickerOpen }
        if (nutrition == null) {
            return NutritionSection(
                food = null,
                perServing = false,
                servingGrams = null,
                servingMeasure = null,
                view = null,
                picker = picker,
                isBusy = activity.busy,
            )
        }
        val serving = IngredientFacts.perServing(nutrition)
        val servingGrams = nutrition.servingGrams?.takeIf { serving != null }
        val perServing = activity.perServing && serving != null
        val facts = if (perServing) serving else IngredientFacts.per100g(nutrition)
        // CNF's measure ("250ml") describes its own default serving only; the seed may round it (258 g for 257.8).
        val measure = stored.food
            ?.takeIf { food -> servingGrams != null && food.servingGrams?.let { abs(it - servingGrams) <= SAME_SERVING_GRAMS } == true }
            ?.let { cnfMeasure(it.servingLabel) }
        return NutritionSection(
            food = LinkedFood(
                code = nutrition.cnfFoodCode,
                name = nutrition.cnfFoodName,
                fromLabel = nutrition.source == NutritionSource.SEED_LABEL,
            ),
            perServing = perServing,
            servingGrams = servingGrams,
            servingMeasure = measure,
            view = NutritionView(
                rows = facts.toRows(),
                badges = IngredientFacts.badges(nutrition, proteinThreshold),
                uncounted = emptyList(),
                optional = emptyList(),
                saltToTaste = false,
            ),
            gramPrompt = gramPrompt(detail),
            picker = picker,
            isBusy = activity.busy,
        )
    }

    /**
     * Asks for one unit's weight when the stored ingredient is counted in each or ml and has no
     * conversion to grams, the same test recipe nutrition uses to count a line.
     */
    private fun gramPrompt(detail: IngredientDetail): GramPrompt? {
        val ingredient = detail.ingredient
        if (ingredient.baseUnit == BaseUnit.GRAM) return null
        val converts = UnitConverter.toBase(1.0, GRAM_UNIT, ingredient, detail.units) is ConversionResult.Converted
        return if (converts) null else GramPrompt(ingredient.baseUnit, ingredient.eachUnitName)
    }

    /** Shows the nutrients per typical serving ([perServing]) or per 100 g. */
    fun onNutritionBasisChange(perServing: Boolean) = nutritionActivity.update { it.copy(perServing = perServing) }

    /** Opens the CNF food picker with an empty search. */
    fun onChangeLinkClick() {
        if (nutritionActivity.value.busy) return
        cnfSearch.clear()
        nutritionActivity.update { it.copy(pickerOpen = true) }
    }

    fun onCnfQueryChange(query: String) = cnfSearch.onQueryChange(query)

    fun onPickerDismissed() = nutritionActivity.update { it.copy(pickerOpen = false) }

    /**
     * A food was picked: link it. Null is "Leave unlinked", which removes the link if there is one.
     * Picking the food already linked changes nothing.
     */
    fun onCnfPicked(food: CnfFood?) {
        nutritionActivity.update { it.copy(pickerOpen = false) }
        val linked = storedNutrition.value?.nutrition
        when {
            food == null -> if (linked != null) onRemoveLink()
            food.foodCode == linked?.cnfFoodCode -> Unit
            else -> changeNutrition {
                if (nutritionRepository.link(ingredientId, food.foodCode) != LinkNutritionResult.Linked) {
                    _events.send(DetailEvent.Message(DetailMessage.NutritionChangeFailed))
                }
            }
        }
    }

    /** Removes the ingredient's nutrition; a seeded one shows as edited and Reset brings it back. */
    fun onRemoveLink() = changeNutrition { nutritionRepository.unlink(ingredientId) }

    /**
     * Saves "1 <unit> = [text] g" as the ingredient's g unit, so its recipe lines can be counted.
     * Ignored unless [text] is a positive amount.
     */
    fun onSaveGrams(text: String) {
        val grams = parseAmount(text)?.takeIf { it > 0 } ?: return
        val factor = 1 / grams
        changeNutrition {
            if (repository.learnUnit(ingredientId, GRAM_UNIT, factor) is LearnUnitResult.Learned) {
                addSavedUnit(GRAM_UNIT, factor)
                _events.send(DetailEvent.Message(DetailMessage.GramsSaved))
            }
        }
    }

    /**
     * Adds a unit saved outside the form to the form as loaded and as edited, so the form isn't
     * dirty and a later Save keeps it. A form with another base unit gets it back with the saved one.
     */
    private fun addSavedUnit(unit: String, factor: Double) {
        val row = UnitRow(unit, factor, learned = storedIngredient()?.isSeeded == true)
        val key = UnitNames.normalise(unit)
        fun List<UnitRow>.with() = if (any { UnitNames.normalise(it.unit) == key }) this else this + row
        editor.update { current ->
            current?.copy(
                initial = current.initial.copy(units = current.initial.units.with()),
                form = if (current.form.baseUnit == current.initial.baseUnit) {
                    current.form.copy(units = current.form.units.with())
                } else {
                    current.form
                },
            )
        }
    }

    /** Runs a nutrition change unless one is running; a failure says nothing changed. */
    private fun changeNutrition(change: suspend () -> Unit) {
        if (nutritionActivity.value.busy) return
        nutritionActivity.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                change()
            } catch (e: SQLiteException) {
                _events.send(DetailEvent.Message(DetailMessage.NutritionChangeFailed))
            } catch (e: IllegalArgumentException) {
                _events.send(DetailEvent.Message(DetailMessage.NutritionChangeFailed))
            } finally {
                nutritionActivity.update { it.copy(busy = false) }
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val GRAM_UNIT = "g"

        /** Serving sizes this close are the same serving: CNF's to the nearest gram. */
        const val SAME_SERVING_GRAMS = 0.5
    }
}

private fun IngredientSubstitution.toRow() = SubstitutionRow(
    id = id,
    original = original,
    parts = parts,
    note = note,
    twoWay = twoWay,
    badge = when {
        !seeded -> SubstitutionBadge.MINE
        source == SubstitutionSource.SEED -> SubstitutionBadge.BUILT_IN
        else -> SubstitutionBadge.EDITED
    },
)

/**
 * The in-stock [batches] that need new counts when [saved] becomes [mode] in [unit], by the
 * repository's rule: all of them for a tracking change, or a base-unit change while exact-tracked.
 * Always on hand leaves batches as they are: turning it on needs no counts, and turning it off
 * needs only the batches that don't fit the new mode.
 */
internal fun batchesNeedingCounts(
    saved: Ingredient,
    mode: TrackingMode,
    unit: BaseUnit,
    batches: List<InventoryItem>,
): List<InventoryItem> {
    if (saved.alwaysOnHand) {
        return batches.filterNot { fitsAfterAlwaysOnHand(it.amount, it.level, mode, saved.baseUnit == unit) }
    }
    val needs = when (mode) {
        TrackingMode.EXACT -> saved.trackingMode != TrackingMode.EXACT || saved.baseUnit != unit
        TrackingMode.LEVEL -> saved.trackingMode != TrackingMode.LEVEL
        TrackingMode.ALWAYS_ON_HAND -> false
    }
    return if (needs) batches else emptyList()
}

/** The shelf-life source as a badge: where the values come from, for seeded and custom ingredients alike. */
internal fun Ingredient.shelfLifeBadge(): SourceBadge = when (shelfLifeSource) {
    ShelfLifeSource.FOODKEEPER -> SourceBadge.FOODKEEPER
    ShelfLifeSource.HEALTH_CANADA -> SourceBadge.HEALTH_CANADA
    ShelfLifeSource.SOUS_ESTIMATE -> SourceBadge.ESTIMATE
    ShelfLifeSource.CUSTOM -> SourceBadge.CUSTOM
}
