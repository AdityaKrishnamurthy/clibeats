@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import androidx.media3.datasource.TransferListener
import java.io.IOException
import kotlin.math.min

/**
 * Splits unbounded YouTube `googlevideo.com` progressive HTTP requests into bounded byte-range
 * chunks (512 KB each) over the pooled HTTP/2 connection.
 *
 * YouTube's CDN severely throttles single unbounded GETs (~32 KB/s after the initial burst,
 * causing mid-song stalls), whereas bounded 512 KB Range requests burst at full line speed
 * (~5 MB/s, caching an entire song in under a second) and let transient socket resets retry a
 * single chunk transparently without interrupting playback.
 */
@OptIn(UnstableApi::class)
class ChunkedHttpDataSource(
    private val upstream: DataSource,
    private val chunkBytes: Long = DEFAULT_CHUNK_BYTES,
) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    private var baseSpec: DataSpec? = null
    private var chunked = false
    private var nextPosition = 0L
    private var totalRemaining = C.LENGTH_UNSET.toLong()
    private var chunkRemaining = 0L
    private var chunkOpen = false

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        closeQuietly()
        baseSpec = dataSpec
        chunked = shouldChunk(dataSpec, chunkBytes)
        if (!chunked) {
            chunkOpen = true
            return upstream.open(dataSpec)
        }
        return openChunked(dataSpec)
    }

    private fun openChunked(dataSpec: DataSpec): Long {
        nextPosition = dataSpec.position
        val requested = dataSpec.length
        val firstSize =
            if (requested == C.LENGTH_UNSET.toLong()) chunkBytes else min(chunkBytes, requested)
        val opened = openChunk(dataSpec, nextPosition, firstSize)
        val documentLength = parseDocumentSize(upstream.responseHeaders)
        if (documentLength == C.LENGTH_UNSET.toLong() || documentLength <= nextPosition) {
            // Server ignored Range and sent a full 200 stream; read it directly without re-opening.
            chunked = false
            totalRemaining = opened
            chunkRemaining = opened
            return opened
        }
        val available = documentLength - nextPosition
        totalRemaining = if (requested == C.LENGTH_UNSET.toLong()) available else min(requested, available)
        chunkRemaining = if (opened == C.LENGTH_UNSET.toLong()) firstSize else min(opened, totalRemaining)
        nextPosition += chunkRemaining
        return totalRemaining
    }

    @Suppress("ReturnCount")
    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (length == 0) return 0
        if (!chunked) return upstream.read(buffer, offset, length)
        if (totalRemaining == 0L) return C.RESULT_END_OF_INPUT

        if (chunkRemaining == 0L) {
            advanceChunk()
            if (chunkRemaining == 0L) return C.RESULT_END_OF_INPUT
        }

        val toRead = min(length.toLong(), min(chunkRemaining, totalRemaining)).toInt()
        val read = readWithSingleChunkRetry(buffer, offset, toRead)
        if (read == C.RESULT_END_OF_INPUT) {
            chunkRemaining = 0L
            return if (totalRemaining > 0L) {
                advanceChunk()
                if (chunkRemaining == 0L) C.RESULT_END_OF_INPUT else read(buffer, offset, length)
            } else {
                C.RESULT_END_OF_INPUT
            }
        }
        chunkRemaining -= read
        totalRemaining -= read
        return read
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        baseSpec = null
        chunked = false
        totalRemaining = 0L
        chunkRemaining = 0L
        closeQuietly()
    }

    private fun advanceChunk() {
        closeQuietly()
        val spec = baseSpec ?: return
        if (totalRemaining <= 0L) {
            chunkRemaining = 0L
            return
        }
        val size = min(chunkBytes, totalRemaining)
        val opened = openChunkWithRetry(spec, nextPosition, size)
        chunkRemaining = if (opened == C.LENGTH_UNSET.toLong()) size else min(opened, totalRemaining)
        nextPosition += chunkRemaining
    }

    private fun openChunkWithRetry(
        spec: DataSpec,
        position: Long,
        length: Long,
    ): Long {
        var lastError: IOException? = null
        for (attempt in 0..MAX_CHUNK_RETRIES) {
            try {
                return openChunk(spec, position, length)
            } catch (e: IOException) {
                closeQuietly()
                if (!isTransientChunkError(e) || attempt == MAX_CHUNK_RETRIES) throw e
                lastError = e
                sleepQuietly(RETRY_BACKOFF_MS)
            }
        }
        throw lastError ?: IOException("Chunk open failed")
    }

    private fun readWithSingleChunkRetry(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        return try {
            upstream.read(buffer, offset, length)
        } catch (e: IOException) {
            val spec = baseSpec
            if (!isTransientChunkError(e) || spec == null) throw e
            // Re-open only the unread tail of the active chunk from the exact current byte offset.
            val currentPos = nextPosition - chunkRemaining
            closeQuietly()
            sleepQuietly(RETRY_BACKOFF_MS)
            val reopened = openChunk(spec, currentPos, chunkRemaining)
            chunkRemaining = if (reopened == C.LENGTH_UNSET.toLong()) chunkRemaining else min(reopened, totalRemaining)
            upstream.read(buffer, offset, min(length.toLong(), chunkRemaining).toInt())
        }
    }

    private fun openChunk(
        spec: DataSpec,
        position: Long,
        length: Long,
    ): Long {
        val chunkSpec =
            spec.buildUpon()
                .setPosition(position)
                .setLength(length)
                .build()
        val opened = upstream.open(chunkSpec)
        chunkOpen = true
        return opened
    }

    private fun closeQuietly() {
        if (!chunkOpen) return
        chunkOpen = false
        runCatching { upstream.close() }
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val chunkBytes: Long = DEFAULT_CHUNK_BYTES,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ChunkedHttpDataSource(
                upstream = upstreamFactory.createDataSource(),
                chunkBytes = chunkBytes,
            )
    }

    companion object {
        const val DEFAULT_CHUNK_BYTES = 524_288L // 512 KB
        private const val MAX_CHUNK_RETRIES = 1
        private const val RETRY_BACKOFF_MS = 200L
        private const val HTTP_CLIENT_ERROR_MIN = 400
        private const val HTTP_SERVER_ERROR_MIN = 500

        internal fun shouldChunk(
            spec: DataSpec,
            chunkBytes: Long,
        ): Boolean {
            val scheme = spec.uri.scheme?.lowercase()
            val isHttp = scheme == "http" || scheme == "https"
            val isGoogleVideo = spec.uri.host?.lowercase().orEmpty().endsWith("googlevideo.com")
            val wantsChunking = spec.length == C.LENGTH_UNSET.toLong() || spec.length > chunkBytes
            return isHttp && isGoogleVideo && spec.uri.getQueryParameter("range") == null && wantsChunking
        }

        internal fun parseDocumentSize(headers: Map<String, List<String>>): Long {
            val rangeHeader =
                headers.entries
                    .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                    ?.value
                    ?.firstOrNull()
            return HttpUtil.getDocumentSize(rangeHeader)
        }

        internal fun isTransientChunkError(error: IOException): Boolean {
            val invalid = error as? HttpDataSource.InvalidResponseCodeException ?: return true
            return invalid.responseCode !in HTTP_CLIENT_ERROR_MIN until HTTP_SERVER_ERROR_MIN
        }
    }
}
