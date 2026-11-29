@file:Suppress("TooGenericExceptionCaught", "MagicNumber", "ReturnCount", "NestedBlockDepth")

package com.clibeats.data.download

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Losslessly remuxes fragmented YouTube DASH MP4/M4A containers (`ftyp` + `moov` + `sidx` +
 * repeated `moof`/`mdat` pairs) into standard non-fragmented progressive `.m4a` files (`stco`
 * chunk table) using Android's [MediaExtractor] and [MediaMuxer].
 *
 * Non-fragmented `.m4a` files are widely supported by Android `MediaStore`,
 * `MediaMetadataRetriever`, and external players (Harmonoid, VLC, Samsung Music) when reading
 * embedded `udta/meta/ilst` atoms and `covr` artwork.
 */
internal object Mp4FastStartRemuxer {
    private const val INITIAL_SAMPLE_BUFFER_BYTES = 256 * 1024
    private const val MAX_HEADER_SCAN_BYTES = 64 * 1024

    /**
     * Remuxes [file] in place if it is a fragmented MP4 (`ftyp` container with a top-level
     * `moof` atom). Returns `true` if remuxing succeeded and replaced [file], `false` if no remux
     * was needed or if remuxing failed (leaving [file] untouched).
     */
    fun remuxIfFragmented(file: File): Boolean {
        if (!file.isFile || file.length() < 16L) return false
        if (!isFragmentedMp4(file)) return false

        val parent = file.parentFile ?: return false
        val tempOut = File(parent, "${file.name}.remux.${System.nanoTime()}.tmp")
        return try {
            if (!remuxAudioTracks(file, tempOut)) return false
            if (!isProgressiveMp4(tempOut)) return false
            replaceAtomically(tempOut, file)
        } catch (_: Throwable) {
            false
        } finally {
            tempOut.delete()
        }
    }

    internal fun isFragmentedMp4(file: File): Boolean = hasTopLevelBox(file, "ftyp") && hasTopLevelBox(file, "moof")

    private fun isProgressiveMp4(file: File): Boolean =
        file.isFile &&
            file.length() > 32L &&
            hasTopLevelBox(file, "ftyp") &&
            hasTopLevelBox(file, "moov") &&
            !hasTopLevelBox(file, "moof")

    private fun hasTopLevelBox(
        file: File,
        targetType: String,
    ): Boolean =
        runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length()
                if (fileLen < 8L) return@use false
                val header = ByteArray(16)
                var pos = 0L
                var inspected = 0
                while (pos + 8L <= fileLen && inspected < MAX_HEADER_SCAN_BYTES) {
                    raf.seek(pos)
                    raf.readFully(header, 0, 8)
                    val rawSize = ByteBuffer.wrap(header, 0, 4).int.toLong() and 0xFFFFFFFFL
                    val type = String(header, 4, 4, Charsets.ISO_8859_1)
                    if (type == targetType) return@use true
                    val boxSize =
                        when {
                            rawSize == 0L -> fileLen - pos
                            rawSize == 1L && pos + 16L <= fileLen -> {
                                raf.readFully(header, 8, 8)
                                ByteBuffer.wrap(header, 8, 8).long
                            }
                            else -> rawSize
                        }
                    if (boxSize < 8L || pos + boxSize > fileLen) break
                    pos += boxSize
                    inspected++
                }
                false
            }
        }.getOrDefault(false)

    private fun remuxAudioTracks(
        source: File,
        dest: File,
    ): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        return try {
            extractor.setDataSource(source.absolutePath)
            val audioTrackIndex = findAudioTrack(extractor) ?: return false
            val format = extractor.getTrackFormat(audioTrackIndex)
            extractor.selectTrack(audioTrackIndex)

            val createdMuxer = MediaMuxer(dest.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = createdMuxer
            val dstTrack = createdMuxer.addTrack(format)
            createdMuxer.start()
            muxerStarted = true

            copySamples(extractor, createdMuxer, dstTrack, format)
            true
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = runCatching { extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) }.getOrNull()
            if (mime?.startsWith("audio/", ignoreCase = true) == true) return i
        }
        return null
    }

    private fun copySamples(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        dstTrack: Int,
        format: MediaFormat,
    ) {
        val maxInput =
            if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                maxOf(format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE), INITIAL_SAMPLE_BUFFER_BYTES)
            } else {
                INITIAL_SAMPLE_BUFFER_BYTES
            }
        var buffer = ByteBuffer.allocateDirect(maxInput)
        val info = android.media.MediaCodec.BufferInfo()
        var lastPts = Long.MIN_VALUE
        while (true) {
            buffer.clear()
            var sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize >= buffer.capacity()) {
                buffer = ByteBuffer.allocateDirect(maxOf(buffer.capacity() * 2, sampleSize + 1024))
                buffer.clear()
                sampleSize = extractor.readSampleData(buffer, 0)
            }
            if (sampleSize < 0) break
            val rawPts = extractor.sampleTime.coerceAtLeast(0L)
            val pts = if (rawPts <= lastPts) lastPts + 1L else rawPts
            lastPts = pts
            info.set(0, sampleSize, pts, extractor.sampleFlags)
            buffer.position(0)
            buffer.limit(sampleSize)
            muxer.writeSampleData(dstTrack, buffer, info)
            extractor.advance()
        }
    }

    private fun replaceAtomically(
        tempOut: File,
        target: File,
    ): Boolean {
        if (tempOut.renameTo(target)) return true
        return runCatching {
            tempOut.copyTo(target, overwrite = true)
            true
        }.getOrDefault(false)
    }
}
