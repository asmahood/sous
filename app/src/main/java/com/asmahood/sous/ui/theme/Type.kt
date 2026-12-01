// Resource fonts with variation settings are still marked experimental.
@file:OptIn(ExperimentalTextApi::class)

package com.asmahood.sous.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.asmahood.sous.R

// Both fonts are bundled variable TTFs (res/font) so text renders offline, including first run.
// Their default instances are not Regular (Fraunces: Black at 9pt optical size; Figtree: Light),
// so every Font below pins the `wght` axis explicitly.

private val weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

/** Figtree: body, labels, and titleMedium / titleSmall. */
val FigtreeFontFamily = FontFamily(
    weights.flatMap { weight ->
        listOf(
            figtree(R.font.figtree, weight, FontStyle.Normal),
            figtree(R.font.figtree_italic, weight, FontStyle.Italic),
        )
    },
)

private fun figtree(resId: Int, weight: FontWeight, style: FontStyle) = Font(
    resId = resId,
    weight = weight,
    style = style,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

/** Fraunces at the given optical size (`opsz`, 9–144), for display, headline and titleLarge. */
private fun frauncesFontFamily(opticalSize: Float) = FontFamily(
    weights.map { weight ->
        Font(
            resId = R.font.fraunces,
            weight = weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.Setting("opsz", opticalSize.coerceIn(9f, 144f)),
            ),
        )
    },
)

/** Fraunces with its optical size matched to the style's font size. */
private fun TextStyle.withFraunces() = copy(fontFamily = frauncesFontFamily(fontSize.value))

private fun TextStyle.withFigtree() = copy(fontFamily = FigtreeFontFamily)

// Default Material 3 typography values
private val baseline = Typography()

val SousTypography = Typography(
    displayLarge = baseline.displayLarge.withFraunces(),
    displayMedium = baseline.displayMedium.withFraunces(),
    displaySmall = baseline.displaySmall.withFraunces(),
    headlineLarge = baseline.headlineLarge.withFraunces(),
    headlineMedium = baseline.headlineMedium.withFraunces(),
    headlineSmall = baseline.headlineSmall.withFraunces(),
    titleLarge = baseline.titleLarge.withFraunces(),
    // Small card and list titles read better in sans.
    titleMedium = baseline.titleMedium.withFigtree(),
    titleSmall = baseline.titleSmall.withFigtree(),
    bodyLarge = baseline.bodyLarge.withFigtree(),
    bodyMedium = baseline.bodyMedium.withFigtree(),
    bodySmall = baseline.bodySmall.withFigtree(),
    labelLarge = baseline.labelLarge.withFigtree(),
    labelMedium = baseline.labelMedium.withFigtree(),
    labelSmall = baseline.labelSmall.withFigtree(),
)
