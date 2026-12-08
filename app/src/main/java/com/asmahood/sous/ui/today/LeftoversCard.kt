package com.asmahood.sous.ui.today

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.ui.kitchen.UseByDisplay
import com.asmahood.sous.ui.kitchen.UseByLine
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate

/**
 * The Today tab's Leftovers card (#29 AC3): each leftover with its portions and use-by, worded and
 * coloured as on the Kitchen tab. Tapping one opens its item detail ([onOpenItem]).
 */
@Composable
fun LeftoversCard(leftovers: List<LeftoverLine>, onOpenItem: (Long) -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(R.drawable.ic_kitchen), contentDescription = null, modifier = Modifier.size(24.dp))
            Text(
                text = stringResource(R.string.kitchen_section_leftovers),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
        }
        Column(Modifier.padding(bottom = 4.dp)) {
            leftovers.forEach { LeftoverRow(it, onClick = { onOpenItem(it.itemId) }) }
        }
    }
}

@Composable
private fun LeftoverRow(line: LeftoverLine, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 52.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(line.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(
                        if (line.singlePortion) R.string.kitchen_portion_one else R.string.kitchen_portions,
                        line.portions,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                line.useBy?.let { useBy ->
                    Text(
                        text = " · ",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    UseByLine(useBy)
                }
            }
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val previewToday: LocalDate = LocalDate.of(2026, 12, 8)

internal fun previewLeftover(id: Long, name: String, portions: String, daysLeft: Long?): LeftoverLine {
    val useBy = daysLeft?.let { previewToday.plusDays(it) }
    return LeftoverLine(
        itemId = id,
        name = name,
        portions = portions,
        useBy = useBy?.let { UseByDisplay(UseByStatus.of(it, previewToday, 2), UseByLabel.of(it, previewToday)!!) },
    )
}

@PreviewLightDark
@Composable
private fun LeftoversCardPreview() {
    SousTheme {
        LeftoversCard(
            leftovers = listOf(
                previewLeftover(1, "Lasagne", "2", -1),
                previewLeftover(2, "Chili", "3", 1),
                previewLeftover(3, "Lentil soup", "1½", 5),
                previewLeftover(4, "Stock", "1", null),
            ),
            onOpenItem = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}
