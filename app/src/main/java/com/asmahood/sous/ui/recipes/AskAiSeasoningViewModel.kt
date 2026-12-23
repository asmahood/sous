package com.asmahood.sous.ui.recipes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiWait
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.trackWait
import com.asmahood.sous.ai.unavailableMessage
import com.asmahood.sous.engine.model.Seasoning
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

/** The Ask AI sheet over the seasoning picker (#390), for a dish seasoned as [kind]. */
sealed interface AskAiSheet {
    val kind: Seasoning

    /** The request is running; [model] answers, null if unknown. Cancel goes back to the picker. */
    data class Asking(override val kind: Seasoning, val model: String?, val hint: AiWaitHint = AiWaitHint.CLOUD) : AskAiSheet

    /**
     * Up to 3 [ideas] for [dish]; [busy] while one is being saved. [hours] asks "Marinate <dish>
     * for N hours?" before a new marinade is used, when the dish has no time.
     */
    data class Ideas(
        override val kind: Seasoning,
        val dish: String,
        val ideas: List<SeasoningIdeaView>,
        val busy: Boolean = false,
        val hours: HoursPrompt? = null,
        /** Saving a new one failed: the sheet says so and stays open. */
        val saveFailed: Boolean = false,
    ) : AskAiSheet

    /** Nothing to show: AI had no ideas, or [allDropped] every one it gave couldn't be used. Try again. */
    data class NoIdeas(override val kind: Seasoning, val allDropped: Boolean) : AskAiSheet

    /** The request gave nothing usable; Try again. */
    data class Failed(override val kind: Seasoning) : AskAiSheet

    /** AI can't run now, for [reason] (a string resource), null when there's no better word for it. */
    data class Unavailable(override val kind: Seasoning, val reason: Int?) : AskAiSheet
}

/** "Marinate [dish] for [hours] hours?" for idea [index]. */
data class HoursPrompt(val index: Int, val dish: String, val hours: Double)

/**
 * One idea as shown: [fromLibrary] or new, its [name] and [reason]; a new one also shows its
 * [lines] with their stock status, what's [missing], its [steps] and the [marinateHours] AI
 * suggested ([dishHoursWin] when the dish's own time is used instead).
 */
data class SeasoningIdeaView(
    val name: String,
    val reason: String?,
    val fromLibrary: Boolean,
    val lines: List<DraftLine> = emptyList(),
    val missing: List<String> = emptyList(),
    val steps: List<String> = emptyList(),
    val marinateHours: Double? = null,
    val dishHoursWin: Boolean = false,
)

/**
 * Runs Ask AI in the seasoning picker (#390, design section 6) for every host that shows the
 * picker: the host passes [open] as the picker's `onAskAi` while [available], and shows
 * [AskAiSeasoningSheet], which hands the chosen recipe id to the host's own seasoning choice.
 *
 * [open] asks [AiSeasoningIdeas] at once and shows the request running, then the ideas, none, or
 * what went wrong. Use this on a library idea chooses it. On a new idea it saves the idea as a
 * trial and chooses it; for a new marinade with suggested hours on a dish with no time, it first
 * asks "Marinate <dish> for N hours?": OK saves the (edited) hours on the dish, Skip doesn't, and
 * both go on. Dismissing the sheet stops a running request.
 */
@HiltViewModel
class AskAiSeasoningViewModel @Inject constructor(
    private val ideas: AiSeasoningIdeas,
) : ViewModel() {

    /** Whether a cloud AI can answer now, so Ask AI shows in the picker. */
    val available: StateFlow<Boolean> =
        ideas.availability()
            .map { it == AiAvailability.Available }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    private val _sheet = MutableStateFlow<AskAiSheet?>(null)

    /** The sheet, while it's open. */
    val sheet: StateFlow<AskAiSheet?> = _sheet.asStateFlow()

    private val _chosen = Channel<Long>(Channel.BUFFERED)

    /** Emits the recipe id chosen (a library one, or a new trial): the host sets it on the dish. */
    val chosen: Flow<Long> = _chosen.receiveAsFlow()

    private var ask: AskAiSeasoning? = null
    private var answer: SeasoningIdeas? = null
    private var job: Job? = null

    /** Ask AI for [request]. */
    fun open(request: AskAiSeasoning) {
        ask = request
        onTryAgain()
    }

    /** Asks again (Try again, or straight after [open]). */
    fun onTryAgain() {
        val request = ask ?: return
        job?.cancel()
        answer = null
        _sheet.value = AskAiSheet.Asking(request.kind, model = null)
        job = viewModelScope.launch {
            val start = AiWait(ideas.answeringModel().first(), cloud = true)
            val result = try {
                trackWait(start, ::showWait) { ideas.suggest(request) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            _sheet.value = when (result) {
                is AiResult.Success -> {
                    val value = result.value
                    answer = value
                    if (value.ideas.isEmpty()) {
                        AskAiSheet.NoIdeas(request.kind, value.allDropped)
                    } else {
                        AskAiSheet.Ideas(request.kind, value.dish, value.ideas.map { it.toView(value.dishHasMarinateTime) })
                    }
                }
                is AiResult.Unavailable -> AskAiSheet.Unavailable(request.kind, result.availability.unavailableMessage())
                is AiResult.Failed, null -> AskAiSheet.Failed(request.kind)
            }
        }
    }

    private fun showWait(wait: AiWait) {
        _sheet.update { (it as? AskAiSheet.Asking)?.copy(model = wait.model ?: it.model, hint = wait.hint) ?: it }
    }

    /** Use this on idea [index]. */
    fun onUse(index: Int) {
        val shown = _sheet.value as? AskAiSheet.Ideas ?: return
        if (shown.busy) return
        val value = answer ?: return
        when (val idea = value.ideas.getOrNull(index) ?: return) {
            is SeasoningIdea.FromLibrary -> choose(idea.recipeId)
            is SeasoningIdea.New -> {
                val hours = idea.marinateHours
                if (hours != null && !value.dishHasMarinateTime) {
                    _sheet.value = shown.copy(hours = HoursPrompt(index, value.dish, hours), saveFailed = false)
                } else {
                    saveTrial(index, hours = null)
                }
            }
        }
    }

    /** The hours prompt's OK, with the [hours] as (maybe) edited. */
    fun onConfirmHours(hours: Double) {
        val prompt = (_sheet.value as? AskAiSheet.Ideas)?.hours ?: return
        saveTrial(prompt.index, hours.takeIf { it > 0 && it.isFinite() })
    }

    /** The hours prompt's Skip: use the idea without saving a time on the dish. */
    fun onSkipHours() {
        val prompt = (_sheet.value as? AskAiSheet.Ideas)?.hours ?: return
        saveTrial(prompt.index, hours = null)
    }

    /** The hours prompt dismissed: back to the ideas. */
    fun onDismissHours() {
        _sheet.update { (it as? AskAiSheet.Ideas)?.copy(hours = null) ?: it }
    }

    private fun saveTrial(index: Int, hours: Double?) {
        val request = ask ?: return
        val idea = answer?.ideas?.getOrNull(index) as? SeasoningIdea.New ?: return
        _sheet.update { (it as? AskAiSheet.Ideas)?.copy(busy = true, hours = null, saveFailed = false) ?: it }
        job = viewModelScope.launch {
            val id = try {
                if (hours != null) ideas.setMarinateHours(request.baseId, hours)
                ideas.saveTrial(request, idea)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (id == null) {
                _sheet.update { (it as? AskAiSheet.Ideas)?.copy(busy = false, saveFailed = true) ?: it }
            } else {
                choose(id)
            }
        }
    }

    private fun choose(id: Long) {
        _chosen.trySend(id)
        close()
    }

    /** The sheet's Close or Cancel, or the sheet dismissed: stops a running request and closes it. */
    fun onDismiss() {
        job?.cancel()
        close()
    }

    private fun close() {
        job = null
        answer = null
        _sheet.value = null
    }

    private fun SeasoningIdea.toView(dishHasTime: Boolean): SeasoningIdeaView = when (this) {
        is SeasoningIdea.FromLibrary -> SeasoningIdeaView(name, reason, fromLibrary = true)
        is SeasoningIdea.New -> SeasoningIdeaView(
            name = name,
            reason = reason,
            fromLibrary = false,
            lines = lines,
            missing = missing,
            steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
            marinateHours = marinateHours,
            dishHoursWin = marinateHours != null && dishHasTime,
        )
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
