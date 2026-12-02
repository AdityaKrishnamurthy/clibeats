package com.clibeats.data.fonts

import com.clibeats.domain.model.Lyrics
import com.clibeats.domain.model.LyricsProvider
import com.clibeats.domain.model.withPicked
import com.clibeats.presentation.theme.FontChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `lyrics name the service they came from`() {
        assertEquals(LyricsProvider.LYRICS_PLUS, LyricsProvider.of(Lyrics.Plain("a", source = "LyricsPlus · Apple")))
        assertEquals(LyricsProvider.LRCLIB, LyricsProvider.of(Lyrics.Plain("a", source = "LRCLIB")))
        assertNull(LyricsProvider.of(Lyrics.Plain("a")))
        assertTrue(Lyrics.Plain("a").withPicked(true).pickedByUser)
    }
}
