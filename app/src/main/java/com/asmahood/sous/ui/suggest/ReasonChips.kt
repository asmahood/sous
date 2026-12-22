package com.asmahood.sous.ui.suggest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.annotation.StringRes
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.nutrition.BadgeKind
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.score.Reason
import com.asmahood.sous.engine.score.Reasons
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.score.Scorer
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.ui.nutrition.NutritionBadgeChip
import com.asmahood.sous.ui.nutrition.cardBadges
import com.asmahood.sous.ui.recipes.inSentence
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.today.formatDuration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Why a recipe is suggested, or what counts against it (#32), ready to word as a chip: an
 * engine [Reason] with what the wording needs worked out.
 */
sealed interface ReasonUi {
    /** True for something that counts against the recipe, styled apart from the positives (#32 AC2). */
    val drawback: Boolean get() = false

    /** Uses [name] (sentence case), due [useBy] from today: "Uses chicken · expires tomorrow". */
    data class UsesSoon(val name: String, val useBy: UseByLabel?) : ReasonUi

    /** "Not made in 3 weeks". */
    data class NotMadeIn(val weeks: Int) : ReasonUi

    /** "30 min". */
    data class Quick(val minutes: Int) : ReasonUi

    /** "Makes 6 · covers 3 days". */
    data class CoversDays(val portions: Int, val days: Int) : ReasonUi

    /** "Liked last time". */
    data object RatedUp : ReasonUi

    /** "Never tried". */
    data object NeverTried : ReasonUi

    /** "High in fibre": a favoured nutrient's "High in" [badge] (#69 AC2). */
    data class HighIn(val badge: NutritionBadge) : ReasonUi

    /** "Made 4 days ago" before the day suggested. */
    data class MadeRecently(val days: Int) : ReasonUi {
        override val drawback: Boolean get() = true
    }

    /** "90 min on a weeknight": over the cook-time limit of a weeknight, or of a [weekend] day. */
    data class OverTime(val minutes: Int, val weekend: Boolean) : ReasonUi {
        override val drawback: Boolean get() = true
    }

    /** "Thaw needed". */
    data object ThawNeeded : ReasonUi {
        override val drawback: Boolean get() = true
    }

    /** "No time to marinate". */
    data object MarinadeWontFit : ReasonUi {
        override val drawback: Boolean get() = true
    }

    /** "High in sodium": a go-easy nutrient's caution [badge] (#69 AC3). */
    data class HighInCaution(val badge: NutritionBadge) : ReasonUi {
        override val drawback: Boolean get() = true
    }
}

/**
 * [reasons] ready for chips, in their order, for a slot on [date], worded from today: a use-by is
 * labelled from today, and "Made 4 days ago" counts to today, not to [date]. An over-time drawback
 * says whether [date] is a weekend day for [kitchen]. A quick-time chip is dropped when the recipe
 * is over that day's limit anyway, or has no time at all.
 */
internal fun List<Reason>.toReasonUi(kitchen: KitchenState, date: LocalDate): List<ReasonUi> {
    val snapshot = kitchen.snapshot
    val daysAhead = ChronoUnit.DAYS.between(snapshot.today, date).toInt().coerceAtLeast(0)
    val overTime = any { it is Reason.Drawback.OverTime }
    return filterNot { it is Reason.Positive.Quick && (overTime || it.minutes <= 0) }.mapNotNull { reason ->
        when (reason) {
            is Reason.Positive.UsesSoon -> ReasonUi.UsesSoon(reason.ingredient.name.inSentence(), UseByLabel.of(reason.useBy, snapshot.today))
            is Reason.Positive.NotMadeIn -> ReasonUi.NotMadeIn(reason.weeks)
            is Reason.Positive.Quick -> ReasonUi.Quick(reason.minutes)
            is Reason.Positive.CoversDays -> ReasonUi.CoversDays(reason.portions, reason.days)
            is Reason.Positive.RatedUp -> ReasonUi.RatedUp
            is Reason.Positive.NeverTried -> ReasonUi.NeverTried
            is Reason.Drawback.MadeRecently -> ReasonUi.MadeRecently((reason.days - daysAhead).coerceAtLeast(0))
            is Reason.Drawback.OverTime -> ReasonUi.OverTime(reason.minutes, snapshot.settings.isWeekend(date))
            is Reason.Drawback.ThawNeeded -> ReasonUi.ThawNeeded
            is Reason.Drawback.MarinadeWontFit -> ReasonUi.MarinadeWontFit
            is Reason.Positive.HighIn -> badge(reason.nutrient, BadgeKind.HIGH_IN)?.let { ReasonUi.HighIn(it) }
            is Reason.Drawback.HighInCaution -> badge(reason.nutrient, BadgeKind.CAUTION)?.let { ReasonUi.HighInCaution(it) }
        }
    }
}

/** The badge of [kind] for [nutrient]; null when it has none (the engine only gives reasons for badges). */
private fun badge(nutrient: Nutrient, kind: BadgeKind): NutritionBadge? =
    NutritionBadge.entries.firstOrNull { it.nutrient == nutrient && it.kind == kind }

/**
 * The reasons behind recipe [recipeId] suggested for the [mealType] slot on [date] (#32 AC3). Today's
 * dinner gives the reasons of the Today suggestion itself, matched with its rub or marinade; any
 * other slot matches the recipe at the slot's portions and scores it there, as an empty slot's
 * suggestions are. Null when the recipe can't be matched (gone, or not in the kitchen state yet),
 * or when [date] has passed.
 */
internal fun suggestionReasons(kitchen: KitchenState, recipeId: Long, date: LocalDate, mealType: MealType): Reasons? {
    val snapshot = kitchen.snapshot
    // A suggestion from a day that has passed (the screen stayed open over midnight) no longer stands.
    if (date.isBefore(snapshot.today)) return null
    val scored = if (date == snapshot.today && mealType == kitchen.mealType) {
        kitchen.suggestion(recipeId)
    } else {
        null
    } ?: Matcher.match(snapshot, kitchen.simulation, recipeId, snapshot.portionsFor(date, mealType))?.let { match ->
        ScoredRecipe(match, Scorer.score(match, snapshot, kitchen.simulation, date, mealType))
    } ?: return null
    return Reasons.of(scored, snapshot, date)
}

/**
 * The nutrition badges a suggestion card shows beside its [reasons] (#66 AC6): up to two of
 * [badges], High in first, leaving out any a reason chip already says ("High in fibre" for a
 * favoured nutrient, "High in sodium" for a go-easy one), so the next badge takes its place.
 */
internal fun cardBadges(
    badges: List<NutritionBadge>,
    reasons: List<ReasonUi>,
    /** Badges to show first: the Nutrition filter's High in picks (#368). */
    prefer: Set<NutritionBadge> = emptySet(),
): List<NutritionBadge> {
    val inReasons = reasons.mapNotNull {
        when (it) {
            is ReasonUi.HighIn -> it.badge
            is ReasonUi.HighInCaution -> it.badge
            else -> null
        }
    }.toSet()
    return cardBadges(badges.filterNot { it in inReasons }, prefer)
}

/**
 * [reasons] as chips that wrap onto more lines rather than cut their text: positives tonal,
 * drawbacks in the error container colours. Any nutrition [badges] come first, in their own colours.
 */
@Composable
internal fun ReasonChips(reasons: List<ReasonUi>, modifier: Modifier = Modifier, badges: List<NutritionBadge> = emptyList()) {
    if (reasons.isEmpty() && badges.isEmpty()) return
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        badges.forEach { NutritionBadgeChip(it) }
        reasons.forEach { ReasonChip(it) }
    }
}

@Composable
internal fun ReasonChip(reason: ReasonUi, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (reason.drawback) colors.errorContainer else colors.secondaryContainer,
        contentColor = if (reason.drawback) colors.onErrorContainer else colors.onSecondaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Text(
            text = reasonText(reason),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** A reason's chip text. */
@Composable
internal fun reasonText(reason: ReasonUi): String = when (reason) {
    is ReasonUi.UsesSoon -> {
        val expires = reason.useBy?.let { expiresText(it) }
        if (expires == null) {
            stringResource(R.string.reason_uses, reason.name)
        } else {
            stringResource(R.string.reason_uses_expires, reason.name, expires)
        }
    }
    is ReasonUi.NotMadeIn -> if (reason.weeks > 0) {
        pluralStringResource(R.plurals.reason_not_made_in_weeks, reason.weeks, reason.weeks)
    } else {
        stringResource(R.string.reason_not_made_lately)
    }
    is ReasonUi.Quick -> formatDuration(reason.minutes)
    is ReasonUi.CoversDays -> stringResource(
        R.string.reason_covers_days,
        pluralStringResource(R.plurals.reason_makes, reason.portions, reason.portions),
        pluralStringResource(R.plurals.reason_covers_days, reason.days, reason.days),
    )
    ReasonUi.RatedUp -> stringResource(R.string.reason_rated_up)
    ReasonUi.NeverTried -> stringResource(R.string.reason_never_tried)
    is ReasonUi.MadeRecently -> when (reason.days) {
        0 -> stringResource(R.string.reason_made_today)
        1 -> stringResource(R.string.reason_made_yesterday)
        else -> pluralStringResource(R.plurals.reason_made_days_ago, reason.days, reason.days)
    }
    is ReasonUi.OverTime -> stringResource(
        if (reason.weekend) R.string.reason_over_time_weekend else R.string.reason_over_time_weeknight,
        formatDuration(reason.minutes),
    )
    ReasonUi.ThawNeeded -> stringResource(R.string.reason_thaw_needed)
    ReasonUi.MarinadeWontFit -> stringResource(R.string.reason_marinade_wont_fit)
    is ReasonUi.HighIn -> stringResource(badgeText(reason.badge))
    is ReasonUi.HighInCaution -> stringResource(badgeText(reason.badge))
}

/**
 * A nutrition badge as a chip: "High in fibre", "High in sodium". Cautions carry no ⚠ here, unlike
 * the recipe's badges: the drawback colours already mark them.
 */
@StringRes
private fun badgeText(badge: NutritionBadge): Int = when (badge) {
    NutritionBadge.HIGH_FIBRE -> R.string.reason_high_in_fibre
    NutritionBadge.HIGH_IRON -> R.string.reason_high_in_iron
    NutritionBadge.HIGH_CALCIUM -> R.string.reason_high_in_calcium
    NutritionBadge.HIGH_PROTEIN -> R.string.reason_high_in_protein
    NutritionBadge.CAUTION_SODIUM -> R.string.reason_high_in_sodium
    NutritionBadge.CAUTION_SUGARS -> R.string.reason_high_in_sugars
    NutritionBadge.CAUTION_SAT_FAT -> R.string.reason_high_in_sat_fat
}

/** "expires today", "expires tomorrow", "expires Thu", "expires 14 Dec"; null once past. */
@Composable
private fun expiresText(label: UseByLabel): String? {
    val locale = LocalConfiguration.current.locales[0]
    return when (label.kind) {
        UseByLabel.Kind.TODAY -> stringResource(R.string.reason_expires_today)
        UseByLabel.Kind.TOMORROW -> stringResource(R.string.reason_expires_tomorrow)
        UseByLabel.Kind.WEEKDAY -> stringResource(R.string.reason_expires_on, label.date.format(DateTimeFormatter.ofPattern("EEE", locale)))
        UseByLabel.Kind.DATE -> stringResource(
            R.string.reason_expires_on,
            label.date.format(DateTimeFormatter.ofPattern(if (label.showYear) "d MMM yyyy" else "d MMM", locale)),
        )
        UseByLabel.Kind.EXPIRED_YESTERDAY, UseByLabel.Kind.EXPIRED_DAYS_AGO -> null
    }
}

@PreviewLightDark
@Composable
private fun ReasonChipsPreview() {
    val today = LocalDate.of(2026, 12, 10)
    SousTheme {
        Surface {
            Column(Modifier.padding(16.dp)) {
                ReasonChips(
                    listOf(
                        ReasonUi.UsesSoon("chicken thighs", UseByLabel.of(today.plusDays(1), today)),
                        ReasonUi.NotMadeIn(3),
                        ReasonUi.Quick(30),
                        ReasonUi.CoversDays(6, 3),
                        ReasonUi.RatedUp,
                        ReasonUi.HighIn(NutritionBadge.HIGH_FIBRE),
                        ReasonUi.MadeRecently(4),
                        ReasonUi.OverTime(90, weekend = false),
                        ReasonUi.HighInCaution(NutritionBadge.CAUTION_SODIUM),
                    ),
                )
            }
        }
    }
}
