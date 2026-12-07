package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.recipes.RecipeFormFields.Companion.digitsOnly
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Creates a recipe. What's required is decided by [RecipeRepository.createRecipe]: Save sends the
 * form as it is, and the fields it reports missing are highlighted until they're edited.
 */
@HiltViewModel
class RecipeFormViewModel @Inject constructor(
    private val repository: RecipeRepository,
) : ViewModel() {

    private val initialForm = RecipeFormFields()

    /** The id for the next ingredient row; ids are never reused within a form. */
    private var nextLineId = 0L

    /** Compose state, so text fields update synchronously while typing. */
    var uiState by mutableStateOf(RecipeFormUiState(form = initialForm))
        private set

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

    fun onLineChange(id: Long, text: String) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        if (index < 0) return
        updateForm(
            uiState.form.copy(lines = lines.map { if (it.id == id) it.copy(text = text) else it }),
            RecipeField.INGREDIENTS,
        )
        uiState = uiState.copy(unlinkedLines = uiState.unlinkedLines - index)
    }

    fun onRemoveLine(id: Long) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        if (index < 0) return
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
                    is SaveRecipeResult.Saved -> uiState.copy(savedId = result.id)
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

    /** Sets the form and, when [edited] is given, clears that field's highlight. */
    private fun updateForm(form: RecipeFormFields, edited: RecipeField? = null) {
        uiState = uiState.copy(
            form = form,
            isDirty = form.content() != initialForm.content(),
            missing = if (edited == null) uiState.missing else uiState.missing - edited,
        )
    }
}
