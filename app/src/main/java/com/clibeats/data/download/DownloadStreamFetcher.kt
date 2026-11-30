// ForbiddenImport: data-layer self-imports are legitimate
@file:Suppress("ForbiddenImport", "TooGenericExceptionCaught")
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.clibeats.data.download

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import com.clibeats.data.cache.MediaCaches
import com.clibeats.domain.model.Track
import com.clibeats.playback.StreamResolver
import com.clibeats.playback.TrackUriResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Fetches audio bytes either from Media3's streaming cache or over parallel HTTP byte ranges
 * with chunk-level resume metadata stored alongside the `.part` file.
 */
@Singleton
class DownloadStreamFetcher
    @Inject
    constructor(
        private val okHttpClient: OkHttpClient,
        private val streamResolver: dagger.Lazy<StreamResolver>,
        private val mediaCaches: dagger.Lazy<MediaCaches>? = null,
    ) {
        /**
         * The stream to download: always the best one (Opus at the highest bitrate), even with Data saver on, so a
         * download is never stuck at the lower quality used for streaming.
         */
        suspend fun resolveStreamUrl(
            track: Track,
            forceRefresh: Boolean,
        ): String? {
            // The link the song already has is reused (no extra lookup) unless it's a Data saver stream.
            if (!forceRefresh) {
                track.streamUrl
                    ?.takeIf { it.isNotBlank() && !StreamResolver.isStreamExpired(it) && !isLowQualityStream(it) }
                    ?.let { return it }
            }
            val resolver = streamResolver.get()
            val best =
                runCatching { resolver.resolveForDownload(track.copy(streamUrl = null), forceRefresh = forceRefresh) }
                    .getOrNull()
                    ?.streamUrl
                    ?.takeIf { it.isNotBlank() }
            return best
                ?: runCatching { resolver.resolve(track, forceRefresh = forceRefresh).streamUrl }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
        }

        fun invalidateStream(track: Track) {
            streamResolver.get().invalidate(track.providerId, track.id)
        }

        @Suppress("ReturnCount")
        /**
         * Copies a song that was streamed in full from the song cache: no second download. Only when the cached
         * audio is high quality (a song streamed with Data saver on is downloaded again at the best quality).
         */
        suspend fun copyFromSongCache(
            track: Track,
            target: File,
            onPercent: (Int) -> Unit,
        ): DownloadFormat? {
            val caches = mediaCaches?.get() ?: return null
            val cache = caches.songCache
            val key = TrackUriResolver.placeholderUri(track).toString()
            val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
            if (length <= 0 || !cache.isCached(key, 0, length)) return null
            val kbps = caches.cachedBitrateKbps(key, track.durationMs)
            if (kbps != null && kbps < MIN_CACHED_KBPS) return null
            val progress = Progress(onPercent).apply { total = length }
            val source = CacheDataSource(cache, null)
            return try {
                source.open(DataSpec.Builder().setUri(key).setKey(key).build())
                streamCacheToFile(source, target, length, progress::add)
            } finally {
                runCatching { source.close() }
            }
        }

        suspend fun fetch(
            url: String,
            partFile: File,
            chunksFile: File,
            onPercent: (Int) -> Unit,
        ): DownloadFormat {
            val progress = Progress(onPercent)
            val checkpoint = readCheckpoint(chunksFile, partFile)
            return if (checkpoint != null) {
                resumeRanged(url, partFile, chunksFile, checkpoint, progress)
            } else {
                fetchFresh(url, partFile, chunksFile, progress)
            }
        }

        @Suppress("ReturnCount")
        private suspend fun fetchFresh(
            url: String,
            partFile: File,
            chunksFile: File,
            progress: Progress,
        ): DownloadFormat {
            val urlClen = expectedLengthFromUrl(url)
            val dest = DownloadRequest(url, partFile, chunksFile, progress)
            openRange(url, 0, CHUNK_BYTES - 1).use { response ->
                val body = requireBody(response)
                val format = DownloadFormat.from(response.header("Content-Type"), url)
                if (response.code != HTTP_PARTIAL) {
                    val expected = resolveFullResponseLength(body.contentLength(), urlClen)
                    return writeSingleChecked(body, partFile, format, expected, progress)
                }

                // Never treat a 206 slice without a numeric Content-Range total (e.g. `bytes 0-1048575/*`) as
                // the full file; fall back to an unranged full GET below.
                val total = totalFromContentRange(response)
                if (total <= 0L) return@use

                requireSizeMatch(total, urlClen, "Download size mismatch")
                downloadAllRanges(body.byteStream(), total, format, dest)
                return format
            }
            return fetchUnrangedFallback(url, partFile, urlClen, progress)
        }

        private suspend fun downloadAllRanges(
            firstStream: InputStream,
            total: Long,
            format: DownloadFormat,
            req: DownloadRequest,
        ) {
            req.progress.total = total
            val chunkLock = Any()
            req.chunksFile.writeText("v1:$total:${format.extension}:${format.mimeType}\n")
            RandomAccessFile(req.partFile, "rw").use { raf ->
                raf.setLength(total)
                val target = RangeTarget(req.url, raf.channel, req.chunksFile, chunkLock, req.progress)
                val firstLen = minOf(CHUNK_BYTES, total)
                writeRange(firstStream, 0, firstLen, target)
                appendCompletedChunk(req.chunksFile, 0L, chunkLock)
                fetchMissingRanges(target, buildRanges(firstLen, total, CHUNK_BYTES))
            }
            requireSizeMatch(req.partFile.length(), total, "Download incomplete")
        }

        private suspend fun fetchUnrangedFallback(
            url: String,
            partFile: File,
            urlClen: Long,
            progress: Progress,
        ): DownloadFormat {
            openFull(url).use { response ->
                val body = requireBody(response)
                val format = DownloadFormat.from(response.header("Content-Type"), url)
                val expected = resolveExpectedBytes(response, body.contentLength(), urlClen)
                return writeSingleChecked(body, partFile, format, expected, progress)
            }
        }

        private suspend fun writeSingleChecked(
            body: okhttp3.ResponseBody,
            partFile: File,
            format: DownloadFormat,
            expectedBytes: Long,
            progress: Progress,
        ): DownloadFormat {
            progress.total = expectedBytes
            val written = writeBody(body.byteStream(), partFile, progress)
            requireCompleteDownload(written, expectedBytes)
            return format
        }

        private suspend fun resumeRanged(
            url: String,
            partFile: File,
            chunksFile: File,
            checkpoint: RangeCheckpoint,
            progress: Progress,
        ): DownloadFormat {
            val total = checkpoint.totalBytes
            val urlClen = expectedLengthFromUrl(url)
            if (urlClen > 0L) requireSizeMatch(total, urlClen, "Checkpoint size mismatch")
            progress.total = total
            val allRanges = buildRanges(0L, total, CHUNK_BYTES)
            val alreadyDone =
                allRanges
                    .filter { (from, _) -> from in checkpoint.completedOffsets }
                    .sumOf { (from, to) -> to - from + 1 }
            if (alreadyDone > 0) progress.add(alreadyDone)

            val missing = allRanges.filter { (from, _) -> from !in checkpoint.completedOffsets }
            val chunkLock = Any()
            RandomAccessFile(partFile, "rw").use { raf ->
                raf.setLength(total)
                val target = RangeTarget(url, raf.channel, chunksFile, chunkLock, progress)
                fetchMissingRanges(target, missing)
            }
            requireSizeMatch(partFile.length(), total, "Download incomplete")
            return checkpoint.format
        }

        private suspend fun fetchMissingRanges(
            target: RangeTarget,
            ranges: List<Pair<Long, Long>>,
        ) {
            if (ranges.isEmpty()) return
            val next = AtomicInteger(0)
            coroutineScope {
                repeat(minOf(PARALLEL_CHUNKS, ranges.size)) {
                    launch(Dispatchers.IO) {
                        while (true) {
                            val (from, to) = ranges.getOrNull(next.getAndIncrement()) ?: break
                            downloadRange(target, from, to)
                            appendCompletedChunk(target.chunksFile, from, target.chunkLock)
                        }
                    }
                }
            }
        }

        private fun readCheckpoint(
            chunksFile: File,
            partFile: File,
        ): RangeCheckpoint? = parseRangeCheckpoint(chunksFile, partFile)

        @Suppress("NestedBlockDepth")
        private suspend fun downloadRange(
            target: RangeTarget,
            from: Long,
            to: Long,
        ) {
            var attempt = 0
            while (true) {
                coroutineContext.ensureActive()
                val counted = AtomicLong(0)
                try {
                    openRange(target.url, from, to).use { response ->
                        val body = response.body
                        if (response.code != HTTP_PARTIAL || body == null) throw IOException("HTTP ${response.code}")
                        writeRange(body.byteStream(), from, to - from + 1, target, counted)
                    }
                    return
                } catch (e: IOException) {
                    target.progress.add(-counted.get())
                    if (++attempt >= RANGE_ATTEMPTS) throw e
                }
            }
        }

        private fun openFull(url: String): Response {
            val request = Request.Builder().url(url).build()
            return okHttpClient.newCall(request).execute()
        }

        private fun openRange(
            url: String,
            from: Long,
            to: Long,
        ): Response {
            val request = Request.Builder().url(url).header("Range", "bytes=$from-$to").build()
            return okHttpClient.newCall(request).execute()
        }

        companion object {
            private const val HTTP_PARTIAL = 206
            private const val CHUNK_BYTES = 1L * 1024 * 1024
            private const val PARALLEL_CHUNKS = 4
            private const val RANGE_ATTEMPTS = 3
        }
    }

private const val BUFFER_SIZE = 64 * 1024
private const val PERCENT = 100
private const val CHECKPOINT_HEADER_PARTS = 4
private const val HEADER_EXT_INDEX = 2
private const val HEADER_MIME_INDEX = 3
private const val HTTP_PARTIAL_CODE = 206
private val CLEN_PARAM = Regex("""[?&]clen=(\d+)""")

private data class DownloadRequest(
    val url: String,
    val partFile: File,
    val chunksFile: File,
    val progress: Progress,
)

private class RangeTarget(
    val url: String,
    val channel: FileChannel,
    val chunksFile: File,
    val chunkLock: Any,
    val progress: Progress,
)

private class Progress(
    private val onPercent: (Int) -> Unit,
) {
    @Volatile var total: Long = -1L
    private val received = AtomicLong(0)
    private val lastPercent = AtomicInteger(-1)

    fun add(bytes: Long) {
        val now = received.addAndGet(bytes)
        val size = total
        if (size <= 0) return
        val percent = ((now * PERCENT) / size).toInt().coerceIn(0, PERCENT)
        val previous = lastPercent.get()
        if (percent > previous && lastPercent.compareAndSet(previous, percent)) {
            onPercent(percent)
        }
    }
}

private data class RangeCheckpoint(
    val totalBytes: Long,
    val format: DownloadFormat,
    val completedOffsets: Set<Long>,
)

private suspend fun writeRange(
    input: InputStream,
    offset: Long,
    length: Long,
    target: RangeTarget,
    counted: AtomicLong = AtomicLong(0),
) {
    val buffer = ByteArray(BUFFER_SIZE)
    var written = 0L
    input.use { stream ->
        while (written < length) {
            coroutineContext.ensureActive()
            val want = minOf(buffer.size.toLong(), length - written).toInt()
            val read = stream.read(buffer, 0, want)
            if (read == -1) break
            val chunk = ByteBuffer.wrap(buffer, 0, read)
            var position = offset + written
            while (chunk.hasRemaining()) position += target.channel.write(chunk, position)
            written += read
            counted.addAndGet(read.toLong())
            target.progress.add(read.toLong())
        }
    }
    if (written != length) throw IOException("Download incomplete ($written/$length bytes)")
}

@Suppress("NestedBlockDepth")
private suspend fun writeBody(
    input: InputStream,
    target: File,
    progress: Progress,
): Long {
    val buffer = ByteArray(BUFFER_SIZE)
    var total = 0L
    input.use { stream ->
        FileOutputStream(target).use { out ->
            while (true) {
                coroutineContext.ensureActive()
                val read = stream.read(buffer)
                if (read == -1) break
                out.write(buffer, 0, read)
                total += read
                progress.add(read.toLong())
            }
        }
    }
    return total
}

private fun resolveFullResponseLength(
    contentLength: Long,
    urlClen: Long,
): Long {
    if (contentLength >= 0L && urlClen > 0L) requireSizeMatch(contentLength, urlClen, "Download size mismatch")
    return contentLength.takeIf { it >= 0L } ?: urlClen
}

private fun appendCompletedChunk(
    chunksFile: File,
    offset: Long,
    lock: Any,
) {
    synchronized(lock) { chunksFile.appendText("$offset\n") }
}

private fun parseRangeCheckpoint(
    chunksFile: File,
    partFile: File,
): RangeCheckpoint? {
    if (!chunksFile.isFile || !partFile.isFile) return null
    val lines = chunksFile.readLines().filter { it.isNotBlank() }
    val parts =
        lines
            .firstOrNull()
            ?.split(":")
            ?.takeIf { it.size == CHECKPOINT_HEADER_PARTS && it[0] == "v1" }
    val total = parts?.get(1)?.toLongOrNull()?.takeIf { it > 0L && partFile.length() == it }
    return if (parts != null && total != null) {
        val completed = lines.drop(1).mapNotNull { it.toLongOrNull() }.toSet()
        RangeCheckpoint(
            total,
            DownloadFormat(parts[HEADER_EXT_INDEX], parts[HEADER_MIME_INDEX]),
            completed,
        )
    } else {
        null
    }
}

private fun expectedLengthFromUrl(url: String): Long {
    val match = CLEN_PARAM.find(url)?.groupValues?.get(1)?.toLongOrNull()
    return match?.takeIf { it > 0L } ?: -1L
}

private fun totalFromContentRange(response: Response): Long =
    response.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L

private fun buildRanges(
    start: Long,
    total: Long,
    chunkBytes: Long,
): List<Pair<Long, Long>> =
    (start until total step chunkBytes).map { from ->
        from to minOf(from + chunkBytes, total) - 1
    }

private fun requireBody(response: Response): okhttp3.ResponseBody {
    val body = response.body
    if (!response.isSuccessful || body == null) throw IOException("HTTP ${response.code}")
    return body
}

private fun resolveExpectedBytes(
    response: Response,
    contentLen: Long,
    urlClen: Long,
): Long {
    if (response.code == HTTP_PARTIAL_CODE) {
        val total = totalFromContentRange(response).takeIf { it > 0L } ?: urlClen
        if (total <= 0L) throw IOException("Partial response without total length")
        return total
    }
    if (contentLen >= 0L && urlClen > 0L) requireSizeMatch(contentLen, urlClen, "Download size mismatch")
    return contentLen.takeIf { it >= 0L } ?: urlClen
}

@Suppress("NestedBlockDepth", "ReturnCount")
private suspend fun streamCacheToFile(
    source: CacheDataSource,
    target: File,
    length: Long,
    onBytesRead: (Long) -> Unit,
): DownloadFormat? {
    val head = ByteArray(HEAD_SNIFF_BYTES)
    var headSize = 0
    val buffer = ByteArray(CACHE_COPY_BUFFER_BYTES)
    var written = 0L
    FileOutputStream(target).use { out ->
        while (true) {
            coroutineContext.ensureActive()
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            if (headSize < HEAD_SNIFF_BYTES) {
                val n = minOf(read, HEAD_SNIFF_BYTES - headSize)
                System.arraycopy(buffer, 0, head, headSize, n)
                headSize += n
            }
            out.write(buffer, 0, read)
            written += read
            onBytesRead(read.toLong())
        }
    }
    if (written != length) {
        target.delete()
        return null
    }
    return DownloadFormat.sniff(head, headSize)
}

private const val CACHE_COPY_BUFFER_BYTES = 64 * 1024

/** YouTube's low-bitrate audio formats (what Data saver picks): a download never keeps one of these. */
private val LOW_QUALITY_ITAGS = setOf("249", "250", "139", "599", "600")

internal fun isLowQualityStream(url: String): Boolean {
    val itag = Regex("[?&]itag=([0-9]+)").find(url)?.groupValues?.get(1) ?: return false
    return itag in LOW_QUALITY_ITAGS
}

/** Below this a cached song was streamed with Data saver on; a download fetches the best stream instead. */
private const val MIN_CACHED_KBPS = 100

private const val HEAD_SNIFF_BYTES = 12

private fun requireSizeMatch(
    actual: Long,
    expected: Long,
    reason: String,
) {
    if (expected > 0L && actual != expected) throw IOException("$reason ($actual/$expected bytes)")
}

private fun requireCompleteDownload(
    written: Long,
    expectedBytes: Long,
) {
    if (written <= 0L) throw IOException("Download empty (0 bytes)")
    if (expectedBytes >= 0L && written != expectedBytes) {
        throw IOException("Download incomplete ($written/$expectedBytes bytes)")
    }
}

data class DownloadFormat(
    val extension: String,
    val mimeType: String,
) {
    companion object {
        private val MIME_FORMATS =
            mapOf(
                "audio/mp4" to DownloadFormat("m4a", "audio/mp4"),
                "audio/m4a" to DownloadFormat("m4a", "audio/mp4"),
                "audio/x-m4a" to DownloadFormat("m4a", "audio/mp4"),
                "audio/aac" to DownloadFormat("m4a", "audio/mp4"),
                "audio/webm" to DownloadFormat("webm", "audio/webm"),
                "audio/ogg" to DownloadFormat("ogg", "audio/ogg"),
                "application/ogg" to DownloadFormat("ogg", "audio/ogg"),
                "audio/opus" to DownloadFormat("opus", "audio/opus"),
                "audio/mpeg" to DownloadFormat("mp3", "audio/mpeg"),
                "audio/mp3" to DownloadFormat("mp3", "audio/mpeg"),
                "audio/flac" to DownloadFormat("flac", "audio/flac"),
                "audio/x-flac" to DownloadFormat("flac", "audio/flac"),
                "audio/wav" to DownloadFormat("wav", "audio/wav"),
                "audio/x-wav" to DownloadFormat("wav", "audio/wav"),
                "audio/wave" to DownloadFormat("wav", "audio/wav"),
            )

        private val EXTENSION_FORMATS =
            MIME_FORMATS.values.associateBy { it.extension } +
                mapOf("mp4" to DownloadFormat("m4a", "audio/mp4"))

        private val DEFAULT = DownloadFormat("m4a", "audio/mp4")

        @Suppress("MagicNumber")
        fun sniff(
            head: ByteArray,
            size: Int,
        ): DownloadFormat {
            fun at(
                offset: Int,
                vararg bytes: Int,
            ) = size >= offset + bytes.size && bytes.indices.all { head[offset + it] == bytes[it].toByte() }
            return when {
                at(0, 0x1A, 0x45, 0xDF, 0xA3) -> MIME_FORMATS.getValue("audio/webm")
                at(4, 'f'.code, 't'.code, 'y'.code, 'p'.code) -> DEFAULT
                at(0, 'O'.code, 'g'.code, 'g'.code, 'S'.code) -> MIME_FORMATS.getValue("audio/ogg")
                at(0, 'f'.code, 'L'.code, 'a'.code, 'C'.code) -> MIME_FORMATS.getValue("audio/flac")
                at(0, 'I'.code, 'D'.code, '3'.code) || at(0, 0xFF, 0xFB) -> MIME_FORMATS.getValue("audio/mpeg")
                else -> DEFAULT
            }
        }

        fun from(
            contentType: String?,
            url: String,
        ): DownloadFormat {
            val mime = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            MIME_FORMATS[mime]?.let { return it }
            val extension = url.substringBefore('?').substringAfterLast('.', "").lowercase()
            return EXTENSION_FORMATS[extension] ?: DEFAULT
        }
    }
}
