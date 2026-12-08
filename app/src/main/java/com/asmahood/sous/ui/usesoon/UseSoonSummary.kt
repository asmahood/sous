package com.asmahood.sous.ui.usesoon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.data.inventory.UseSoonList
import com.asmahood.sous.ui.theme.SousTheme

/**
 * The use-soon list in brief, for the Today card: how many to use soon and past their use-by, and
 * the first few [names] with how many [more] there are.
 */
data class UseSoonSummary(
    val count: UseSoonCount,
    /** Up to [NAMES_SHOWN] distinct names, past use-by first, then the earliest use-by. */
    val names: List<String>,
    /** Distinct names not in [names]. */
    val more: Int,
) {
    companion object {
        const val NAMES_SHOWN = 3
    }
}

/** This list in brief; null when nothing needs using soon. */
internal fun UseSoonList.toSummary(): UseSoonSummary? {
    val count = UseSoonCount(useSoon.size, pastUseBy.size)
    if (count.total == 0) return null
    val distinct = (pastUseBy + useSoon).map { it.name }.distinct()
    return UseSoonSummary(
        count = count,
        names = distinct.take(UseSoonSummary.NAMES_SHOWN),
        more = (distinct.size - UseSoonSummary.NAMES_SHOWN).coerceAtLeast(0),
    )
}

/** "3 to use soon · 1 past its use-by", or only the part that isn't zero. */
@Composable
internal fun useSoonCountText(count: UseSoonCount): String {
    val parts = buildList {
        if (count.useSoon > 0) add(pluralStringResource(R.plurals.use_soon_count_soon, count.useSoon, count.useSoon))
        if (count.pastUseBy > 0) add(pluralStringResource(R.plurals.use_soon_count_past, count.pastUseBy, count.pastUseBy))
    }
    return parts.joinToString(" · ")
}

/** "Spinach, Chicken, Chili and 2 more". */
@Composable
internal fun useSoonNamesText(summary: UseSoonSummary): String {
    val names = summary.names.joinToString(", ")
    return if (summary.more > 0) pluralStringResource(R.plurals.use_soon_names_more, summary.more, names, summary.more) else names
}

/** Highlighted when something is already past its use-by. */
@Composable
private fun containerColors(count: UseSoonCount): Pair<Color, Color> = if (count.pastUseBy > 0) {
    MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
} else {
    MaterialTheme.colorScheme.surfaceContainerLow to MaterialTheme.colorScheme.onSurface
}

/** The Today tab's Use soon card: the count and the first few items; opens the Use soon screen. */
@Composable
fun UseSoonCard(summary: UseSoonSummary, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val (container, content) = containerColors(summary.count)
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(R.drawable.ic_schedule), contentDescription = null, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.use_soon_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(text = useSoonCountText(summary.count), style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = useSoonNamesText(summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = content.copy(alpha = 0.8f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null)
        }
    }
}

/** The Kitchen tab's banner: the use-soon count; opens the Use soon screen. */
@Composable
fun UseSoonBanner(count: UseSoonCount, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val (container, content) = containerColors(count)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(R.drawable.ic_schedule), contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                text = useSoonCountText(count),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null)
        }
    }
}

@PreviewLightDark
@Composable
private fun UseSoonCardPreview() {
    SousTheme {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UseSoonCard(UseSoonSummary(UseSoonCount(3, 1), listOf("Spinach", "Chicken", "Chili"), more = 1), onClick = {})
            UseSoonCard(UseSoonSummary(UseSoonCount(2, 0), listOf("Cream", "Peas"), more = 0), onClick = {})
            UseSoonBanner(UseSoonCount(3, 1), onClick = {})
            UseSoonBanner(UseSoonCount(1, 0), onClick = {})
        }
    }
}
