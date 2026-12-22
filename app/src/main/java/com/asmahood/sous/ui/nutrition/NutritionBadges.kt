package com.asmahood.sous.ui.nutrition

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.nutrition.BadgeKind
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.ui.components.Badge
import com.asmahood.sous.ui.theme.extendedColors

/** How many badges a recipe card shows. */
const val CARD_BADGE_COUNT = 2

/**
 * The badges a recipe card shows: up to [CARD_BADGE_COUNT], High in first (#66 AC6), and any of
 * [prefer] (what the list is filtered or sorted by, like High in protein: #368) before the rest.
 */
fun cardBadges(badges: List<NutritionBadge>, prefer: Set<NutritionBadge> = emptySet()): List<NutritionBadge> =
    badges.sortedWith(compareBy({ it !in prefer }, { it.kind != BadgeKind.HIGH_IN })).take(CARD_BADGE_COUNT)

/**
 * A nutrition badge: "High in fibre" in the ready (green) container colours, or "⚠ High in
 * sodium" in the warning (amber) ones. Both are container pairs, so they read in dark theme too.
 */
@Composable
fun NutritionBadgeChip(badge: NutritionBadge, modifier: Modifier = Modifier) {
    val family = when (badge.kind) {
        BadgeKind.HIGH_IN -> MaterialTheme.extendedColors.ready
        BadgeKind.CAUTION -> MaterialTheme.extendedColors.warning
    }
    Badge(
        text = nutritionBadgeText(badge),
        container = family.colorContainer,
        content = family.onColorContainer,
        modifier = modifier,
    )
}

/** [badges] as chips, wrapping onto more rows as needed, in the order given. */
@Composable
fun NutritionBadgeRow(badges: List<NutritionBadge>, modifier: Modifier = Modifier) {
    if (badges.isEmpty()) return
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        badges.forEach { NutritionBadgeChip(it) }
    }
}

/** "High in fibre", or "⚠ High in sodium" for a caution. */
@Composable
fun nutritionBadgeText(badge: NutritionBadge): String = stringResource(
    when (badge) {
        NutritionBadge.HIGH_FIBRE -> R.string.nutrition_badge_high_fibre
        NutritionBadge.HIGH_IRON -> R.string.nutrition_badge_high_iron
        NutritionBadge.HIGH_CALCIUM -> R.string.nutrition_badge_high_calcium
        NutritionBadge.HIGH_PROTEIN -> R.string.nutrition_badge_high_protein
        NutritionBadge.CAUTION_SODIUM -> R.string.nutrition_badge_caution_sodium
        NutritionBadge.CAUTION_SUGARS -> R.string.nutrition_badge_caution_sugars
        NutritionBadge.CAUTION_SAT_FAT -> R.string.nutrition_badge_caution_sat_fat
    },
)
