@file:Suppress("MagicNumber")

package com.clibeats.presentation.search

import com.clibeats.domain.model.CollectionKind
import com.clibeats.domain.model.HomeItem
import com.clibeats.domain.model.Playlist
import com.clibeats.domain.model.Track
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UnifiedSearchMergerTest {
    @Test
    fun `preserves both local and online copies of identical recordings with local always first`() {
        val localExact = track("local:1", "Blinding Lights", "The Weeknd", 200_000L, "local")
        val onlineExact = track("yt:1", "Blinding Lights", "The Weeknd", 200_000L, "youtube_music")
        val onlineLive = track("yt:2", "Blinding Lights (Live)", "The Weeknd", 215_000L, "youtube_music")
        val onlineRemix = track("yt:3", "Blinding Lights (Remix)", "The Weeknd", 201_000L, "youtube_music")

        val merged =
            UnifiedSearchMerger.mergeTracks(
                query = "Blinding Lights",
                localTracks = listOf(localExact),
                onlineTracks = listOf(onlineExact, onlineLive, onlineRemix),
            )

        assertThat(merged.map { it.id })
            .containsExactly("local:1", "yt:1", "yt:2", "yt:3")
            .inOrder()
    }

    @Test
    fun `deduplicates only within same provider and preserves identical raw ids across providers`() {
        val localTrack = track("same_raw_id", "Starboy", "The Weeknd", 230_000L, "local")
        val localDup = track("same_raw_id", "Starboy", "The Weeknd", 230_000L, "local")
        val onlineTrack = track("same_raw_id", "Starboy", "The Weeknd", 230_000L, "youtube_music")
        val onlineDup = track("same_raw_id", "Starboy", "The Weeknd", 230_000L, "youtube_music")

        val merged =
            UnifiedSearchMerger.mergeTracks(
                query = "Starboy",
                localTracks = listOf(localTrack, localDup),
                onlineTracks = listOf(onlineTrack, onlineDup),
            )

        assertThat(merged).hasSize(2)
        assertThat(merged[0].providerId).isEqualTo("local")
        assertThat(merged[1].providerId).isEqualTo("youtube_music")
        assertThat(UnifiedSearchMerger.stableTrackKey(merged[0]))
            .isNotEqualTo(UnifiedSearchMerger.stableTrackKey(merged[1]))
    }

    @Test
    fun `ranks exact title before prefix, contains, artist, and album matches within local results`() {
        val albumMatch = track("l5", "Midnight Rain", "Other", 180_000L, "local", album = "After Hours")
        val artistMatch = track("l4", "Save Your Tears", "After Hours Band", 180_000L, "local")
        val containsMatch = track("l3", "Live After Hours", "Artist", 180_000L, "local")
        val prefixMatch = track("l2", "After Hours Deluxe", "The Weeknd", 180_000L, "local")
        val exactMatch = track("l1", "After Hours", "The Weeknd", 180_000L, "local")

        val ranked =
            UnifiedSearchMerger.rankLocalTracks(
                "after hours",
                listOf(albumMatch, artistMatch, containsMatch, prefixMatch, exactMatch),
            )

        assertThat(ranked.map { it.id }).containsExactly("l1", "l2", "l3", "l4", "l5").inOrder()
    }

    @Test
    fun `preserves both local and online playlists with identical titles`() {
        val localPlaylists =
            UnifiedSearchMerger.filterLocalPlaylists(
                query = "night",
                playlists =
                    listOf(
                        Playlist("p1", "Night Drive", null, null, 12, isOwned = true, providerId = "local"),
                        Playlist("p2", "Morning Chill", null, null, 5, isOwned = true, providerId = "local"),
                    ),
                covers = mapOf("p1" to "file:///cover.jpg"),
            )
        assertThat(localPlaylists).hasSize(1)
        assertThat(localPlaylists[0].browseId).isEqualTo("${UnifiedSearchMerger.LOCAL_PLAYLIST_PREFIX}p1")
        assertThat(localPlaylists[0].artworkUrl).isEqualTo("file:///cover.jpg")

        val online =
            listOf(
                HomeItem.Collection("VL1", "Night Drive", "YouTube Music", null, CollectionKind.PLAYLIST),
                HomeItem.Collection("VL2", "Late Night Synthwave", "YouTube Music", null, CollectionKind.PLAYLIST),
            )
        val merged = UnifiedSearchMerger.mergePlaylists(localPlaylists, online)
        assertThat(merged.map { it.browseId })
            .containsExactly("${UnifiedSearchMerger.LOCAL_PLAYLIST_PREFIX}p1", "VL1", "VL2")
            .inOrder()
    }

    @Suppress("LongParameterList")
    private fun track(
        id: String,
        title: String,
        artist: String,
        durationMs: Long,
        providerId: String,
        album: String = "",
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        artworkUrl = null,
        streamUrl = null,
        providerId = providerId,
    )
}
