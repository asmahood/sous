package com.asmahood.sous.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.ui.catalog.SourceBadge
import com.asmahood.sous.ui.theme.extendedColors

/** The badge saying where an ingredient's shelf-life values come from, or that the user added it. */
@Composable
fun SourceBadgeLabel(badge: SourceBadge, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val (label, container, content) = when (badge) {
        SourceBadge.FOODKEEPER ->
            Triple(R.string.catalog_badge_foodkeeper, colors.secondaryContainer, colors.onSecondaryContainer)
        SourceBadge.HEALTH_CANADA ->
            Triple(R.string.catalog_badge_health_canada, colors.secondaryContainer, colors.onSecondaryContainer)
        SourceBadge.ESTIMATE -> Triple(
            R.string.catalog_badge_estimate,
            MaterialTheme.extendedColors.warning.colorContainer,
            MaterialTheme.extendedColors.warning.onColorContainer,
        )
        SourceBadge.CUSTOM ->
            Triple(R.string.catalog_badge_custom, colors.tertiaryContainer, colors.onTertiaryContainer)
        SourceBadge.ADDED_BY_YOU ->
            Triple(R.string.catalog_badge_added_by_you, colors.primaryContainer, colors.onPrimaryContainer)
    }
    Badge(text = stringResource(label), container = container, content = content, modifier = modifier)
}

/** A small label on a coloured background. */
@Composable
fun Badge(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
