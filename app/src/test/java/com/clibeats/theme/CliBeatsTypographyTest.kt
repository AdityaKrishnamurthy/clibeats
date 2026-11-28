package com.clibeats.theme

import androidx.compose.ui.unit.sp
import com.clibeats.presentation.theme.CliBeatsTypography
import com.clibeats.presentation.theme.JetBrainsMonoFamily
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Verifies all typography roles match UI-SPEC sp sizes and lock onto [JetBrainsMonoFamily].
 * Protects against accidental theme drift or fallback to system sans-serif.
 */
class CliBeatsTypographyTest {
    @Test
    fun titleLarge_is_18sp() {
        assertEquals(18.sp, CliBeatsTypography.titleLarge.fontSize)
    }

    @Test
    fun titleMedium_is_16sp() {
        assertEquals(16.sp, CliBeatsTypography.titleMedium.fontSize)
    }

    @Test
    fun titleSmall_is_14sp() {
        assertEquals(14.sp, CliBeatsTypography.titleSmall.fontSize)
    }

    @Test
    fun bodyLarge_is_14sp() {
        assertEquals(14.sp, CliBeatsTypography.bodyLarge.fontSize)
    }

    @Test
    fun bodyMedium_is_13sp() {
        assertEquals(13.sp, CliBeatsTypography.bodyMedium.fontSize)
    }

    @Test
    fun bodySmall_is_12sp() {
        assertEquals(12.sp, CliBeatsTypography.bodySmall.fontSize)
    }

    @Test
    fun labelLarge_is_12sp() {
        assertEquals(12.sp, CliBeatsTypography.labelLarge.fontSize)
    }

    @Test
    fun labelMedium_is_11sp() {
        assertEquals(11.sp, CliBeatsTypography.labelMedium.fontSize)
    }

    @Test
    fun labelSmall_is_10sp() {
        assertEquals(10.sp, CliBeatsTypography.labelSmall.fontSize)
    }

    @Test
    fun allTypographyRolesUseJetBrainsMono() {
        val styles =
            listOf(
                CliBeatsTypography.displayLarge,
                CliBeatsTypography.displayMedium,
                CliBeatsTypography.displaySmall,
                CliBeatsTypography.headlineLarge,
                CliBeatsTypography.headlineMedium,
                CliBeatsTypography.headlineSmall,
                CliBeatsTypography.titleLarge,
                CliBeatsTypography.titleMedium,
                CliBeatsTypography.titleSmall,
                CliBeatsTypography.bodyLarge,
                CliBeatsTypography.bodyMedium,
                CliBeatsTypography.bodySmall,
                CliBeatsTypography.labelLarge,
                CliBeatsTypography.labelMedium,
                CliBeatsTypography.labelSmall,
            )
        styles.forEach { style ->
            assertEquals(JetBrainsMonoFamily, style.fontFamily)
        }
    }
}
