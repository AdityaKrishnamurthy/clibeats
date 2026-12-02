package com.clibeats.domain.model

/** The lyrics services the lyrics view lets you choose from. [label] starts each one's [Lyrics.source]. */
enum class LyricsProvider(
    val label: String,
) {
    LYRICS_PLUS("LyricsPlus"),
    BETTER_LYRICS("BetterLyrics"),
    LRCLIB("LRCLIB"),
    YOUTUBE_MUSIC("YouTube Music"),
    LYRICS_OVH("lyrics.ovh"),
    ;

    companion object {
        /** Which service [lyrics] came from; null for lyrics from the song's own file. */
        fun of(lyrics: Lyrics): LyricsProvider? = entries.firstOrNull { lyrics.source?.startsWith(it.label) == true }
    }
}

/** What one service answered for a song, in the source list. */
sealed interface SourceStatus {
    data object Searching : SourceStatus

    data class Found(
        val lyrics: Lyrics,
    ) : SourceStatus

    /** The service answered: it has no lyrics for this song. */
    data object Missing : SourceStatus

    /** The service couldn't be reached (offline, down, too slow). */
    data object Unreachable : SourceStatus
}
