package com.asmahood.sous.ui.theme

import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class ThemeTest {

    @Test
    fun `system contrast maps to the nearest scheme`() {
        assertEquals(ContrastLevel.Standard, ContrastLevel.fromSystemContrast(-1f))
        assertEquals(ContrastLevel.Standard, ContrastLevel.fromSystemContrast(0f))
        assertEquals(ContrastLevel.Medium, ContrastLevel.fromSystemContrast(0.5f))
        assertEquals(ContrastLevel.High, ContrastLevel.fromSystemContrast(1f))
    }

    @Test
    fun `dark theme uses the dark palette`() {
        val scheme = sousColorScheme(darkTheme = true, contrastLevel = ContrastLevel.Standard)
        assertEquals(primaryDark, scheme.primary)
        assertEquals(surfaceDark, scheme.surface)
        assertEquals(errorContainerDark, scheme.errorContainer)
    }

    @Test
    fun `contrast level selects the matching scheme`() {
        assertEquals(
            primaryLightMediumContrast,
            sousColorScheme(darkTheme = false, contrastLevel = ContrastLevel.Medium).primary,
        )
        assertEquals(
            primaryDarkHighContrast,
            sousColorScheme(darkTheme = true, contrastLevel = ContrastLevel.High).primary,
        )
    }

    @Test
    fun `extended colours follow theme and contrast`() {
        val dark = sousExtendedColorScheme(darkTheme = true, contrastLevel = ContrastLevel.Standard)
        assertEquals(readyContainerDark, dark.ready.colorContainer)
        assertEquals(onWarningContainerDark, dark.warning.onColorContainer)

        val lightHigh = sousExtendedColorScheme(darkTheme = false, contrastLevel = ContrastLevel.High)
        assertEquals(warningLightHighContrast, lightHigh.warning.color)
        assertEquals(onReadyLightHighContrast, lightHigh.ready.onColor)
    }

    @Test
    fun `headings use Fraunces and small titles use Figtree`() {
        val type = SousTypography
        assertEquals(FigtreeFontFamily, type.titleMedium.fontFamily)
        assertEquals(FigtreeFontFamily, type.bodyLarge.fontFamily)
        assertEquals(FigtreeFontFamily, type.labelSmall.fontFamily)
        assertNotEquals(FigtreeFontFamily, type.titleLarge.fontFamily)
        assertNotEquals(FigtreeFontFamily, type.displayLarge.fontFamily)
    }
}
