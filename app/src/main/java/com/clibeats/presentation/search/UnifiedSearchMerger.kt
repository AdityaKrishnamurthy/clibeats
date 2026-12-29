@file:Suppress("MagicNumber", "ReturnCount")

package com.clibeats.presentation.search

import com.clibeats.domain.model.CollectionKind
import com.clibeats.domain.model.HomeItem
import com.clibeats.domain.model.Playlist
import com.clibeats.domain.model.Track

/**
 * Pure relevance ranking and merging for Unified Search.
 * - Local matches always appear first, ranked by relevance within local results.
 * - Online matches appear immediately underneath in their provider relevance order.
 * - Cross-provider duplicates are NEVER suppressed: identical recordings available locally and online
 *   both appear so the user can choose either source directly.
 * - Only genuinely repeated entries within the same provider are deduplicated using stable source keys.
 */
internal object UnifiedSearchMerger {
    const val LOCAL_PROVIDER_ID = "local"
    const val LOCAL_PLAYLIST_PREFIX = "local_playlist:"

    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}\\s]")
    private val WHITESPACE = Regex("\\s+")

    /** Stable provider-scoped key preventing Compose key collisions across providers. */
    fun stableTrackKey(track: Track): String = "${track.providerId}:${track.id}"

    /** Ranks local tracks by query relevance (exact/prefix/token title matches first, then artist/album). */
    fun rankLocalTracks(
        query: String,
        tracks: List<Track>,
    ): List<Track> {
        val needle = normalizeText(query)
        if (needle.isEmpty() || tracks.size <= 1) return tracks
        val tokens = needle.split(' ').filter { it.isNotEmpty() }
        return tracks.sortedWith(
            compareBy<Track> { trackRelevanceBucket(needle, tokens, it) }
                .thenBy { it.title.lowercase() }
                .thenBy { it.artist.lowercase() },
        )
    }

    /**
     * Merges local tracks first and online tracks immediately underneath as one continuous list.
     * Deduplicates only repeated entries within the same provider via [stableTrackKey]; never
     * suppresses an online track because a matching local track exists.
     */
    fun mergeTracks(
        query: String,
        localTracks: List<Track>,
        onlineTracks: List<Track>,
    ): List<Track> {
        val rankedLocal = rankLocalTracks(query, localTracks).distinctBy(::stableTrackKey)
        val dedupedOnline = onlineTracks.distinctBy(::stableTrackKey)
        return rankedLocal + dedupedOnline
    }

    /** Filters and ranks matching local user playlists as search collection cards. */
    fun filterLocalPlaylists(
        query: String,
        playlists: List<Playlist>,
        covers: Map<String, String?>,
    ): List<HomeItem.Collection> {
        val needle = normalizeText(query)
        if (needle.length < 2) return emptyList()
        val tokens = needle.split(' ').filter { it.isNotEmpty() }
        return playlists
            .mapNotNull { playlist ->
                val norm = normalizeText(playlist.name)
                val bucket = textMatchBucket(needle, tokens, norm) ?: return@mapNotNull null
                bucket to playlist
            }
            .sortedWith(compareBy<Pair<Int, Playlist>> { it.first }.thenBy { it.second.name.lowercase() })
            .map { (_, playlist) ->
                val countLabel = if (playlist.trackCount == 1) "1 song" else "${playlist.trackCount} songs"
                HomeItem.Collection(
                    browseId = LOCAL_PLAYLIST_PREFIX + playlist.id,
                    title = playlist.name,
                    subtitle = "Local · $countLabel",
                    artworkUrl = playlist.artworkUrl ?: covers[playlist.id],
                    kind = CollectionKind.PLAYLIST,
                )
            }
    }

    /** Merges local playlists first and online playlists underneath, deduplicating only by browseId per source. */
    fun mergePlaylists(
        localPlaylists: List<HomeItem.Collection>,
        onlinePlaylists: List<HomeItem.Collection>,
    ): List<HomeItem.Collection> {
        return localPlaylists.distinctBy { it.browseId } + onlinePlaylists.distinctBy { it.browseId }
    }

    private fun trackRelevanceBucket(
        needle: String,
        tokens: List<String>,
        track: Track,
    ): Int {
        val title = normalizeText(track.title)
        val artist = normalizeText(track.artist)
        val album = normalizeText(track.album)
        val titleBucket = textMatchBucket(needle, tokens, title)
        if (titleBucket != null) return titleBucket
        val artistBucket = textMatchBucket(needle, tokens, artist)
        if (artistBucket != null) return 10 + artistBucket
        val albumBucket = textMatchBucket(needle, tokens, album)
        if (albumBucket != null) return 20 + albumBucket
        return 30
    }

    private fun textMatchBucket(
        needle: String,
        tokens: List<String>,
        haystack: String,
    ): Int? {
        if (haystack.isEmpty()) return null
        return when {
            haystack == needle -> 0
            haystack.startsWith(needle) -> 1
            haystack.split(' ').any { it == needle } -> 2
            tokens.size > 1 && tokens.all { haystack.contains(it) } -> 3
            haystack.contains(needle) -> 4
            else -> null
        }
    }

    private fun normalizeText(value: String): String {
        return NON_ALNUM.replace(value.lowercase(), " ").replace(WHITESPACE, " ").trim()
    }
}
