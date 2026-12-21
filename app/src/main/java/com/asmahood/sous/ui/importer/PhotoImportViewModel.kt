package com.asmahood.sous.ui.importer

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.PhotoExtractRequest
import com.asmahood.sous.ai.gemini.GeminiAccount
import com.asmahood.sous.ai.trackWait
import com.asmahood.sous.ai.unavailableMessage
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.recipe.RecipePhotos
import com.asmahood.sous.data.tag.TagRepository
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The Import from photos sheet (#17 AC1, AC5). */
sealed interface PhotoImportSheet {

    /**
     * The pages to read, in order (JPEG bytes, already scaled down), up to [MAX_PAGES]; [adding]
     * while a picked or taken photo is being read, and the [problem] with the last one, if any.
     */
    data class Pages(
        val pages: List<ByteArray>,
        val adding: Boolean = false,
        val problem: PageProblem? = null,
    ) : PhotoImportSheet {
        /** How many more pages can be added. */
        val room: Int get() = (MAX_PAGES - pages.size).coerceAtLeast(0)
    }

    /**
     * AI is reading the pages; [model] answers, null if unknown; [hint] says how long to expect or
     * that it's slow or retrying (#349). Cancel goes back to [Pages].
     */
    data class Asking(val model: String?, val hint: AiWaitHint = AiWaitHint.CLOUD) : PhotoImportSheet

    /** The read gave nothing usable: Try again, or enter the recipe by hand. */
    data object Failed : PhotoImportSheet

    /** AI can't run now, for [reason] (a string resource), null when there's no better word for it. */
    data class Unavailable(val reason: Int?) : PhotoImportSheet

    /** Why the last page wasn't added. */
    enum class PageProblem {
        /** It couldn't be read as an image. */
        UNREADABLE,

        /** There's no camera app to take it. */
        NO_CAMERA,
    }

    companion object {
        /** The most pages one recipe takes. */
        const val MAX_PAGES = 6
    }
}

/**
 * Runs Import from photos (#17): the user takes or picks the recipe's pages, each read and scaled
 * down straight away ([RecipePhotos.readPage], [RecipePhotos.readCapture]); Read recipe sends them
 * to cloud AI ([AiRouter.extractRecipeFromPhotos]) and shows it running, with Cancel back to the
 * pages. When the cloud AI is waiting for its one-time data notice, Read recipe shows the notice
 * first ([notice]), as Suggest something new does. A recipe read goes into [ImportedRecipeStore]
 * with source AI, the pages and what AI was unsure of ([PhotoDraftMapping]), and its token is
 * emitted on [openForm]. When the read fails or AI can't run, Try again reads again, and Enter it
 * myself opens an empty form with the pages to look at (AC5).
 */
@HiltViewModel
class PhotoImportViewModel @Inject constructor(
    private val router: AiRouter,
    private val photos: RecipePhotos,
    private val tags: TagRepository,
    private val store: ImportedRecipeStore,
    private val gemini: GeminiAccount,
) : ViewModel() {

    /** Whether From photos shows: AI can read photos, or can once the cloud notice is accepted. */
    val available: StateFlow<Boolean> =
        router.availability(AiTask.PHOTO_EXTRACT)
            .map { it == AiAvailability.Available || it == AiAvailability.NeedsConsent }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    private val _sheet = MutableStateFlow<PhotoImportSheet?>(null)

    /** The sheet, while it's open. */
    val sheet: StateFlow<PhotoImportSheet?> = _sheet.asStateFlow()

    private val _notice = MutableStateFlow(false)

    /** Whether the cloud AI's one-time data notice is showing over the sheet. */
    val notice: StateFlow<Boolean> = _notice.asStateFlow()

    private val _openForm = Channel<String>(Channel.BUFFERED)

    /** Emits an [ImportedRecipeStore] token for the recipe form to open with. */
    val openForm: Flow<String> = _openForm.receiveAsFlow()

    private var pages: List<ByteArray> = emptyList()
    private var addJob: Job? = null
    private var job: Job? = null

    /** Opens the sheet with no pages. */
    fun open() {
        cancelAll()
        pages = emptyList()
        _notice.value = false
        _sheet.value = PhotoImportSheet.Pages(pages)
    }

    /** The uri the camera writes a page to. */
    fun captureUri(): Uri = photos.captureUri()

    /** The photo picker's result: the photos picked, in order (empty when the user backed out). */
    fun onPagesPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        addPages { uris.map { photos.readPage(it) } }
    }

    /** The camera's result: true when it wrote a photo to [captureUri]. */
    fun onPageTaken(success: Boolean) {
        if (success) {
            addPages { listOf(photos.readCapture()) }
        } else {
            viewModelScope.launch { photos.discardCapture() }
        }
    }

    /** Take photo found no camera app. */
    fun onCameraUnavailable() {
        val shown = _sheet.value as? PhotoImportSheet.Pages ?: return
        _sheet.value = shown.copy(problem = PhotoImportSheet.PageProblem.NO_CAMERA)
    }

    private fun addPages(read: suspend () -> List<ByteArray?>) {
        val shown = _sheet.value as? PhotoImportSheet.Pages ?: return
        _sheet.value = shown.copy(adding = true, problem = null)
        addJob = viewModelScope.launch {
            val read = orNull { read() } ?: listOf(null)
            pages = (pages + read.filterNotNull()).take(PhotoImportSheet.MAX_PAGES)
            if (_sheet.value is PhotoImportSheet.Pages) {
                val problem = PhotoImportSheet.PageProblem.UNREADABLE.takeIf { read.any { it == null } }
                _sheet.value = PhotoImportSheet.Pages(pages, problem = problem)
            }
        }
    }

    /** Removes page [index]. */
    fun onRemovePage(index: Int) {
        if (_sheet.value !is PhotoImportSheet.Pages || index !in pages.indices) return
        pages = pages.filterIndexed { i, _ -> i != index }
        _sheet.value = (_sheet.value as PhotoImportSheet.Pages).copy(pages = pages, problem = null)
    }

    /** Read recipe, and Try again: reads the pages, or shows the notice first. */
    fun onRead() {
        if (pages.isEmpty()) return
        job?.cancel()
        job = viewModelScope.launch {
            if (router.availability(AiTask.PHOTO_EXTRACT).first() == AiAvailability.NeedsConsent) {
                showPagesWithNotice()
            } else {
                read()
            }
        }
    }

    /** Turn on in the notice: accepts it (remembered, as in Settings > AI) and reads. */
    fun onNoticeAccept() {
        _notice.value = false
        job?.cancel()
        job = viewModelScope.launch {
            gemini.setAccepted(true)
            read()
        }
    }

    /** Not now in the notice: nothing is sent; back to the pages. */
    fun onNoticeDismiss() {
        _notice.value = false
        _sheet.value = PhotoImportSheet.Pages(pages)
    }

    private fun showPagesWithNotice() {
        _sheet.value = PhotoImportSheet.Pages(pages)
        _notice.value = true
    }

    private suspend fun read() {
        val sent = pages
        _sheet.value = PhotoImportSheet.Asking(model = null)
        val start = AiWait(orNull { answeringModel() }, cloud = true)
        val result = orNull { trackWait(start, ::showWait) { router.extractRecipeFromPhotos(PhotoExtractRequest(sent)) } }
        when (result) {
            is AiResult.Success -> {
                val cuisines = orNull { tags.observeCuisines().first().map { it.name } }.orEmpty()
                toForm(PhotoDraftMapping.toEntry(result.value, sent, cuisines))
            }
            is AiResult.Unavailable -> if (result.availability == AiAvailability.NeedsConsent) {
                showPagesWithNotice()
            } else {
                _sheet.value = PhotoImportSheet.Unavailable(result.availability.unavailableMessage())
            }
            is AiResult.Failed, null -> _sheet.value = PhotoImportSheet.Failed
        }
    }

    /** Shows [wait] while the read is still showing as running. */
    private fun showWait(wait: AiWait) {
        _sheet.update { (it as? PhotoImportSheet.Asking)?.copy(model = wait.model ?: it.model, hint = wait.hint) ?: it }
    }

    /** The cloud model that reads photos now ("Gemini"); null when none can. */
    private suspend fun answeringModel(): String? = router.providers().map { statuses ->
        statuses.firstOrNull { AiTask.PHOTO_EXTRACT in it.provider.tasks && it.availability == AiAvailability.Available }?.provider?.name
    }.distinctUntilChanged().first()

    /** Cancel while reading: back to the pages, still there. */
    fun onCancel() {
        job?.cancel()
        job = null
        _sheet.value = PhotoImportSheet.Pages(pages)
    }

    /** Enter it myself (AC5): an empty recipe form with the pages to look at. */
    fun onEnterManually() {
        toForm(PhotoDraftMapping.manualEntry(pages))
    }

    private fun toForm(entry: ImportedRecipeEntry) {
        val token = store.put(entry)
        onDismiss()
        _openForm.trySend(token)
    }

    /** Close, or the sheet dismissed: stops a running read and drops the pages. */
    fun onDismiss() {
        cancelAll()
        pages = emptyList()
        _notice.value = false
        _sheet.value = null
    }

    private fun cancelAll() {
        job?.cancel()
        job = null
        addJob?.cancel()
        addJob = null
    }

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
