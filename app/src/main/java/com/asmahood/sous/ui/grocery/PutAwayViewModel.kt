package com.asmahood.sous.ui.grocery

import android.database.sqlite.SQLiteException
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.R
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.grocery.PutAwayDraft
import com.asmahood.sous.data.grocery.PutAwayProblem
import com.asmahood.sous.data.grocery.PutAwayQuantity
import com.asmahood.sous.data.grocery.PutAwayRepository
import com.asmahood.sous.data.grocery.PutAwayResult
import com.asmahood.sous.data.grocery.PutAwayRow
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByEstimate
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.kitchen.addItemUnits
import com.asmahood.sous.ui.kitchen.baseUnitName
import com.asmahood.sous.ui.kitchen.parseAmount
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

/** One-off messages for the Put away screen's snackbar. */
enum class PutAwayMessage(@StringRes val text: Int) {
    /** Some rows need an amount, a unit or a use-by first. */
    CHECK_ROWS(R.string.put_away_msg_check_rows),

    /** Nothing was saved. */
    SAVE_FAILED(R.string.put_away_msg_failed),

    /** The ingredient picked was deleted. */
    INGREDIENT_GONE(R.string.add_item_msg_ingredient_gone),
}

/**
 * Put away (#28 AC2-AC6): the In cart rows from [PutAwayRepository.prepare], edited on the screen
 * and saved with [PutAwayRepository.confirm].
 *
 * - Exact rows start with the amount bought or needed, in its unit when the ingredient can take it.
 *   A unit it can't take is swapped for the ingredient's first unit and the row asks the user to
 *   pick one; confirm waits until they do.
 * - Amounts are held as typed and go into the draft on confirm; the rest of each row (location,
 *   use-by) lives in the draft, which recalculates the use-by, freezer suggestion and thaw date.
 * - Off-list rows (AC5) come from the catalog search, or a new ingredient.
 * - Confirm hands the receipt to [PutAwayUndoStore] for the Grocery tab's Undo and closes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PutAwayViewModel @Inject constructor(
    private val putAway: PutAwayRepository,
    private val catalog: CatalogRepository,
    private val undoStore: PutAwayUndoStore,
) : ViewModel() {

    /** Compose state, so the amount fields update synchronously while typing. */
    var uiState by mutableStateOf(PutAwayUiState())
        private set

    private val _messages = Channel<PutAwayMessage>(Channel.BUFFERED)

    val messages: Flow<PutAwayMessage> = _messages.receiveAsFlow()

    /** An exact row's amount as typed, and its unit. [pickUnit] until the user picks a unit it can take. */
    private data class AmountEdit(
        val text: String,
        val unit: String?,
        val choices: List<String?>,
        val baseUnitName: String?,
        val pickUnit: Boolean,
    )

    private var draft: PutAwayDraft? = null
    private var edits: Map<Int, AmountEdit> = emptyMap()
    private var problems: Map<Int, PutAwayRowProblem> = emptyMap()

    private val query = MutableStateFlow("")

    /** An off-list ingredient being added: further picks and confirm wait for it. */
    private var adding = false

    /** A new ingredient returned before the draft loaded; added once it has. */
    private var waitingIngredient: Long? = null

    init {
        viewModelScope.launch {
            val prepared = putAway.prepare()
            edits = prepared.ingredientRows.mapNotNull { row -> amountEdit(row)?.let { row.key to it } }.toMap()
            draft = prepared
            render()
            // A new ingredient that came back before the draft loaded (after process death).
            waitingIngredient?.let { id ->
                waitingIngredient = null
                addOffList(id)
            }
        }
        viewModelScope.launch {
            val searches = query.map { it.trim() }.distinctUntilChanged().flatMapLatest { q ->
                if (q.isEmpty()) flowOf(emptyList()) else catalog.search(q)
            }
            combine(searches, catalog.observeAliases(), catalog.observeCatalog()) { matches, aliases, groups ->
                val categories = groups.associate { it.category.id to it.category.name }
                matches.map {
                    IngredientPickerRow(id = it.id, name = it.name, aliases = aliases[it.id].orEmpty(), detail = categories[it.categoryId])
                }
            }.collect { uiState = uiState.copy(results = it) }
        }
    }

    // ---- Rows ----------------------------------------------------------------------------------

    fun onAmountChange(key: Int, text: String) {
        val edit = edits[key] ?: return
        val cleaned = text.filter { it.isDigit() || it == '.' || it == ',' }.take(MAX_AMOUNT_LENGTH)
        edits = edits + (key to edit.copy(text = cleaned))
        if (problems[key] == PutAwayRowProblem.NEEDS_AMOUNT) problems = problems - key
        changed()
    }

    fun onUnitChange(key: Int, unit: String?) {
        val edit = edits[key] ?: return
        edits = edits + (key to edit.copy(unit = unit, pickUnit = false))
        if (problems[key] == PutAwayRowProblem.PICK_UNIT) problems = problems - key
        changed()
    }

    /** Puts row [key] at [location]: its use-by is estimated again there. */
    fun onLocationChange(key: Int, location: Location) = editDraft { it.setLocation(key, location) }

    /** The freezer suggestion's one tap (AC3). */
    fun onFreezeInstead(key: Int) = onLocationChange(key, Location.FREEZER)

    fun onUseByChange(key: Int, date: LocalDate) = editDraft { it.setUseBy(key, date) }

    /** Back to the estimated use-by. */
    fun onResetUseBy(key: Int) = editDraft { it.setUseBy(key, null) }

    /** Removes off-list row [key]. */
    fun onRemove(key: Int) {
        edits = edits - key
        problems = problems - key
        editDraft { it.remove(key) }
    }

    // ---- Off-list search -----------------------------------------------------------------------

    fun onStartSearch() {
        uiState = uiState.copy(searching = true)
    }

    fun onCancelSearch() {
        query.value = ""
        uiState = uiState.copy(searching = false, query = "")
    }

    fun onQueryChange(text: String) {
        uiState = uiState.copy(query = text)
        query.value = text
    }

    /** Adds ingredient [ingredientId], picked from the search, as an off-list row (AC5). */
    fun onPick(ingredientId: Long) = addOffList(ingredientId)

    /** New ingredient returned [ingredientId]: adds it as an off-list row. */
    fun onNewIngredient(ingredientId: Long) = addOffList(ingredientId)

    private fun addOffList(ingredientId: Long) {
        val current = draft
        if (current == null) {
            waitingIngredient = ingredientId
            return
        }
        if (adding || uiState.isSaving) return
        adding = true
        viewModelScope.launch {
            try {
                val added = putAway.addOffList(current, ingredientId)?.ingredientRows?.lastOrNull()
                if (added == null) {
                    _messages.send(PutAwayMessage.INGREDIENT_GONE)
                    return@launch
                }
                val edit = amountEdit(added)
                // Edits made while the ingredient loaded stay: the new row goes on the latest draft.
                val latest = draft ?: return@launch
                var key = -1
                draft = latest.withRow { k -> added.copy(key = k).also { key = k } }
                if (edit != null) edits = edits + (key to edit)
                query.value = ""
                uiState = uiState.copy(searching = false, query = "")
                changed()
            } finally {
                adding = false
            }
        }
    }

    // ---- Confirm -------------------------------------------------------------------------------

    fun confirm() {
        val current = draft ?: return
        if (!uiState.canConfirm || adding) return
        val found = mutableMapOf<Int, PutAwayRowProblem>()
        var ready = current
        var blocked = false
        for (row in current.ingredientRows) {
            if (row.needsUseBy) blocked = true
            val edit = edits[row.key] ?: continue
            val amount = parseAmount(edit.text)
            when {
                edit.pickUnit -> found[row.key] = PutAwayRowProblem.PICK_UNIT
                amount == null -> found[row.key] = PutAwayRowProblem.NEEDS_AMOUNT
                else -> ready = ready.setAmount(row.key, amount, edit.unit)
            }
        }
        if (found.isNotEmpty() || blocked) {
            problems = problems.filterValues { it == PutAwayRowProblem.INGREDIENT_GONE } + found
            render()
            _messages.trySend(PutAwayMessage.CHECK_ROWS)
            return
        }
        uiState = uiState.copy(isSaving = true)
        viewModelScope.launch {
            try {
                when (val result = putAway.confirm(ready)) {
                    is PutAwayResult.Done -> {
                        undoStore.offer(
                            PendingPutAway(
                                id = UUID.randomUUID().toString(),
                                receipt = result.receipt,
                                stored = ready.ingredientRows.size,
                                cleared = ready.rows.count { it is PutAwayRow.TextRow },
                            ),
                        )
                        uiState = uiState.copy(done = true)
                    }
                    is PutAwayResult.Invalid -> {
                        onInvalid(ready, result.problems)
                        _messages.send(PutAwayMessage.CHECK_ROWS)
                    }
                }
            } catch (_: SQLiteException) {
                // Nothing was saved; the rows stay as entered so the user can try again.
                _messages.send(PutAwayMessage.SAVE_FAILED)
            } finally {
                uiState = uiState.copy(isSaving = false)
            }
        }
    }

    private suspend fun onInvalid(sent: PutAwayDraft, found: Map<Int, PutAwayProblem>) {
        val next = mutableMapOf<Int, PutAwayRowProblem>()
        for ((key, problem) in found) {
            when (problem) {
                PutAwayProblem.NeedsAmount -> next[key] = PutAwayRowProblem.NEEDS_AMOUNT
                PutAwayProblem.IngredientNotFound -> next[key] = PutAwayRowProblem.INGREDIENT_GONE
                // Shown on the row as it stands, whether or not confirm was tried.
                is PutAwayProblem.NeedsUseBy -> Unit
                is PutAwayProblem.NeedsConversion -> {
                    // The ingredient's units changed since the row was made: offer the ones it has now.
                    val row = sent.ingredientRows.firstOrNull { it.key == key } ?: continue
                    val edit = edits[key] ?: continue
                    val detail = catalog.observeIngredient(row.ingredient.id).first()
                    val choices = detail?.let { addItemUnits(it.ingredient, it.units) } ?: edit.choices
                    edits = edits + (key to edit.copy(unit = choices.firstOrNull(), choices = choices, pickUnit = true))
                    next[key] = PutAwayRowProblem.PICK_UNIT
                }
            }
        }
        problems = next
        render()
    }

    // ---- State ---------------------------------------------------------------------------------

    private fun editDraft(change: (PutAwayDraft) -> PutAwayDraft) {
        val current = draft ?: return
        draft = change(current)
        changed()
    }

    private fun changed() {
        uiState = uiState.copy(hasChanges = true)
        render()
    }

    /** The amount field for exact [row]: its amount and unit when the ingredient can take the unit. */
    private suspend fun amountEdit(row: PutAwayRow.IngredientRow): AmountEdit? {
        val quantity = row.quantity as? PutAwayQuantity.Amount ?: return null
        val detail = catalog.observeIngredient(row.ingredient.id).first()
        val ingredient = detail?.ingredient ?: row.ingredient
        val units = detail?.units.orEmpty()
        val choices = detail?.let { addItemUnits(it.ingredient, it.units) } ?: listOf(baseUnitName(row.ingredient))
        val unit = when {
            // Nothing known yet: the default unit, nothing to fix.
            quantity.amount == null && quantity.unit == null -> choices.firstOrNull()
            else -> matchingChoice(quantity.unit, choices, ingredient, units)
        }
        return AmountEdit(
            text = quantity.amount?.let(::amountText).orEmpty(),
            unit = unit ?: choices.firstOrNull(),
            choices = choices,
            baseUnitName = baseUnitName(ingredient),
            pickUnit = unit == null && choices.isNotEmpty(),
        )
    }

    /**
     * The choice [unit] is entered as: the same unit by name, else one that converts the same way
     * (a plain count of peppers is the "pepper" unit); null when the ingredient can't take [unit].
     */
    private fun matchingChoice(unit: String?, choices: List<String?>, ingredient: Ingredient, units: List<IngredientUnit>): String? {
        val byName = choices.indexOfFirst { UnitNames.normalise(it) == UnitNames.normalise(unit) }
        if (byName >= 0) return choices[byName]
        val factor = (UnitConverter.toBase(1.0, unit, ingredient, units) as? ConversionResult.Converted)?.amount ?: return null
        return choices.firstOrNull { choice ->
            val converted = UnitConverter.toBase(1.0, choice, ingredient, units) as? ConversionResult.Converted
            converted != null && abs(converted.amount - factor) < FACTOR_TOLERANCE
        }
    }

    private fun render() {
        val current = draft ?: return
        uiState = uiState.copy(
            isLoaded = true,
            today = current.today,
            rows = current.ingredientRows.map { row -> row.toUi() },
            textRows = current.rows.filterIsInstance<PutAwayRow.TextRow>().map { row ->
                PutAwayTextRowUi(row.key, row.text, row.amount?.let { UnitFormatter.format(it, row.unit) })
            },
        )
    }

    private fun PutAwayRow.IngredientRow.toUi(): PutAwayRowUi {
        val edit = edits[key]
        val thawMeal = meals.filter { it.date >= addedOn }.minByOrNull { it.date }
        return PutAwayRowUi(
            key = key,
            ingredientId = ingredient.id,
            name = ingredient.name,
            amount = if (edit == null) {
                PutAwayAmountUi.Full
            } else {
                PutAwayAmountUi.Amount(edit.text, edit.unit, edit.choices, edit.baseUnitName)
            },
            location = location,
            useBy = useBy,
            useByChosen = useByOverride != null,
            neverExpires = useByOverride == null && estimate is UseByEstimate.NeverExpires,
            needsUseBy = needsUseBy,
            freezerSuggestion = freezerSuggestion,
            thaw = thawOn?.let { on -> thawMeal?.let { PutAwayThaw(on, it.name) } },
            offList = offList,
            problem = problems[key] ?: PutAwayRowProblem.PICK_UNIT.takeIf { edit?.pickUnit == true },
        )
    }

    private companion object {
        const val MAX_AMOUNT_LENGTH = 9
        const val FACTOR_TOLERANCE = 1e-9

        /** An amount as the field starts with it: "1.5", "250", "0.125", "0.333"; never rounded to zero. */
        fun amountText(amount: Double): String {
            val rounded = BigDecimal.valueOf(amount).setScale(3, RoundingMode.HALF_UP)
            val shown = if (rounded.signum() == 0) BigDecimal.valueOf(amount) else rounded
            return shown.stripTrailingZeros().toPlainString()
        }
    }
}
