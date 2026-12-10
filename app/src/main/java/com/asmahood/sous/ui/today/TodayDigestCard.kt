package com.asmahood.sous.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asmahood.sous.R
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.notifications.digest.DigestLine
import com.asmahood.sous.notifications.digest.DigestNotifications
import com.asmahood.sous.notifications.digest.DigestStateStore
import com.asmahood.sous.notifications.digest.MarinadeStart
import com.asmahood.sous.notifications.digest.MealDay
import com.asmahood.sous.notifications.digest.digestLines
import com.asmahood.sous.notifications.digest.text
import com.asmahood.sous.ui.theme.SousTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** What Today shows of the daily digest (#52 AC7). */
sealed interface TodayDigest {
    data object Hidden : TodayDigest

    /** Asks once for the notification permission, explaining the digest at [time] first. */
    data class Prompt(val time: LocalTime) : TodayDigest

    /** The digest itself, as a card, because notifications are blocked. */
    data class Card(val lines: List<DigestLine>) : TodayDigest
}

/**
 * The daily digest on Today (#52 AC7). Once setup is done and while the digest is on:
 *
 * - notifications can't be posted and the prompt hasn't been answered: the one-time [TodayDigest.Prompt];
 * - notifications are blocked (declined, or turned off in system settings) and the prompt was
 *   answered: from the digest time until midnight, the digest as a [TodayDigest.Card] (the same
 *   builder and wording as the notification), unless it was dismissed today or there's nothing
 *   to report;
 * - otherwise nothing: the notification does the job.
 *
 * Whether notifications can be posted is read again on every resume ([onResume]), so turning them
 * on in system settings hides the card.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DigestCardViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
    private val store: DigestStateStore,
    private val notifications: DigestNotifications,
    kitchenState: KitchenStateRepository,
    dayTicker: DayTicker,
    private val clock: Clock,
    @DefaultDispatcher dispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val canPost = MutableStateFlow(notifications.canPost())

    /** Bumped on resume, so a wait for the digest time that the device slept through is re-read. */
    private val resumes = MutableStateFlow(0)

    /** Today's date, and whether the digest time has passed today. */
    private val day: Flow<Pair<LocalDate, Boolean>> =
        combine(dayTicker.days(), settingsRepository.settings.map { it.digestTime }.distinctUntilChanged(), resumes, ::Triple)
            .flatMapLatest { (today, time, _) ->
                flow {
                    val at = ZonedDateTime.of(today, time, clock.zone).toInstant()
                    val now = clock.instant()
                    if (now.isBefore(at)) {
                        emit(today to false)
                        delay(java.time.Duration.between(now, at).toMillis())
                    }
                    emit(today to true)
                }
            }

    /**
     * The prompt, the card or nothing; null until known (the card waits for the kitchen state).
     * Today waits for it too, so the card doesn't appear above a list already shown (#161).
     */
    val state: StateFlow<TodayDigest?> =
        combine(settingsRepository.settings, store.state, canPost, day, kitchenState.state) { settings, digestState, canPost, (today, afterTime), kitchen ->
            when {
                !settings.setupCompleted || !settings.digestEnabled -> TodayDigest.Hidden
                canPost -> TodayDigest.Hidden
                !digestState.promptAnswered -> TodayDigest.Prompt(settings.digestTime)
                !afterTime || digestState.cardDismissedDate == today -> TodayDigest.Hidden
                kitchen == null -> null
                else -> kitchen.digestLines().takeIf { it.isNotEmpty() }?.let { TodayDigest.Card(it) } ?: TodayDigest.Hidden
            }
        }
            .flowOn(dispatcher)
            .stateIn(viewModelScope + dispatcher, SharingStarted.WhileSubscribed(5_000), null)

    /** Re-reads whether notifications can be posted: they may have been turned on or off in system settings. */
    fun onResume() {
        canPost.value = notifications.canPost()
        resumes.value++
    }

    /** The prompt was answered: [granted] or not, it isn't shown again. */
    fun onPromptAnswered(granted: Boolean) {
        canPost.value = notifications.canPost() || granted
        viewModelScope.launch { store.setPromptAnswered() }
    }

    /** Hides the card until tomorrow. */
    fun onDismissCard() {
        viewModelScope.launch { store.setCardDismissedDate(LocalDate.ofInstant(clock.instant(), clock.zone)) }
    }
}

/** The digest prompt or card on Today, and what its buttons do. */
internal data class TodayDigestUi(
    val digest: TodayDigest = TodayDigest.Hidden,
    /** Allow notifications: asks for the permission. */
    val onAllow: () -> Unit = {},
    val onNotNow: () -> Unit = {},
    val onOpen: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    /** Opens a marinade line's recipe, given its id. */
    val onOpenRecipe: (Long) -> Unit = {},
)

/** The prompt or the card, or nothing while [TodayDigestUi.digest] is hidden. */
@Composable
internal fun TodayDigestItem(ui: TodayDigestUi, modifier: Modifier = Modifier) {
    when (val digest = ui.digest) {
        TodayDigest.Hidden -> Unit
        is TodayDigest.Prompt -> TodayDigestPrompt(digest.time, ui.onAllow, ui.onNotNow, modifier)
        is TodayDigest.Card -> TodayDigestCard(digest.lines, ui.onOpen, ui.onDismiss, modifier, ui.onOpenRecipe)
    }
}

/** Explains the digest and asks once for the notification permission. */
@Composable
internal fun TodayDigestPrompt(time: LocalTime, onAllow: () -> Unit, onNotNow: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_notification), contentDescription = null, modifier = Modifier.size(24.dp))
                Text(
                    stringResource(R.string.digest_prompt_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Text(
                stringResource(R.string.digest_prompt_body, time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onNotNow) { Text(stringResource(R.string.digest_prompt_not_now)) }
                Button(onClick = onAllow) { Text(stringResource(R.string.digest_prompt_allow)) }
            }
        }
    }
}

/**
 * The digest as a card, when notifications are blocked: its lines; opens the digest screen. A
 * marinade line has an Open recipe action for its recipe ([onOpenRecipe]).
 */
@Composable
internal fun TodayDigestCard(
    lines: List<DigestLine>,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRecipe: (Long) -> Unit = {},
) {
    val resources = LocalResources.current
    Card(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 4.dp, end = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_notification),
                contentDescription = null,
                modifier = Modifier.padding(top = 12.dp).size(24.dp),
            )
            Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.digest_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                lines.forEach { line ->
                    Text(line.text(resources), style = MaterialTheme.typography.bodyMedium)
                    if (line is DigestLine.Marinade) {
                        TextButton(
                            onClick = { onOpenRecipe(line.recipeId) },
                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                        ) { Text(stringResource(R.string.today_tonight_open_recipe)) }
                    }
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.digest_card_dismiss))
            }
        }
    }
}

@PreviewLightDark
@Composable
private fun TodayDigestPreview() {
    SousTheme {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TodayDigestPrompt(LocalTime.of(17, 0), onAllow = {}, onNotNow = {})
            TodayDigestCard(
                listOf(
                    DigestLine.Tonight(listOf("Tray bake chicken", "Rice"), leftovers = false),
                    DigestLine.UseSoon(listOf("Chicken thighs", "Spinach", "Cream"), more = 2),
                    DigestLine.Thaw(listOf("Salmon")),
                    DigestLine.Marinade(
                        recipeId = 4,
                        name = "Teriyaki marinade",
                        start = MarinadeStart(MarinadeStart.Day.TONIGHT, LocalTime.of(21, 0)),
                        mealDay = MealDay.Tomorrow,
                        mealType = MealType.DINNER,
                        dish = "Teriyaki salmon",
                    ),
                ),
                onOpen = {},
                onDismiss = {},
            )
        }
    }
}
