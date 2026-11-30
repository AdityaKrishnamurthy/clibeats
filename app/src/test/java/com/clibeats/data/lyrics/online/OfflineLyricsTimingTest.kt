@file:Suppress("ForbiddenImport")

package com.clibeats.data.lyrics.online

import com.clibeats.data.local.dao.LyricsCacheDao
import com.clibeats.data.provider.api.InnerTubeApi
import com.clibeats.domain.model.LyricLine
import com.clibeats.domain.model.Lyrics
import com.clibeats.domain.model.Track
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import org.mockito.kotlin.mock
import java.io.IOException

class OfflineLyricsTimingTest {
    private val track = Track("song", "Song", "Artist", "Album", 0, null, null, "ytmusic")
    private val lineTimed = Lyrics.Synced(listOf(LyricLine(1_000, 2_000, "Hello world")))

    @Test
    fun `download upgrades cached line timing when a source provides syllables`() =
        runTest {
            val client =
                OkHttpClient.Builder().addInterceptor { chain ->
                    val body =
                        when (chain.request().url.host) {
                            "lyricsplus.prjktla.my.id" ->
                                """{"type":"Line","lyrics":[{"time":1000,"duration":1000,"text":"Hello world"}]}"""
                            "lyricsplus.binimum.org" ->
                                """
                                {"type":"Word","metadata":{"source":"Apple"},"lyrics":[
                                  {"time":1000,"duration":1000,"text":"Hello world","syllabus":[
                                    {"time":1000,"duration":300,"text":"Hello "},
                                    {"time":1300,"duration":700,"text":"world"}]}]}
                                """.trimIndent()
                            else -> null
                        }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(if (body == null) 404 else 200)
                        .message("fixture")
                        .body(body.orEmpty().toResponseBody())
                        .build()
                }.build()
            val repository = OnlineLyricsRepository(client, mock<LyricsCacheDao>(), mock<InnerTubeApi>())
            repository.save(track.id, lineTimed)
            repository.prefetch(track)
            assertThat((repository.cached(track) as Lyrics.Synced).hasWordTiming).isTrue()
            repository.save(track.id, lineTimed)
            assertThat((repository.cached(track) as Lyrics.Synced).hasWordTiming).isTrue()
        }

    @Test
    fun `export can still use saved line timing while offline`() =
        runTest {
            val client = OkHttpClient.Builder().addInterceptor { throw IOException("Offline") }.build()
            val repository = OnlineLyricsRepository(client, mock<LyricsCacheDao>(), mock<InnerTubeApi>())
            repository.save(track.id, lineTimed)
            assertThat(repository.lyricsFor(track, preferSyllables = true))
                .isEqualTo(OnlineLyricsResult.Found(lineTimed))
        }
}
