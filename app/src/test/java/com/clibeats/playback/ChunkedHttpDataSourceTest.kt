@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.min

@OptIn(UnstableApi::class)
class ChunkedHttpDataSourceTest {
    private fun googleVideoUri(query: String = "id=1"): Uri =
        mock<Uri>().also {
            whenever(it.scheme).thenReturn("https")
            whenever(it.host).thenReturn("rr3---sn-test.googlevideo.com")
            whenever(it.getQueryParameter("range")).thenReturn(null)
            whenever(it.toString()).thenReturn("https://rr3---sn-test.googlevideo.com/videoplayback?$query")
        }

    private class FakeRangeDataSource(
        private val payload: ByteArray,
        private val supportRange: Boolean = true,
        private val failOnceOnOpenAt: Long? = null,
        private val fail403OnOpenAt: Long? = null,
    ) : DataSource {
        val openedSpecs = mutableListOf<DataSpec>()
        private var failedOnce = false
        private var cursor = 0
        private var limit = 0
        private var currentHeaders: Map<String, List<String>> = emptyMap()
        private var currentUri: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            openedSpecs += dataSpec
            currentUri = dataSpec.uri
            if (fail403OnOpenAt != null && dataSpec.position == fail403OnOpenAt) {
                throw HttpDataSource.InvalidResponseCodeException(
                    403,
                    "Forbidden",
                    null,
                    emptyMap(),
                    dataSpec,
                    ByteArray(0),
                )
            }
            if (failOnceOnOpenAt != null && dataSpec.position == failOnceOnOpenAt && !failedOnce) {
                failedOnce = true
                throw IOException("Connection reset by peer")
            }
            val start = dataSpec.position.toInt()
            if (!supportRange) {
                cursor = start
                limit = payload.size
                currentHeaders = emptyMap()
                return (limit - cursor).toLong()
            }
            val endExclusive =
                if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                    payload.size
                } else {
                    min(payload.size, start + dataSpec.length.toInt())
                }
            cursor = start
            limit = endExclusive
            currentHeaders = mapOf("Content-Range" to listOf("bytes $start-${endExclusive - 1}/${payload.size}"))
            return (endExclusive - start).toLong()
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (cursor >= limit) return C.RESULT_END_OF_INPUT
            val count = min(length, limit - cursor)
            System.arraycopy(payload, cursor, buffer, offset, count)
            cursor += count
            return count
        }

        override fun getUri(): Uri? = currentUri

        override fun getResponseHeaders(): Map<String, List<String>> = currentHeaders

        override fun close() = Unit
    }

    private fun readAll(source: DataSource): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(17)
        while (true) {
            val n = source.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    @Test
    fun splitsUnboundedGoogleVideoIntoBoundedChunksAndReturnsFullLength() {
        val payload = ByteArray(100) { it.toByte() }
        val upstream = FakeRangeDataSource(payload)
        val chunked = ChunkedHttpDataSource(upstream, chunkBytes = 32L)
        val spec = DataSpec.Builder().setUri(googleVideoUri()).setPosition(0L).build()

        val length = chunked.open(spec)
        val read = readAll(chunked)
        chunked.close()

        assertThat(length).isEqualTo(100L)
        assertThat(read).isEqualTo(payload)
        assertThat(upstream.openedSpecs.map { it.position to it.length })
            .containsExactly(0L to 32L, 32L to 32L, 64L to 32L, 96L to 4L)
            .inOrder()
    }

    @Test
    fun retriesTransientMidStreamChunkFailureTransparently() {
        val payload = ByteArray(80) { (it * 3).toByte() }
        val upstream = FakeRangeDataSource(payload, failOnceOnOpenAt = 32L)
        val chunked = ChunkedHttpDataSource(upstream, chunkBytes = 32L)

        chunked.open(DataSpec.Builder().setUri(googleVideoUri()).setPosition(0L).build())
        val read = readAll(chunked)
        chunked.close()

        assertThat(read).isEqualTo(payload)
        assertThat(upstream.openedSpecs.count { it.position == 32L }).isEqualTo(2)
    }

    @Test
    fun propagatesHttp403ImmediatelyWithoutSwallowing() {
        val payload = ByteArray(80) { it.toByte() }
        val upstream = FakeRangeDataSource(payload, fail403OnOpenAt = 32L)
        val chunked = ChunkedHttpDataSource(upstream, chunkBytes = 32L)

        chunked.open(DataSpec.Builder().setUri(googleVideoUri()).setPosition(0L).build())
        assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) {
            readAll(chunked)
        }
        chunked.close()
    }

    @Test
    fun fallsBackToSingleStreamWhenServerIgnoresRangeHeader() {
        val payload = ByteArray(64) { (it + 7).toByte() }
        val upstream = FakeRangeDataSource(payload, supportRange = false)
        val chunked = ChunkedHttpDataSource(upstream, chunkBytes = 20L)

        val length = chunked.open(DataSpec.Builder().setUri(googleVideoUri()).setPosition(0L).build())
        val read = readAll(chunked)
        chunked.close()

        assertThat(length).isEqualTo(64L)
        assertThat(read).isEqualTo(payload)
        assertThat(upstream.openedSpecs).hasSize(1)
    }

    @Test
    fun leavesNonGoogleVideoRequestsUnchunked() {
        val payload = ByteArray(64) { it.toByte() }
        val upstream = FakeRangeDataSource(payload)
        val chunked = ChunkedHttpDataSource(upstream, chunkBytes = 16L)
        val otherUri =
            mock<Uri>().also {
                whenever(it.scheme).thenReturn("https")
                whenever(it.host).thenReturn("example.com")
            }

        chunked.open(DataSpec.Builder().setUri(otherUri).setPosition(0L).build())
        val read = readAll(chunked)
        chunked.close()

        assertThat(read).isEqualTo(payload)
        assertThat(upstream.openedSpecs).hasSize(1)
        assertThat(upstream.openedSpecs.single().length).isEqualTo(C.LENGTH_UNSET.toLong())
    }
}
