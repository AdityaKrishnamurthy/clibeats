@file:Suppress("MagicNumber", "TooGenericExceptionCaught")

package com.clibeats.data.download

import com.clibeats.util.DiagnosticLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal object OpusExport {
    private val webm = DownloadFormat("webm", "audio/webm")
    private val opus = DownloadFormat("opus", "audio/ogg")

    fun sourceFormat(file: File): DownloadFormat? =
        runCatching {
            val head = ByteArray(minOf(file.length(), 27 + 255 + 8L).toInt())
            DataInputStream(file.inputStream()).use { it.readFully(head) }
            sourceFormat(head)
        }.getOrNull()

    @Suppress("ThrowsCount")
    suspend fun redownload(
        item: ExportableDownload,
        stagingDir: File,
        fetcher: DownloadStreamFetcher,
        store: DownloadStore,
    ): ExportableDownload? =
        try {
            val staged = File.createTempFile("${store.hashFor(item.songId)}-opus-", ".part", stagingDir)
            val chunks = File(stagingDir, "${staged.nameWithoutExtension}.chunks")
            try {
                val url =
                    fetcher.resolveStreamUrl(item.toTrack(), forceRefresh = true)
                        ?: throw IOException("No stream URL available")
                fetcher.fetch(url, staged, chunks) {}
                val format =
                    sourceFormat(staged)?.takeIf { toOgg(staged.readBytes()) != null }
                        ?: throw IOException("The replacement stream does not contain readable Opus")
                coroutineContext.ensureActive()
                withContext(NonCancellable) { store.replaceForExport(item, staged, format) }
            } finally {
                staged.delete()
                chunks.delete()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DiagnosticLogger.logError("TrackDownloadManager", "OPUS_REDOWNLOAD_FAILED", "${item.songId}: ${e.message}")
            null
        }

    fun toOgg(bytes: ByteArray): ByteArray? =
        when (sourceFormat(bytes)) {
            webm -> WebmOpusRemuxer.remux(bytes)
            opus -> bytes
            else -> null
        }

    private fun sourceFormat(bytes: ByteArray): DownloadFormat? =
        when {
            DownloadFormat.sniff(bytes, bytes.size).extension == "webm" -> webm
            isOggOpus(bytes) -> opus
            else -> null
        }

    private fun isOggOpus(bytes: ByteArray): Boolean {
        if (bytes.size < 28 || String(bytes, 0, 4, Charsets.US_ASCII) != "OggS") return false
        val segments = bytes[26].toInt() and 0xFF
        val payloadStart = 27 + segments
        return segments > 0 && bytes.size >= payloadStart + 8 &&
            (bytes[27].toInt() and 0xFF) >= 19 &&
            String(bytes, payloadStart, 8, Charsets.US_ASCII) == "OpusHead"
    }
}
