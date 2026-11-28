package com.clibeats.data.lyrics

import com.clibeats.domain.model.LyricLine
import com.clibeats.domain.model.Lyrics
import java.util.Locale

/**
 * Formats domain [Lyrics] (word/syllable-synced, line-synced, or plain text) into standard/enhanced LRC
 * text so exported audio files round-trip cleanly through [LrcParser] and external players.
 */
object LrcFormatter {
    fun format(
        lyrics: Lyrics,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
    ): String {
        val out = StringBuilder()
        appendHeaders(out, title, artist, album)
        when (lyrics) {
            is Lyrics.Synced -> lyrics.lines.forEach { appendSyncedLine(out, it) }
            is Lyrics.Plain -> out.append(lyrics.text.trim())
        }
        return out.toString().trim()
    }

    private fun appendHeaders(
        out: StringBuilder,
        title: String?,
        artist: String?,
        album: String?,
    ) {
        val cleanTitle = title?.trim().orEmpty()
        val cleanArtist = artist?.trim()?.takeUnless { it.equals("Unknown Artist", ignoreCase = true) }.orEmpty()
        val cleanAlbum = album?.trim()?.takeUnless { it.equals("Unknown Album", ignoreCase = true) }.orEmpty()
        if (cleanTitle.isNotEmpty()) out.append("[ti:").append(cleanTitle).append("]\n")
        if (cleanArtist.isNotEmpty()) out.append("[ar:").append(cleanArtist).append("]\n")
        if (cleanAlbum.isNotEmpty()) out.append("[al:").append(cleanAlbum).append("]\n")
    }

    private fun appendSyncedLine(
        out: StringBuilder,
        line: LyricLine,
    ) {
        out.append('[').append(formatStamp(line.startMs)).append(']')
        if (line.words.isNotEmpty()) {
            line.words.forEach { word ->
                out.append('<').append(formatStamp(word.startMs)).append('>').append(word.text)
            }
            val endMs = line.words.last().endMs
            if (endMs >= line.words.last().startMs) {
                out.append('<').append(formatStamp(endMs)).append('>')
            }
        } else {
            out.append(line.text)
        }
        out.append('\n')
    }

    private fun formatStamp(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalCentis = clamped / CENTIS_DIVISOR
        val centis = totalCentis % HUNDRED
        val totalSecs = totalCentis / HUNDRED
        val secs = totalSecs % SECONDS_PER_MIN
        val mins = totalSecs / SECONDS_PER_MIN
        return String.format(Locale.US, "%02d:%02d.%02d", mins, secs, centis)
    }

    private const val CENTIS_DIVISOR = 10L
    private const val HUNDRED = 100L
    private const val SECONDS_PER_MIN = 60L
}
