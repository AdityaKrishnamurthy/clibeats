package com.clibeats.domain.provider

import com.clibeats.domain.model.Playlist
import com.clibeats.domain.model.Track

interface MusicProvider {
    val providerId: String
    val displayName: String

    suspend fun search(
        query: String,
        limit: Int = 20,
    ): ProviderResult<List<Track>>

    suspend fun trending(limit: Int = 20): ProviderResult<List<Track>>

    suspend fun getTrack(trackId: String): ProviderResult<Track>

    suspend fun stream(trackId: String): ProviderResult<String>

    /**
     * Resolves a stream URL suitable for offline downloading (preferring `.m4a` / `audio/mp4` when
     * the provider supports multiple containers so external Android players reliably read metadata
     * and artwork). Defaults to [stream].
     */
    suspend fun streamForDownload(trackId: String): ProviderResult<String> = stream(trackId)

    suspend fun relatedTracks(
        trackId: String,
        limit: Int = 15,
    ): ProviderResult<List<Track>> = ProviderResult.Success(emptyList())

    suspend fun playlists(): ProviderResult<List<Playlist>>

    suspend fun queue(): ProviderResult<List<Track>>
}
