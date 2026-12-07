package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.recipes.RecipeFormFields.Companion.digitsOnly
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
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

/**
 * Creates a recipe. What's required is decided by [RecipeRepository.createRecipe]: Save sends the
 * form as it is, and the fields it reports missing are highlighted until they're edited.
 *
 * Each ingredient row is linked to the catalog as it's typed: the catalog's best match
 * ([CatalogRepository.suggestMatch]) is linked straight away, and the user can change it, or pick
 * one when there's no best match, in the picker. Once the recipe saves, the ingredient text of
 * each row whose match the user changed is learned as an alias of the chosen ingredient.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecipeFormViewModel @Inject constructor(
    private val repository: RecipeRepository,
    private val catalog: CatalogRepository,
) : ViewModel() {

    private val initialForm = RecipeFormFields()

    /** The id for the next ingredient row; ids are never reused within a form. */
    private var nextLineId = 0L

    /** Compose state, so text fields update synchronously while typing. */
    var uiState by mutableStateOf(RecipeFormUiState(form = initialForm))
        private set

    /** The pending match lookup per row id, replaced as the row's ingredient text changes. */
    private val suggestionJobs = mutableMapOf<Long, Job>()

    /** The picker's search text, feeding [pickerJob]. */
    private val pickerQuery = MutableStateFlow("")
    private var pickerJob: Job? = null

    /** The row "Add as a new ingredient" was chosen for, until New ingredient returns. */
    private var newIngredientLineId: Long? = null

    private val _saveFailures = Channel<Unit>(Channel.BUFFERED)

    /** Emits when a save fails in the database; the screen says so and the form stays as it was. */
    val saveFailures: Flow<Unit> = _saveFailures.receiveAsFlow()

    fun onNameChange(name: String) = updateForm(uiState.form.copy(name = name), RecipeField.NAME)

    fun onTypeChange(type: RecipeType) = updateForm(uiState.form.copy(type = type), RecipeField.TYPE)

    fun onServingsChange(text: String) =
        updateForm(uiState.form.copy(servings = digitsOnly(text)), RecipeField.SERVINGS)

    fun onPrepMinutesChange(text: String) = updateForm(uiState.form.copy(prepMinutes = digitsOnly(text)))

    fun onCookMinutesChange(text: String) = updateForm(uiState.form.copy(cookMinutes = digitsOnly(text)))

    fun onLeftoversKeepDaysChange(text: String) =
        updateForm(uiState.form.copy(leftoversKeepDays = digitsOnly(text)))

    fun onFreezesWellChange(freezesWell: Boolean) = updateForm(uiState.form.copy(freezesWell = freezesWell))

    /** Adds an empty row at the end and focuses it. */
    fun onAddLine() {
        val row = IngredientLineRow(id = nextLineId++)
        updateForm(uiState.form.copy(lines = uiState.form.lines + row), RecipeField.INGREDIENTS)
        uiState = uiState.copy(focusLineId = row.id)
    }

    /**
     * Updates the row's text. Its link stays while the ingredient words name the same thing
     * ("2 scallions" → "3 scallions, sliced"); otherwise it's dropped and the catalog is asked again.
     */
    fun onLineChange(id: Long, text: String) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        if (index < 0) return
        val old = lines[index]
        var row = old.copy(text = text)
        val matched = old.matchedText
        if (matched == null || !row.sameIngredientText(matched)) {
            row = IngredientLineRow(id = id, text = text)
            suggest(row)
        }
        updateForm(uiState.form.copy(lines = lines.map { if (it.id == id) row else it }), RecipeField.INGREDIENTS)
        uiState = uiState.copy(unlinkedLines = uiState.unlinkedLines - index)
    }

    /**
     * Looks up [row]'s match after a short pause, so typing doesn't run one lookup per key. The
     * answer is dropped if the row's ingredient text has changed by then.
     */
    private fun suggest(row: IngredientLineRow) {
        suggestionJobs.remove(row.id)?.cancel()
        val text = row.ingredientText
        if (text.isEmpty()) return
        suggestionJobs[row.id] = viewModelScope.launch {
            delay(SUGGEST_DELAY_MS)
            val suggestion = catalog.suggestMatch(text)
            val best = suggestion.best
            updateLine(row.id) { current ->
                if (current.matchedText != null || current.ingredientText != text) return@updateLine current
                current.copy(
                    link = best?.let { LineLink(it.id, it.name) },
                    matchedText = text,
                    suggestedId = best?.id,
                    candidates = suggestion.candidates,
                )
            }
            suggestionJobs.remove(row.id)
        }
    }

    /** Replaces the row with [id] by [change] of it, clearing its unlinked error once linked. */
    private fun updateLine(id: Long, change: (IngredientLineRow) -> IngredientLineRow) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        if (index < 0) return
        val row = change(lines[index])
        if (row == lines[index]) return
        updateForm(uiState.form.copy(lines = lines.map { if (it.id == id) row else it }))
        if (row.link != null) uiState = uiState.copy(unlinkedLines = uiState.unlinkedLines - index)
    }

    /** Links the row with [lineId] to the ingredient the user chose. */
    private fun link(lineId: Long, ingredientId: Long, name: String) {
        suggestionJobs.remove(lineId)?.cancel()
        updateLine(lineId) { row ->
            row.copy(
                link = LineLink(ingredientId, name),
                // A pick made before the lookup answered is for the text as it is now.
                matchedText = row.matchedText ?: row.ingredientText,
                userPicked = true,
            )
        }
    }

    // ---- Picker ------------------------------------------------------------------------------

    /** Opens the picker for the row with [lineId], searching for its ingredient text. */
    fun onOpenPicker(lineId: Long) {
        val row = uiState.form.lines.firstOrNull { it.id == lineId } ?: return
        val query = row.ingredientText
        uiState = uiState.copy(picker = LinePickerState(lineId = lineId, query = query))
        pickerQuery.value = query
        pickerJob?.cancel()
        pickerJob = viewModelScope.launch {
            val searches = pickerQuery.map { it.trim() }.distinctUntilChanged().flatMapLatest { q ->
                if (q.isEmpty()) flowOf(q to emptyList()) else catalog.search(q).map { q to it }
            }
            combine(searches, catalog.observeAliases(), catalog.observeCatalog()) { (q, matches), aliases, groups ->
                val categories = groups.associate { it.category.id to it.category.name }
                // The suggestion's shortlist first while the search is still the row's own text.
                val first = if (q == query) row.candidates else emptyList()
                (first + matches).distinctBy { it.id }.map { ingredient ->
                    IngredientPickerRow(
                        id = ingredient.id,
                        name = ingredient.name,
                        aliases = aliases[ingredient.id].orEmpty(),
                        detail = categories[ingredient.categoryId],
                    )
                }
            }.collect { rows ->
                uiState.picker?.let { uiState = uiState.copy(picker = it.copy(rows = rows)) }
            }
        }
    }

    fun onPickerQueryChange(query: String) {
        val picker = uiState.picker ?: return
        uiState = uiState.copy(picker = picker.copy(query = query))
        pickerQuery.value = query
    }

    /** Links the picker's row to the ingredient with [ingredientId] and closes the picker. */
    fun onPick(ingredientId: Long) {
        val picker = uiState.picker ?: return
        val name = picker.rows.firstOrNull { it.id == ingredientId }?.name ?: return
        link(picker.lineId, ingredientId, name)
        onDismissPicker()
    }

    fun onDismissPicker() {
        pickerJob?.cancel()
        pickerJob = null
        uiState = uiState.copy(picker = null)
    }

    /**
     * "Add as a new ingredient" in the picker: closes it and remembers its row, which
     * [onNewIngredient] links once New ingredient returns.
     */
    fun onAddNewIngredient() {
        val picker = uiState.picker ?: return
        newIngredientLineId = picker.lineId
        onDismissPicker()
    }

    /** New ingredient returned [ingredientId]: links it to the row it was added for. */
    fun onNewIngredient(ingredientId: Long) {
        val lineId = newIngredientLineId ?: return
        newIngredientLineId = null
        viewModelScope.launch {
            val name = catalog.observeIngredient(ingredientId).first()?.ingredient?.name ?: return@launch
            link(lineId, ingredientId, name)
        }
    }

    fun onRemoveLine(id: Long) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        if (index < 0) return
        suggestionJobs.remove(id)?.cancel()
        updateForm(uiState.form.copy(lines = lines.filterNot { it.id == id }))
        uiState = uiState.copy(
            unlinkedLines = uiState.unlinkedLines.filter { it != index }.map { if (it > index) it - 1 else it },
        )
    }

    /**
     * The keyboard's Next on a row: from the last row, adds a new one unless the last is blank;
     * from any other row, moves to the next.
     */
    fun onLineNext(id: Long) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        when {
            index < 0 -> return
            index < lines.lastIndex -> uiState = uiState.copy(focusLineId = lines[index + 1].id)
            lines[index].text.isNotBlank() -> onAddLine()
        }
    }

    /** The screen has moved focus to [RecipeFormUiState.focusLineId]. */
    fun onLineFocused() {
        uiState = uiState.copy(focusLineId = null)
    }

    fun save() {
        val state = uiState
        if (state.isSaving || state.savedId != null) return
        uiState = state.copy(isSaving = true)
        viewModelScope.launch {
            try {
                uiState = when (val result = repository.createRecipe(state.form.toDraft())) {
                    is SaveRecipeResult.Saved -> {
                        learnAliases(state.form.lines)
                        uiState.copy(savedId = result.id)
                    }
                    is SaveRecipeResult.Invalid ->
                        uiState.copy(missing = result.missing, unlinkedLines = result.unlinkedLines)
                }
            } catch (e: SQLiteException) {
                // Nothing was saved; the form stays as entered so the user can try again.
                _saveFailures.send(Unit)
            } finally {
                uiState = uiState.copy(isSaving = false)
            }
        }
    }

    /**
     * Teaches the catalog the ingredient text of each row whose match the user changed, so the
     * next recipe with that text matches it. Learning is a convenience and the recipe is already
     * saved, so a row that fails is skipped: its text will simply be suggested again next time.
     */
    private suspend fun learnAliases(lines: List<IngredientLineRow>) {
        lines.filter { it.correctsSuggestion }.forEach { row ->
            try {
                catalog.learnAlias(row.link!!.ingredientId, row.ingredientText)
            } catch (e: SQLiteException) {
                // Skipped; see above.
            }
        }
    }

    /** Sets the form and, when [edited] is given, clears that field's highlight. */
    private fun updateForm(form: RecipeFormFields, edited: RecipeField? = null) {
        uiState = uiState.copy(
            form = form,
            isDirty = form.content() != initialForm.content(),
            missing = if (edited == null) uiState.missing else uiState.missing - edited,
        )
    }

    private companion object {
        /** How long typing pauses before a row's match is looked up. */
        const val SUGGEST_DELAY_MS = 300L
    }
}
