package com.asmahood.sous.ui.importer

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.recipe.RecipePhotos
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.data.web.FetchResult
import com.asmahood.sous.data.web.PageFetcher
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.importer.ParsedPage
import com.asmahood.sous.engine.importer.PastedRecipeText
import com.asmahood.sous.engine.importer.RecipePageParser
import com.asmahood.sous.engine.importer.SourceUrl
import com.asmahood.sous.ui.navigation.ImportRecipe
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Where importing a shared page has got to. */
sealed interface ImportState {
    /** Looking for a saved recipe with the same source URL. */
    data object Checking : ImportState

    /** A saved recipe already has this page as its source (#16 AC6). */
    data class Duplicate(val existing: RecipeSummary) : ImportState

    /** Downloading the page and its photo. */
    data object Fetching : ImportState

    /** The device couldn't reach the site (#16 AC7). */
    data object Offline : ImportState

    /** The page has no structured recipe data; the user can paste the recipe instead (#16 AC4). */
    data object NoRecipe : ImportState

    /** The page couldn't be fetched for another reason: an HTTP error, too large, not HTML. */
    data object Failed : ImportState

    /** The shared text has no link and doesn't read as a recipe. */
    data object NoLink : ImportState

    /** The recipe is in [ImportedRecipeStore] under [token], for the recipe form. */
    data class Ready(val token: String) : ImportState
}

/**
 * Imports the page shared to Sous ([ImportRecipe.sharedText]): finds its link, checks for a saved
 * recipe with the same source (the shared link before fetching, and the page's final URL after
 * redirects), fetches and parses the page, downloads its photo (best effort), and puts the result
 * in [ImportedRecipeStore]. The recipe's source is the final URL.
 *
 * Shared text with no link that reads as a recipe (ingredients and steps) is imported as pasted
 * text, with a blank source.
 *
 * The work runs in [viewModelScope], so leaving the import cancels it.
 */
@HiltViewModel
class ImportRecipeViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val recipes: RecipeRepository,
    private val fetcher: PageFetcher,
    private val photos: RecipePhotos,
    private val store: ImportedRecipeStore,
) : ViewModel() {

    private val sharedText = savedStateHandle.toRoute<ImportRecipe>().sharedText
    private val sharedUrl = SourceUrl.extract(sharedText)

    private val _state = MutableStateFlow<ImportState>(ImportState.Checking)
    val state: StateFlow<ImportState> = _state.asStateFlow()

    /** The fetched page, held so Import anyway after the final URL's check doesn't fetch again. */
    private var page: FetchResult.Page? = null

    /** The user chose Import anyway: no more duplicate checks. */
    private var duplicateAccepted = false

    private var job: Job? = null

    /**
     * The page's URL for a recipe pasted after [ImportState.NoRecipe]: the final URL once fetched,
     * else the shared link; null when the shared text had none.
     */
    val sourceUrl: String? get() = page?.finalUrl ?: sharedUrl

    init {
        launchImport { start() }
    }

    /** From [ImportState.Duplicate]: import the page all the same. */
    fun importAnyway() {
        if (_state.value !is ImportState.Duplicate) return
        duplicateAccepted = true
        val url = sharedUrl ?: return
        launchImport { page?.let { parseAndStore(it) } ?: fetchAndImport(url) }
    }

    /** From [ImportState.Offline] or [ImportState.Failed]: fetch the page again. */
    fun retry() {
        val current = _state.value
        if (current != ImportState.Offline && current != ImportState.Failed) return
        val url = sharedUrl ?: return
        launchImport { fetchAndImport(url) }
    }

    /** A recipe the user pasted (after [ImportState.NoRecipe] or a failed fetch): hand it to the form. */
    fun importPasted(recipe: ImportedRecipe) {
        job?.cancel()
        _state.value = ImportState.Ready(store.put(recipe, photoPath = null))
    }

    /** Runs [block] as the only import job; an unexpected error ends in [ImportState.Failed]. */
    private fun launchImport(block: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't import the shared page", e)
                _state.value = ImportState.Failed
            }
        }
    }

    private suspend fun start() {
        val url = sharedUrl ?: return importLinkless()
        val duplicate = findDuplicate(url)
        if (duplicate != null) {
            _state.value = ImportState.Duplicate(duplicate)
            return
        }
        fetchAndImport(url)
    }

    private fun importLinkless() {
        val pasted = PastedRecipeText.toRecipe(sharedText)
        _state.value = if (pasted.ingredientLines.isNotEmpty() && pasted.steps.isNotEmpty()) {
            ImportState.Ready(store.put(pasted, photoPath = null))
        } else {
            ImportState.NoLink
        }
    }

    private suspend fun findDuplicate(url: String): RecipeSummary? {
        _state.value = ImportState.Checking
        return try {
            recipes.findBySourceUrl(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Import anyway: the form checks again before saving.
            Log.e(TAG, "Couldn't check for a duplicate", e)
            null
        }
    }

    private suspend fun fetchAndImport(url: String) {
        _state.value = ImportState.Fetching
        val fetched = when (val result = fetcher.fetchPage(url)) {
            is FetchResult.Page -> result
            else -> {
                _state.value = if (result == FetchResult.Offline) ImportState.Offline else ImportState.Failed
                return
            }
        }
        page = fetched
        // A shortened or redirected link: the final page may be a saved recipe's source.
        if (!duplicateAccepted && SourceUrl.normalise(fetched.finalUrl) != SourceUrl.normalise(url)) {
            val duplicate = findDuplicate(fetched.finalUrl)
            if (duplicate != null) {
                _state.value = ImportState.Duplicate(duplicate)
                return
            }
        }
        parseAndStore(fetched)
    }

    private suspend fun parseAndStore(fetched: FetchResult.Page) {
        _state.value = ImportState.Fetching
        val recipe = when (val parsed = RecipePageParser.parse(fetched.html, fetched.finalUrl)) {
            is ParsedPage.Found -> parsed.recipe
            ParsedPage.NoRecipe -> {
                _state.value = ImportState.NoRecipe
                return
            }
        }
        val photo = recipe.imageUrl?.let { downloadPhoto(it) }
        _state.value = ImportState.Ready(store.put(recipe, photo))
    }

    /** The photo at [url] saved as a recipe photo; null when anything goes wrong (it's optional). */
    private suspend fun downloadPhoto(url: String): String? = try {
        (fetcher.fetchImage(url) as? FetchResult.Image)?.let { photos.importBytes(it.bytes) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't download the recipe photo", e)
        null
    }

    private companion object {
        const val TAG = "ImportRecipeViewModel"
    }
}
