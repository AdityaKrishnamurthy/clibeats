@file:Suppress("ForbiddenImport")

package com.clibeats.data.download

import com.clibeats.domain.model.Track
import com.clibeats.playback.StreamResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

class DownloadStreamFetcherTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val streamResolver: dagger.Lazy<StreamResolver> = mock()

    @Test
    fun `TrackDownloadWorker toInputData and trackFromInput roundtrip track fields`() {
        val original =
            Track(
                id = "yt:abc",
                title = "Nightfall",
                artist = "Kavinsky",
                album = "OutRun",
                durationMs = 240_000L,
                artworkUrl = "https://img.example/cover.jpg",
                streamUrl = "https://cdn.example/stream.m4a",
                providerId = "youtube_music",
            )

        val restored = TrackDownloadWorker.trackFromInput(TrackDownloadWorker.toInputData(original))

        assertThat(restored).isEqualTo(original)
    }

    @Test
    fun `DownloadStreamFetcher resumes from chunks checkpoint without re-downloading completed ranges`() =
        runTest {
            val payload = ByteArray(1_200_000) { idx -> (idx % 251).toByte() }
            val dir = tempFolder.newFolder("dl")
            val firstChunkLen = 1_048_576
            val partFile =
                File(dir, "resume.part").apply {
                    RandomAccessFile(this, "rw").use { raf ->
                        raf.setLength(payload.size.toLong())
                        raf.write(payload, 0, firstChunkLen)
                    }
                }
            val chunksFile =
                File(dir, "resume.chunks").apply {
                    writeText("v1:${payload.size}:m4a:audio/mp4\n0\n")
                }

            val server = MockWebServer()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val header = request.getHeader("Range").orEmpty().removePrefix("bytes=")
                        val (fromStr, toStr) = header.split("-")
                        val from = fromStr.toInt()
                        val to = toStr.toInt()
                        val slice = payload.copyOfRange(from, to + 1)
                        return MockResponse()
                            .setResponseCode(206)
                            .addHeader("Content-Range", "bytes $from-$to/${payload.size}")
                            .addHeader("Content-Type", "audio/mp4")
                            .setBody(Buffer().write(slice))
                    }
                }
            server.start()
            try {
                val fetcher = DownloadStreamFetcher(OkHttpClient(), streamResolver)
                val percents = mutableListOf<Int>()
                val format = fetcher.fetch(server.url("/track.m4a").toString(), partFile, chunksFile) { percents += it }

                assertThat(format).isEqualTo(DownloadFormat("m4a", "audio/mp4"))
                assertThat(server.requestCount).isEqualTo(1)
                assertThat(partFile.readBytes()).isEqualTo(payload)
                assertThat(percents.last()).isEqualTo(100)
            } finally {
                server.shutdown()
            }
        }

    @Test
    fun `fetch falls back to full GET when 206 omits Content-Range total`() =
        runTest {
            val payload = ByteArray(1_500_000) { idx -> (idx % 199).toByte() }
            val firstSlice = payload.copyOfRange(0, 1_048_576)
            val dir = tempFolder.newFolder("dl_wildcard")
            val partFile = File(dir, "track.part")
            val chunksFile = File(dir, "track.chunks")

            val server = MockWebServer()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        if (request.getHeader("Range") != null) {
                            MockResponse()
                                .setResponseCode(206)
                                .addHeader("Content-Range", "bytes 0-1048575/*")
                                .addHeader("Content-Type", "audio/mp4")
                                .setBody(Buffer().write(firstSlice))
                        } else {
                            MockResponse()
                                .setResponseCode(200)
                                .addHeader("Content-Type", "audio/mp4")
                                .setBody(Buffer().write(payload))
                        }
                }
            server.start()
            try {
                val fetcher = DownloadStreamFetcher(OkHttpClient(), streamResolver)
                val format =
                    fetcher.fetch(
                        server.url("/videoplayback?clen=${payload.size}").toString(),
                        partFile,
                        chunksFile,
                    ) {}

                assertThat(format).isEqualTo(DownloadFormat("m4a", "audio/mp4"))
                assertThat(server.requestCount).isEqualTo(2)
                assertThat(partFile.readBytes()).isEqualTo(payload)
            } finally {
                server.shutdown()
            }
        }

    @Test
    fun `DownloadStreamFetcher rejects chunked 200 stream shorter than URL clen`() =
        runTest {
            val dir = tempFolder.newFolder("dl_clen_mismatch")
            val partFile = File(dir, "track.part")
            val chunksFile = File(dir, "track.chunks")
            val truncated = ByteArray(500_000) { 7 }

            val server = MockWebServer()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "audio/webm")
                            .setChunkedBody(Buffer().write(truncated), 16_384)
                }
            server.start()
            try {
                val fetcher = DownloadStreamFetcher(OkHttpClient(), streamResolver)
                var threw: IOException? = null
                try {
                    fetcher.fetch(
                        server.url("/videoplayback?clen=3000000").toString(),
                        partFile,
                        chunksFile,
                    ) {}
                } catch (e: IOException) {
                    threw = e
                }
                assertThat(threw).isNotNull()
                assertThat(threw!!.message).contains("500000")
            } finally {
                server.shutdown()
            }
        }

    @Test
    fun `resolveStreamUrl asks for the best stream, not the track's own (maybe Data saver) one`() =
        runTest {
            val resolver: StreamResolver = mock()
            whenever(streamResolver.get()).thenReturn(resolver)
            val track =
                Track(
                    id = "yt:song",
                    title = "Song",
                    artist = "Artist",
                    album = "Album",
                    durationMs = 120_000L,
                    artworkUrl = null,
                    // A low-bitrate stream picked for playback with Data saver on.
                    streamUrl = "https://rr1.googlevideo.com/videoplayback?mime=audio%2Fwebm&itag=249",
                    providerId = "youtube_music",
                )
            org.mockito.kotlin.whenever(
                resolver.resolveForDownload(
                    org.mockito.kotlin.eq(track.copy(streamUrl = null)),
                    org.mockito.kotlin.any(),
                    org.mockito.kotlin.eq(false),
                ),
            ).thenReturn(
                track.copy(streamUrl = "https://rr1.googlevideo.com/videoplayback?mime=audio%2Fwebm&itag=251"),
            )

            val fetcher = DownloadStreamFetcher(OkHttpClient(), streamResolver)
            val resolved = fetcher.resolveStreamUrl(track, forceRefresh = false)

            assertThat(resolved).contains("itag=251")
        }

    @Test
    fun `Data saver streams are recognised so downloads fetch the best one`() {
        assertThat(isLowQualityStream("https://rr1.googlevideo.com/videoplayback?itag=249&mime=audio%2Fwebm")).isTrue()
        assertThat(isLowQualityStream("https://rr1.googlevideo.com/videoplayback?mime=audio%2Fwebm&itag=250")).isTrue()
        assertThat(isLowQualityStream("https://rr1.googlevideo.com/videoplayback?itag=251&mime=audio%2Fwebm")).isFalse()
        assertThat(isLowQualityStream("https://rr1.googlevideo.com/videoplayback?itag=140")).isFalse()
        assertThat(isLowQualityStream("https://example.com/audio.webm")).isFalse()
    }
}
