package com.asmahood.sous.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import com.asmahood.sous.data.week.SkipReason
import com.asmahood.sous.data.week.SkippedSession
import com.asmahood.sous.ui.plan.TooLateUi
import com.asmahood.sous.ui.plan.WeekAccepted
import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Accepting a Plan my week draft (#37 AC9) closes the draft and its setup and hands what was
// written to the Plan tab, which reports it in a snackbar with WeekAcceptedResultEffect.

private const val WEEK_ACCEPTED_RESULT_KEY = "week_accepted_result"

/** Hands [result] to the Plan tab and returns to it, closing the draft and the setup under it. */
fun NavController.returnWeekAccepted(result: WeekAccepted) {
    val planHome = runCatching { getBackStackEntry<PlanHome>() }.getOrNull()
    planHome?.savedStateHandle?.set(WEEK_ACCEPTED_RESULT_KEY, Json.encodeToString(WeekAcceptedDto.of(result)))
    if (!popBackStack<PlanMyWeek>(inclusive = true)) popBackStack()
}

/**
 * Calls [onResult] with the accepted week returned to this destination, once: the result is
 * cleared as it is delivered, so recomposition or rotation doesn't repeat it.
 */
@Composable
fun NavBackStackEntry.WeekAcceptedResultEffect(onResult: (WeekAccepted) -> Unit) {
    val handle = savedStateHandle
    val encoded by handle.getStateFlow<String?>(WEEK_ACCEPTED_RESULT_KEY, null).collectAsStateWithLifecycle()
    val currentOnResult by rememberUpdatedState(onResult)
    LaunchedEffect(encoded) {
        val json = encoded ?: return@LaunchedEffect
        handle.remove<String>(WEEK_ACCEPTED_RESULT_KEY)
        currentOnResult(Json.decodeFromString<WeekAcceptedDto>(json).toWeekAccepted())
    }
}

/** [WeekAccepted] as saved state: dates as ISO dates, enums by name. */
@Serializable
private data class WeekAcceptedDto(
    val sessions: Int,
    val skipped: List<SkippedDto>,
    val keptSlots: List<SlotDto>,
    val tooLate: List<TooLateDto> = emptyList(),
) {
    fun toWeekAccepted() = WeekAccepted(
        sessions,
        skipped.map { it.toSkipped() },
        keptSlots.map { it.toSlotRef() },
        tooLate.map { it.toTooLate() },
    )

    companion object {
        fun of(result: WeekAccepted) = WeekAcceptedDto(
            result.sessions,
            result.skipped.map { SkippedDto(it.date.toString(), it.reason.name) },
            result.keptSlots.map(SlotDto::of),
            result.tooLate.map(TooLateDto::of),
        )
    }
}

@Serializable
private data class SkippedDto(val date: String, val reason: String) {
    fun toSkipped() = SkippedSession(LocalDate.parse(date), SkipReason.valueOf(reason))
}

@Serializable
private data class TooLateDto(val marinade: String, val hours: Double, val slot: SlotDto) {
    fun toTooLate() = TooLateUi(marinade, hours, slot.toSlotRef())

    companion object {
        fun of(tooLate: TooLateUi) = TooLateDto(tooLate.marinade, tooLate.hours, SlotDto.of(tooLate.slot))
    }
}
