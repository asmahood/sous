package com.asmahood.sous.ui.recipes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.trackWait
import com.asmahood.sous.ai.unavailableMessage
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Where Suggest a rub (or marinade) was chosen (#51 AC1): a base recipe seasoned with a [type]
 * ([RecipeType.SPICE_RUB] or [RecipeType.MARINADE]), with its main [protein], first [cuisine] and
 * the [portions] shown; or the library ([fromLibrary]), with no base, where the user can pick a
 * protein and amounts are for the household's dinner portions ([portions] null).
 */
data class RubBase(
    val type: RecipeType,
    val protein: Protein? = null,
    val cuisine: String? = null,
    val portions: Int? = null,
    val fromLibrary: Boolean = false,
)

/** The Suggest a rub (or marinade) sheet (#51 AC2, AC3), for [type]. */
sealed interface SuggestRubSheet {
    val type: RecipeType

    /**
     * Before asking: the base's [baseProtein] and [baseCuisine] ("For: chicken · Mexican"), the
     * protein picked ([pickProtein] from the library, where there's no base), and the [cuisine]
     * picked among [cuisines] (null for any).
     */
    data class Setup(
        override val type: RecipeType,
        val baseProtein: Protein?,
        val baseCuisine: String?,
        val pickProtein: Boolean,
        val protein: Protein?,
        val cuisines: List<String>,
        val cuisine: String?,
    ) : SuggestRubSheet

    /** The request is running (~20 s on the phone); [model] answers, null if unknown. Cancel goes back to [Setup]. */
    data class Asking(
        override val type: RecipeType,
        val model: String?,
        /** How long to expect, or that it's slow or retrying after a fallback to the cloud (#349). */
        val hint: AiWaitHint = AiWaitHint.ON_DEVICE,
    ) : SuggestRubSheet

    /** Up to 3 ideas, each to save. */
    data class Ideas(override val type: RecipeType, val ideas: List<RubIdeaView>) : SuggestRubSheet

    /** AI answered with nothing new; Try again. */
    data class NoIdeas(override val type: RecipeType) : SuggestRubSheet

    /** The request gave nothing usable; Try again. */
    data class Failed(override val type: RecipeType) : SuggestRubSheet

    /** AI can't run now, for [reason] (a string resource), null when there's no better word for it. */
    data class Unavailable(override val type: RecipeType, val reason: Int?) : SuggestRubSheet
}

/** One idea as shown: what it [suits], its [lines] with their stock status, what's [missing] and its [steps]. */
data class RubIdeaView(
    val name: String,
    val suits: List<Protein>,
    val lines: List<DraftLine>,
    val missing: List<String>,
    val steps: List<String>,
)

/**
 * Runs the Suggest a rub (or marinade) sheet (#51 AC1-AC4) for the recipe view and the library.
 *
 * [open] shows the setup for a [RubBase]; Suggest asks [AiRubs] and shows the request running, then
 * the ideas, none, or what went wrong. Cancel stops the request and goes back to the setup;
 * dismissing the sheet stops it too. Save puts the idea in [ImportedRecipeStore] as a Spice rub or
 * Marinade with source AI, the proteins it suits (the base's when AI named none) and a catalog
 * cuisine (AI's when it's one, else the one picked), closes the sheet and emits the token on
 * [openForm], for the recipe form (#319 path) to review and save.
 */
@HiltViewModel
class SuggestRubViewModel @Inject constructor(
    private val aiRubs: AiRubs,
    private val tags: TagRepository,
    private val settings: SettingsRepository,
    private val store: ImportedRecipeStore,
) : ViewModel() {

    /** Whether AI can suggest rubs and marinades now, so the entry points show. */
    val available: StateFlow<Boolean> =
        aiRubs.availability()
            .map { it == AiAvailability.Available }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    private val _sheet = MutableStateFlow<SuggestRubSheet?>(null)

    /** The sheet, while it's open. */
    val sheet: StateFlow<SuggestRubSheet?> = _sheet.asStateFlow()

    private val _openForm = Channel<String>(Channel.BUFFERED)

    /** Emits an [ImportedRecipeStore] token when an idea is saved: open the recipe form with it. */
    val openForm: Flow<String> = _openForm.receiveAsFlow()

    private var base: RubBase? = null
    private var setup: SuggestRubSheet.Setup? = null
    private var ideas: List<RubIdea> = emptyList()
    private var portions: Int = 1
    private var askJob: Job? = null

    /** Opens the setup for [base]. */
    fun open(base: RubBase) {
        askJob?.cancel()
        this.base = base
        ideas = emptyList()
        viewModelScope.launch {
            val cuisines = try {
                tags.observeCuisines().first().map { it.name }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            val shown = SuggestRubSheet.Setup(
                type = base.type,
                baseProtein = base.protein?.takeUnless { base.fromLibrary || it == Protein.NONE },
                baseCuisine = base.cuisine.takeUnless { base.fromLibrary },
                pickProtein = base.fromLibrary,
                protein = null,
                cuisines = cuisines,
                // The base's own cuisine starts picked, when it's one on offer.
                cuisine = cuisines.firstOrNull { it.equals(base.cuisine, ignoreCase = true) }.takeUnless { base.fromLibrary },
            )
            setup = shown
            _sheet.value = shown
        }
    }

    fun onProteinChange(protein: Protein?) = updateSetup { it.copy(protein = protein) }

    fun onCuisineChange(cuisine: String?) = updateSetup { it.copy(cuisine = cuisine) }

    private fun updateSetup(change: (SuggestRubSheet.Setup) -> SuggestRubSheet.Setup) {
        val current = _sheet.value as? SuggestRubSheet.Setup ?: return
        val changed = change(current)
        setup = changed
        _sheet.value = changed
    }

    /** Suggest (and Try again): asks AI with the setup as picked. */
    fun onSuggest() {
        val base = base ?: return
        val picked = setup ?: return
        askJob?.cancel()
        ideas = emptyList()
        _sheet.value = SuggestRubSheet.Asking(base.type, model = null)
        askJob = viewModelScope.launch {
            val start = AiWait(aiRubs.answeringModel().first(), cloud = false)
            val result = try {
                portions = base.portions ?: settings.settings.first().dinnerPortions
                val ask = RubAsk(
                    type = base.type,
                    protein = if (base.fromLibrary) picked.protein else picked.baseProtein,
                    baseCuisine = picked.baseCuisine,
                    chosenCuisine = picked.cuisine,
                    portions = portions,
                )
                trackWait(start, ::showWait) { aiRubs.suggest(ask) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            _sheet.value = when (result) {
                is AiResult.Success -> {
                    ideas = result.value
                    if (result.value.isEmpty()) SuggestRubSheet.NoIdeas(base.type) else SuggestRubSheet.Ideas(base.type, result.value.map { it.toView() })
                }
                is AiResult.Unavailable -> SuggestRubSheet.Unavailable(base.type, result.availability.unavailableMessage())
                is AiResult.Failed, null -> SuggestRubSheet.Failed(base.type)
            }
        }
    }

    /** Shows [wait] while the request is still showing as running. */
    private fun showWait(wait: AiWait) {
        _sheet.update { (it as? SuggestRubSheet.Asking)?.copy(model = wait.model ?: it.model, hint = wait.hint) ?: it }
    }

    /** The running request's Cancel: stops it and goes back to the setup. */
    fun onCancel() {
        askJob?.cancel()
        askJob = null
        _sheet.value = setup
    }

    /** The sheet's Close, or the sheet dismissed: stops a running request and closes it. */
    fun onDismiss() {
        askJob?.cancel()
        askJob = null
        ideas = emptyList()
        _sheet.value = null
    }

    /** Save on idea [index] (#51 AC4): to the recipe form, as a rub or marinade with source AI. */
    fun onSave(index: Int) {
        val base = base ?: return
        val idea = ideas.getOrNull(index) ?: return
        val picked = setup
        val draft = idea.draft
        val protein = (if (base.fromLibrary) picked?.protein else picked?.baseProtein)?.takeUnless { it == Protein.NONE }
        val cuisines = picked?.cuisines.orEmpty()
        val cuisine = cuisines.firstOrNull { it.equals(draft.cuisine?.trim(), ignoreCase = true) } ?: picked?.cuisine
        val recipe = ImportedRecipe(
            name = draft.name.trim(),
            servings = portions,
            prepMinutes = null,
            cookMinutes = null,
            totalMinutes = null,
            ingredientLines = draft.ingredientLines,
            steps = draft.steps,
            imageUrl = null,
            sourceUrl = "",
        )
        val token = store.put(
            ImportedRecipeEntry(
                recipe = recipe,
                photoPath = null,
                type = base.type,
                suits = draft.suits.ifEmpty { setOfNotNull(protein) },
                cuisine = cuisine,
                source = RecipeSource.AI,
            ),
        )
        onDismiss()
        _openForm.trySend(token)
    }

    private fun RubIdea.toView(): RubIdeaView = RubIdeaView(
        name = draft.name.trim(),
        suits = draft.suits.sortedBy { it.ordinal },
        lines = lines,
        missing = missing,
        steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
    )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
