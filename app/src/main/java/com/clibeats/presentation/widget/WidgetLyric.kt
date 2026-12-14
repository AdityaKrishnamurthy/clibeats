@file:Suppress("ReturnCount")

package com.clibeats.presentation.widget

import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import com.clibeats.domain.model.Lyrics

/** The lyric line the widget shows: the line being sung, how much of it is sung, and the line after it. */
data class WidgetLyric(
    val current: String,
    /** Characters of [current] already sung (syllable sync); the whole line for line-timed lyrics. */
    val sungChars: Int,
    val next: String,
)

/** Shown while no line is being sung (before the first line, or in an instrumental break). */
internal const val WIDGET_LYRIC_BREAK = "♪"

/**
 * What the widget shows at [positionMs], or null when there's nothing timed to follow (no lyrics, or plain
 * text with no times). Syllable-synced lines report the sung part word by word; line-synced ones light up
 * whole.
 */
internal fun widgetLyricAt(
    lyrics: Lyrics?,
    positionMs: Long,
): WidgetLyric? {
    val lines = (lyrics as? Lyrics.Synced)?.lines?.takeIf { it.isNotEmpty() } ?: return null
    val index = lines.indexOfLast { it.startMs <= positionMs }

    fun nextText(after: Int) = lines.drop(after + 1).firstOrNull { it.text.isNotBlank() }?.text?.trim().orEmpty()
    if (index < 0) return WidgetLyric(WIDGET_LYRIC_BREAK, 0, nextText(-1))
    val line = lines[index]
    // A blank line is a break; so is the gap after a syllable-timed line has been sung, until the next one.
    val finishedWords = line.words.isNotEmpty() && positionMs > line.endMs + BREAK_AFTER_MS
    if (line.text.isBlank() || finishedWords) return WidgetLyric(WIDGET_LYRIC_BREAK, 0, nextText(index))
    val text = line.text.trim()
    val lead = line.text.length - line.text.trimStart().length
    val sung =
        if (line.words.isEmpty()) {
            text.length
        } else {
            // The word being sung counts as sung: the widget only redraws a couple of times a second.
            var chars = 0
            for (word in line.words) {
                if (word.startMs > positionMs) break
                chars += word.text.length
            }
            (chars - lead).coerceIn(0, text.length)
        }
    return WidgetLyric(text, sung, nextText(index))
}

private const val BREAK_AFTER_MS = 2_000L

/** Glyphs the sung colour fades over, so the wipe has a soft leading edge instead of a hard cut. */
private const val FEATHER_CHARS = 4

private const val REST_ALPHA_DARK = 168
private const val REST_ALPHA_LIGHT = 150
private const val SUNG_WHITE_MIX = 0.38f

/**
 * [line] with its first [sung] characters in [sungColor], fading into [restColor] over the last few
 * glyphs. RemoteViews cannot animate a text shader, so the gradient is what makes the highlight read
 * as a wipe that follows the voice rather than two flat colours meeting at a seam.
 *
 * Spans are merged into runs: a 60-glyph line sends three colour spans plus the four feather glyphs,
 * not sixty, because every span crosses Binder on each lyric tick.
 */
internal fun widgetLyricText(
    line: String,
    sung: Int,
    sungColor: Int,
    restColor: Int,
): CharSequence {
    val split = sung.coerceIn(0, line.length)

    fun colorAt(index: Int): Int {
        val remaining = split - index
        return when {
            remaining <= 0 -> restColor
            remaining >= FEATHER_CHARS -> sungColor
            else -> blendArgb(sungColor, restColor, (FEATHER_CHARS - remaining).toFloat() / FEATHER_CHARS)
        }
    }

    return SpannableString(line).apply {
        var start = 0
        while (start < line.length) {
            val color = colorAt(start)
            var end = start + 1
            while (end < line.length && colorAt(end) == color) end++
            setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            start = end
        }
    }
}

/** The bright end of the wipe: the accent keeps its hue but gains enough luminance to stop looking muddy. */
internal fun sungLyricColor(
    accentText: Int,
    lightTheme: Boolean,
): Int = if (lightTheme) accentText else blendArgb(accentText, Color.WHITE, SUNG_WHITE_MIX)

/** The not-yet-sung end of the wipe, dimmed so the sung words stay the brightest thing on the card. */
internal fun restLyricColor(
    primaryText: Int,
    lightTheme: Boolean,
): Int = withAlpha(primaryText, if (lightTheme) REST_ALPHA_LIGHT else REST_ALPHA_DARK)
