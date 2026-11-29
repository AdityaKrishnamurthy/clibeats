@file:Suppress("MagicNumber", "ReturnCount")

package com.clibeats.data.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

private const val REMUX_BUFFER_BYTES = 256 * 1024

object Mp4FastStartRemuxer {
    /**
     * Losslessly remuxes a fragmented YouTube DASH MP4 into a standard single-mdat
     * MP4 container with moov at EOF so downstream MP4 tag writers (ilst) and external
     * players (Harmonoid, MediaStore, MediaMetadataRetriever) parse it cleanly.
     */
    fun remuxToStandardM4a(
        input: File,
        output: File,
    ): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(input.absolutePath)
            val audioTrackIndex = findAudioTrack(extractor) ?: return false
            extractor.selectTrack(audioTrackIndex)
            val format = extractor.getTrackFormat(audioTrackIndex)

            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val dstTrack = muxer.addTrack(format)
            muxer.start()

            val buffer = ByteBuffer.allocate(REMUX_BUFFER_BYTES)
            val info = MediaCodec.BufferInfo()

            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                info.flags = mapSampleFlags(extractor.sampleFlags)
                muxer.writeSampleData(dstTrack, buffer, info)
                extractor.advance()
            }
            true
        } catch (_: Exception) {
            output.delete()
            false
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun mapSampleFlags(extractorFlags: Int): Int {
        var flags = 0
        if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        return flags
    }

    /**
     * Remuxes [file] in place only when it is an MP4 container; a no-op for anything else.
     * Safe to call on already-standard files (the remux is lossless and tags are written after).
     */
    fun remuxIfFragmented(file: File) {
        if (!file.isFile || file.length() <= 0L) return
        val head = runCatching { file.readBytes().copyOf(12) }.getOrNull() ?: return
        if (head.size < 8 || String(head, 4, 4, Charsets.ISO_8859_1) != "ftyp") return
        val temp = File(file.parentFile, "remux_${System.nanoTime()}_${file.name}")
        if (remuxToStandardM4a(file, temp)) {
            runCatching { temp.copyTo(file, overwrite = true) }
        }
        temp.delete()
    }

    /** True when [file] is an MP4 containing a `moof` box (fragmented DASH). */
    fun isFragmentedMp4(file: File): Boolean {
        if (!file.isFile) return false
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return false
        var at = 0
        val end = bytes.size
        while (at + 8 <= end) {
            val size = (ByteBuffer.wrap(bytes, at, 4).int.toLong() and 0xFFFFFFFFL)
            val boxType = String(bytes, at + 4, 4, Charsets.ISO_8859_1)
            if (boxType == "moof") return true
            val actualSize = if (size == 0L) (end - at).toLong() else size
            if (actualSize < 8L) break
            at += actualSize.toInt()
        }
        return false
    }
}
