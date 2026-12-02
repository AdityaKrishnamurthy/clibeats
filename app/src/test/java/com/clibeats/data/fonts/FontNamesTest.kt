package com.clibeats.data.fonts

import com.clibeats.presentation.theme.FontChoice
import org.junit.Assert.assertEquals
import org.junit.Test

class FontNamesTest {
    @Test
    fun `font file names become readable family names`() {
        assertEquals("Roboto", familyName("Roboto-Regular"))
        assertEquals("Noto Serif Devanagari", familyName("NotoSerifDevanagari-Bold"))
        assertEquals("Noto Sans Mono", displayName("NotoSansMono"))
    }

    @Test
    fun `stored font choices read back as the same choice`() {
        val choices =
            listOf(
                FontChoice.Default,
                FontChoice.Poppins,
                FontChoice.JetBrainsMono,
                FontChoice.System,
                FontChoice.SpaceGrotesk,
                FontChoice.FromFile("/system/fonts/Roboto-Regular.ttf"),
            )
        choices.forEach { assertEquals(it, FontChoice.parse(it.stored)) }
        assertEquals(FontChoice.Default, FontChoice.parse(null))
        assertEquals(FontChoice.Default, FontChoice.parse("something else"))
    }
}
