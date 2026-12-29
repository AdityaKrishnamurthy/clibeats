package com.clibeats.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.clibeats.domain.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves and caches codec, bitrate, sample rate, and PCM bit-depth metadata for active tracks.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class TrackFormatResolver(
    private val context: Context,
    private val streamResolver: StreamResolver,
    private val scope: CoroutineScope,
    private val onBitrateResolved: () -> Unit,
) {
    private val localBitrateKbps = ConcurrentHashMap<String, Int>()

    fun inspectBitrate(
        track: Track?,
        format: Format?,
        durationMs: Long,
        mediaUri: Uri?,
    ): Int? {
        if (track == null || format == null) return null
        val fileUri = mediaUri?.takeIf { it.scheme == "file" || it.scheme == "content" }
        val isYouTubeStream = track.providerId == "youtube_music" && fileUri == null
        return if (isYouTubeStream) {
            streamResolver.knownBitrateKbps(track, durationMs)
                ?: format.averageBitrate.takeIf { it > 0 }?.div(BITS_PER_KBIT)
        } else {
            val formatBitrate =
                listOf(format.averageBitrate, format.bitrate).firstOrNull { it > 0 }?.div(BITS_PER_KBIT)
            if (formatBitrate == null && fileUri != null) estimateLocalBitrate(fileUri, durationMs)
            formatBitrate ?: fileUri?.let { localBitrateKbps[it.toString()]?.takeIf { kbps -> kbps > 0 } }
        }
    }

    private fun estimateLocalBitrate(
        uri: Uri,
        durationMs: Long,
    ) {
        val key = uri.toString()
        if (durationMs <= 0 || localBitrateKbps.putIfAbsent(key, 0) != null) return
        scope.launch {
            val bytes =
                withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver
                            .openAssetFileDescriptor(uri, "r")
                            ?.use { it.length }
                    }.getOrNull()
                } ?: return@launch
            if (bytes > 0) {
                localBitrateKbps[key] = (bytes * BITS_PER_BYTE / durationMs).toInt()
                withContext(Dispatchers.Main) { onBitrateResolved() }
            }
        }
    }

    companion object {
        private const val BIT_DEPTH_8 = 8
        private const val BIT_DEPTH_16 = 16
        private const val BIT_DEPTH_24 = 24
        private const val BIT_DEPTH_32 = 32
        private const val BITS_PER_BYTE = 8L
        private const val BITS_PER_KBIT = 1000

        fun codecLabel(mime: String): String =
            when (mime) {
                MimeTypes.AUDIO_FLAC -> "FLAC"
                MimeTypes.AUDIO_MPEG -> "MP3"
                MimeTypes.AUDIO_OPUS -> "OPUS"
                MimeTypes.AUDIO_AAC -> "AAC"
                MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_WAV -> "WAV"
                MimeTypes.AUDIO_VORBIS -> "VORBIS"
                MimeTypes.AUDIO_ALAC -> "ALAC"
                else -> mime.substringAfter('/').uppercase()
            }

        fun sourceDepth(format: Format): Int? {
            val header = format.initializationData.firstOrNull()
            return if (format.sampleMimeType == MimeTypes.AUDIO_FLAC && header != null) {
                flacDepth(header) ?: bitDepthOf(format.pcmEncoding)
            } else {
                bitDepthOf(format.pcmEncoding)
            }
        }

        fun bitDepthOf(pcmEncoding: Int): Int? =
            when (pcmEncoding) {
                C.ENCODING_PCM_16BIT -> BIT_DEPTH_16
                C.ENCODING_PCM_24BIT -> BIT_DEPTH_24
                C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> BIT_DEPTH_32
                C.ENCODING_PCM_8BIT -> BIT_DEPTH_8
                else -> null
            }
    }
}
