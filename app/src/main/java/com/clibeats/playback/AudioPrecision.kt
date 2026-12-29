@file:Suppress("MagicNumber")

package com.clibeats.playback

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes

internal const val PCM_SCALE = 32768.0

/** The FLAC marker and first metadata block precede the 34-byte STREAMINFO payload. */
internal fun flacDepth(header: ByteArray): Int? {
    if (header.size < 42 || header[4].toInt() and 127 != 0) return null
    val marker =
        header[0] == 0x66.toByte() && header[1] == 0x4c.toByte() &&
            header[2] == 0x61.toByte() && header[3] == 0x43.toByte()
    val length = header[5].toInt() == 0 && header[6].toInt() == 0 && header[7].toInt() == 34
    val bits = ((header[20].toInt() and 1) shl 4) or ((header[21].toInt() and 255) ushr 4)
    return (bits + 1).takeIf { marker && length && it in 4..32 }
}

internal data class PrecisionPolicy(
    val usb: Boolean = false,
    val effects: Boolean = false,
) {
    val useFloat get() = true
    val requestUsb get() = usb && !effects
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun Format.highResolution(): Boolean =
    when (sampleMimeType) {
        MimeTypes.AUDIO_FLAC, MimeTypes.AUDIO_ALAC -> (TrackFormatResolver.sourceDepth(this) ?: 24) > 16
        MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_WAV -> (TrackFormatResolver.sourceDepth(this) ?: 0) > 16
        else -> false
    }
