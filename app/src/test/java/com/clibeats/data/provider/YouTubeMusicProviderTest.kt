@file:Suppress("ForbiddenImport")

package com.clibeats.data.provider

import com.clibeats.data.provider.api.InnerTubeApi
import com.clibeats.data.provider.dto.PlayerResponse
import com.clibeats.data.provider.dto.SearchResponse
import com.clibeats.data.provider.youtube.ExtractedStreamInfo
import com.clibeats.data.provider.youtube.NewPipeExtractorResolver
import com.clibeats.data.provider.youtube.PoTokenGenerator
import com.clibeats.data.provider.youtube.StreamCacheManager
import com.clibeats.domain.provider.ProviderResult
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class YouTubeMusicProviderTest {
    private lateinit var api: InnerTubeApi
    private lateinit var poTokenGenerator: PoTokenGenerator
    private lateinit var streamCacheManager: StreamCacheManager
    private lateinit var newPipeExtractorResolver: NewPipeExtractorResolver
    private lateinit var provider: YouTubeMusicProvider

    @Before
    fun setUp() {
        api = mock()
        poTokenGenerator = mock()
        streamCacheManager = StreamCacheManager()
        newPipeExtractorResolver = mock()
        provider = YouTubeMusicProvider(api, poTokenGenerator, streamCacheManager, newPipeExtractorResolver)
    }

    @Test
    fun `search returns Success with empty list when response has null contents`() =
        runTest {
            whenever(api.search(any())).thenReturn(SearchResponse(contents = null))

            val result = provider.search("Wonderwall")

            assertThat(result).isInstanceOf(ProviderResult.Success::class.java)
            assertThat((result as ProviderResult.Success).data).isEmpty()
        }

    @Test
    fun `search returns Error when api throws exception`() =
        runTest {
            whenever(api.search(any())).thenThrow(RuntimeException("network error"))

            val result = provider.search("Wonderwall")

            assertThat(result).isInstanceOf(ProviderResult.Error::class.java)
            assertThat((result as ProviderResult.Error).message).contains("network error")
        }

    @Test
    fun `stream returns Error when player response has null streamingData`() =
        runTest {
            whenever(api.player(any(), anyOrNull())).thenReturn(PlayerResponse(streamingData = null))

            val result = provider.stream("someVideoId")

            assertThat(result).isInstanceOf(ProviderResult.Error::class.java)
        }

    @Test
    fun `stream returns Error when api throws exception`() =
        runTest {
            whenever(api.player(any(), anyOrNull())).thenThrow(RuntimeException("player error"))

            val result = provider.stream("someVideoId")

            assertThat(result).isInstanceOf(ProviderResult.Error::class.java)
        }

    @Test
    fun `rejected stream retries with alternate extractor before primary client`() =
        runTest {
            val alternate =
                ExtractedStreamInfo(
                    url = "https://example.org/music",
                    host = "example.org",
                    itag = 140,
                    mimeType = "audio/mp4",
                    bitrate = 128_000,
                    expiresAtMs = Long.MAX_VALUE,
                )
            whenever(newPipeExtractorResolver.resolveStream(any(), any(), any())).thenReturn(alternate)
            provider.preferFallback("someVideoId")

            val result = provider.stream("someVideoId")

            assertThat((result as ProviderResult.Success).data).isEqualTo(alternate.url)
            verifyNoInteractions(api)
        }

    @Test
    fun `playlists returns empty Success`() =
        runTest {
            val result = provider.playlists()
            assertThat(result).isInstanceOf(ProviderResult.Success::class.java)
            assertThat((result as ProviderResult.Success).data).isEmpty()
        }

    @Test
    fun `queue returns empty Success`() =
        runTest {
            val result = provider.queue()
            assertThat(result).isInstanceOf(ProviderResult.Success::class.java)
            assertThat((result as ProviderResult.Success).data).isEmpty()
        }

    @Test
    fun `relatedTracks returns Error when next throws exception`() =
        runTest {
            whenever(api.next(any())).thenThrow(RuntimeException("radio error"))

            val result = provider.relatedTracks("vid123")

            assertThat(result).isInstanceOf(ProviderResult.Error::class.java)
        }

    @Test
    fun `provider has correct id and displayName`() {
        assertThat(provider.providerId).isEqualTo("youtube_music")
        assertThat(provider.displayName).isEqualTo("YouTube Music")
    }

    @Test
    fun `invalidateCache bypasses fast path once so 403 retries fall through to secondary resolver`() =
        runTest {
            val secondaryStream =
                com.clibeats.data.provider.youtube.ExtractedStreamInfo(
                    url = "https://example.googlevideo.com/secondary",
                    host = "example.googlevideo.com",
                    itag = 251,
                    mimeType = "audio/webm",
                    bitrate = 140_000,
                    expiresAtMs = System.currentTimeMillis() + 3_600_000L,
                )
            whenever(newPipeExtractorResolver.resolveStream(any(), any(), any())).thenReturn(secondaryStream)

            provider.invalidateCache("youtube_music:8BiLurrzFRw")
            val result = provider.stream("youtube_music:8BiLurrzFRw")

            assertThat(result).isInstanceOf(ProviderResult.Success::class.java)
            assertThat((result as ProviderResult.Success).data).isEqualTo(secondaryStream.url)
        }
}
