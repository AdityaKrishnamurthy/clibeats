@file:Suppress("ReturnCount")

package com.clibeats.presentation.widget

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

/** [line] with its first [sung] characters in [sungColor] and the rest in [restColor]. */
internal fun widgetLyricText(
    line: String,
    sung: Int,
    sungColor: Int,
    restColor: Int,
): CharSequence {
    val split = sung.coerceIn(0, line.length)
    return SpannableString(line).apply {
        if (split > 0) setSpan(ForegroundColorSpan(sungColor), 0, split, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (split < line.length) {
            setSpan(ForegroundColorSpan(restColor), split, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
