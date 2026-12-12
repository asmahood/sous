package com.asmahood.sous.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.ui.plan.SessionRef
import com.asmahood.sous.ui.plan.slotRefLabel
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The Tonight card (#189): today's planned lunch or dinner. A cooking slot shows its portions,
 * bucket and what's missing, with Start cooking ([onStartCooking], cook mode for the meal's id),
 * Cooked it ([onCookedIt], the meal's id) and Open recipe ([onOpenRecipe], the recipe's id and,
 * for a cooking slot, the planned meal's id); a leftovers slot shows where they're from and Open
 * recipe with no meal.
 */
@Composable
internal fun TonightCardItem(
    card: TonightCard,
    onCookedIt: (Long) -> Unit,
    onStartCooking: (Long) -> Unit,
    onOpenRecipe: (recipeId: Long, mealId: Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_today), contentDescription = null, modifier = Modifier.size(24.dp))
                Text(
                    text = stringResource(
                        if (card.slot.mealType == MealType.LUNCH) R.string.today_tonight_lunch else R.string.today_tonight_dinner,
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                when (card) {
                    is TonightCard.Cook -> BucketChip(card.bucket)
                    is TonightCard.Leftovers -> Chip(stringResource(R.string.plan_leftovers), MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface)
                }
            }
            Text(
                text = dishesText(card.dishes),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
            (card as? TonightCard.Cook)?.seasoning?.let {
                Text(
                    text = stringResource(R.string.today_with_seasoning, it),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Text(
                text = details(card),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            if (card is TonightCard.Cook) {
                if (card.missing.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.today_missing, card.missing.joinToString(", ")),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (card.bucket == Bucket.NEEDS_SHOPPING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                SubstituteLine(card.substitutes, color = MaterialTheme.colorScheme.onSecondaryContainer)
                if (card.thaw.isNotEmpty()) CaveatLine(CardCaveat.Thaw(card.thaw))
            }
            // Start cooking leads, full width; three buttons don't fit one row on a phone.
            if (card is TonightCard.Cook) {
                Button(onClick = { onStartCooking(card.mealId) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 4.dp)) {
                    Icon(painterResource(R.drawable.ic_skillet), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.today_tonight_start_cooking), modifier = Modifier.padding(start = 8.dp))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                card.recipeId?.let { recipeId ->
                    TextButton(onClick = { onOpenRecipe(recipeId, (card as? TonightCard.Cook)?.mealId) }) { Text(stringResource(R.string.today_tonight_open_recipe)) }
                }
                if (card is TonightCard.Cook) {
                    // Outlined: a tonal button would vanish into the card's own secondary container.
                    OutlinedButton(onClick = { onCookedIt(card.mealId) }) {
                        Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.today_tonight_cooked_it), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

/** "Cooks 4 portions · 2 eaten here", or for leftovers "From last night · 2 portions". */
@Composable
private fun details(card: TonightCard): String = when (card) {
    is TonightCard.Cook -> listOfNotNull(
        pluralStringResource(R.plurals.plan_cooks_portions, card.portions, card.portions),
        card.eatsHere?.let { pluralStringResource(R.plurals.plan_eats_here, it, it) },
    )
    is TonightCard.Leftovers -> listOf(
        when (val from = card.from) {
            is SessionRef.Slot -> stringResource(R.string.plan_leftovers_from, slotRefLabel(from.slot, card.slot.date))
            is SessionRef.CookedOn -> stringResource(R.string.plan_leftovers_cooked_on, shortDate(from.date))
            SessionRef.Unknown -> stringResource(R.string.plan_leftovers_from_unknown)
        },
        pluralStringResource(R.plurals.plan_portions, card.portions, card.portions),
    )
}.joinToString(" · ")

/** Ready in the primary colour, Almost in tertiary, Needs shopping in error: whether it can be cooked. */
@Composable
private fun BucketChip(bucket: Bucket) {
    val colors = MaterialTheme.colorScheme
    val text = stringResource(
        when (bucket) {
            Bucket.READY -> R.string.today_section_ready
            Bucket.ALMOST -> R.string.today_section_almost
            Bucket.NEEDS_SHOPPING -> R.string.today_section_needs_shopping
        },
    )
    when (bucket) {
        Bucket.READY -> Chip(text, colors.primary, colors.onPrimary)
        Bucket.ALMOST -> Chip(text, colors.tertiary, colors.onTertiary)
        Bucket.NEEDS_SHOPPING -> Chip(text, colors.error, colors.onError)
    }
}

@Composable
private fun Chip(text: String, container: Color, content: Color) {
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.small) {
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

/** "Chili", "Chili with rice", "Chili with rice and slaw". */
@Composable
internal fun dishesText(dishes: List<String>): String = when (dishes.size) {
    0 -> ""
    1 -> dishes.single()
    else -> {
        val sides = dishes.drop(1)
        val sidesText = if (sides.size == 1) {
            sides.single()
        } else {
            stringResource(R.string.plan_dishes_and, sides.dropLast(1).joinToString(", "), sides.last())
        }
        stringResource(R.string.plan_dishes_with, dishes.first(), sidesText)
    }
}

@Composable
private fun shortDate(date: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { DateTimeFormatter.ofPattern("EEE d MMM", locale) }
    return date.format(format)
}

private val previewToday: LocalDate = LocalDate.of(2026, 12, 8)

@PreviewLightDark
@Composable
private fun TonightCardPreview() {
    SousTheme {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TonightCardItem(
                TonightCard.Cook(
                    slot = SlotRef(previewToday, MealType.DINNER),
                    mealId = 1,
                    dishes = listOf("Garlic chicken", "Rice", "Green salad"),
                    recipeId = 1,
                    portions = 4,
                    eatsHere = 2,
                    bucket = Bucket.ALMOST,
                    missing = listOf("Lemon", "Parsley"),
                    thaw = listOf("Chicken thighs"),
                ),
                onCookedIt = {},
                onStartCooking = {},
                onOpenRecipe = { _, _ -> },
            )
            TonightCardItem(
                TonightCard.Leftovers(
                    slot = SlotRef(previewToday, MealType.LUNCH),
                    mealId = 2,
                    dishes = listOf("Chili"),
                    recipeId = 2,
                    from = SessionRef.Slot(SlotRef(previewToday.minusDays(1), MealType.DINNER)),
                    portions = 1,
                ),
                onCookedIt = {},
                onStartCooking = {},
                onOpenRecipe = { _, _ -> },
            )
        }
    }
}
