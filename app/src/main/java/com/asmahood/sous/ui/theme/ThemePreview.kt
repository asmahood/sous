package com.asmahood.sous.ui.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp

@PreviewLightDark
@Composable
private fun PalettePreview() {
    SousTheme {
        Surface {
            val colors = MaterialTheme.colorScheme
            val extended = MaterialTheme.extendedColors
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Palette", style = MaterialTheme.typography.headlineSmall)
                Swatch("Primary", colors.primary, colors.onPrimary)
                Swatch("Primary container", colors.primaryContainer, colors.onPrimaryContainer)
                Swatch("Ready container", extended.ready.colorContainer, extended.ready.onColorContainer)
                Swatch(
                    "Warning container",
                    extended.warning.colorContainer,
                    extended.warning.onColorContainer,
                )
                Swatch("Error container", colors.errorContainer, colors.onErrorContainer)
                Swatch("Surface container", colors.surfaceContainer, colors.onSurface)
            }
        }
    }
}

@Composable
private fun Swatch(name: String, container: Color, content: Color) {
    Surface(
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@PreviewLightDark
@Composable
private fun TypographyPreview() {
    SousTheme {
        Surface {
            val type = MaterialTheme.typography
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Display small", style = type.displaySmall)
                Text("Headline medium", style = type.headlineMedium)
                Text("Title large", style = type.titleLarge)
                Text("Title medium", style = type.titleMedium)
                Text("Body large — the quick brown fox", style = type.bodyLarge)
                Text("Body medium — the quick brown fox", style = type.bodyMedium)
                Text("Label large", style = type.labelLarge)
            }
        }
    }
}
