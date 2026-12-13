package com.clibeats.presentation.widget

import com.clibeats.domain.model.LyricLine
import com.clibeats.domain.model.LyricWord
import com.clibeats.domain.model.Lyrics
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WidgetLyricsTest {
    private val lineTimed =
        Lyrics.Synced(
            listOf(
                LyricLine(1_000, 4_000, "First line"),
                LyricLine(4_000, 6_000, ""),
                LyricLine(6_000, 9_000, "Second line"),
            ),
        )

    private val syllables =
        Lyrics.Synced(
            listOf(
                LyricLine(
                    1_000,
                    2_000,
                    "Shi zu mu",
                    listOf(
                        LyricWord("Shi ", 1_000, 1_300),
                        LyricWord("zu ", 1_300, 1_600),
                        LyricWord("mu", 1_600, 2_000),
                    ),
                ),
                LyricLine(8_000, 9_000, "Next"),
            ),
        )

    @Test
    fun `nothing to follow without timed lyrics`() {
        assertThat(widgetLyricAt(null, 0)).isNull()
        assertThat(widgetLyricAt(Lyrics.Plain("words"), 0)).isNull()
    }

    @Test
    fun `before the first line shows a break and the first line next`() {
        assertThat(widgetLyricAt(lineTimed, 500)).isEqualTo(WidgetLyric(WIDGET_LYRIC_BREAK, 0, "First line"))
    }

    @Test
    fun `a line-timed line lights up whole with the next sung line after it`() {
        assertThat(widgetLyricAt(lineTimed, 2_000)).isEqualTo(WidgetLyric("First line", 10, "Second line"))
    }

    @Test
    fun `a blank line is a break`() {
        assertThat(widgetLyricAt(lineTimed, 5_000)).isEqualTo(WidgetLyric(WIDGET_LYRIC_BREAK, 0, "Second line"))
    }

    @Test
    fun `syllable lines fill word by word`() {
        assertThat(widgetLyricAt(syllables, 1_100)?.sungChars).isEqualTo(4)
        assertThat(widgetLyricAt(syllables, 1_400)?.sungChars).isEqualTo(7)
        assertThat(widgetLyricAt(syllables, 1_700)?.sungChars).isEqualTo(9)
    }

    @Test
    fun `a sung syllable line gives way to a break before the next line`() {
        assertThat(widgetLyricAt(syllables, 5_000)).isEqualTo(WidgetLyric(WIDGET_LYRIC_BREAK, 0, "Next"))
    }
}
