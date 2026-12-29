@file:Suppress("MagicNumber")

package com.clibeats.presentation.player

import com.clibeats.domain.model.PlaybackState

/** "YouTube Music", "Downloads" or "Local files": the first line above the cover. */
internal fun playingFromSource(state: PlaybackState): String? {
    val providerId = state.currentTrack?.providerId ?: return null
    return when {
        providerId == "local" -> "Local files"
        state.fromDownload -> "Downloads"
        else -> providerLabel(providerId)
    }
}

/**
 * A short pill under the artist: `LOSSLESS · FLAC` (16-bit), `HI-RES LOSSLESS · FLAC` (24-bit and up), else
 * e.g. `OPUS · 160K`.
 */
internal fun qualityPill(state: PlaybackState): String? {
    val codec = state.codec?.uppercase() ?: return null
    val lossless = codec in LOSSLESS_CODECS
    return when {
        lossless && (state.bitDepth ?: 0) >= HI_RES_BITS -> "HI-RES LOSSLESS · $codec"
        lossless -> "LOSSLESS · $codec"
        (state.bitrateKbps ?: 0) > 0 -> "$codec · ${state.bitrateKbps}K"
        else -> codec
    }
}

private const val HI_RES_BITS = 24

/** Everything known about the playing file, for the dialog behind the quality pill. */
internal fun fileInfoRows(
    state: PlaybackState,
    output: com.clibeats.playback.OutputDetails = com.clibeats.playback.OutputDetails(),
): List<Pair<String, String>> {
    val track = state.currentTrack ?: return emptyList()
    val totalSec = track.durationMs / 1000
    val path =
        if (track.providerId == "local") {
            (track.streamUrl ?: track.id).let { android.net.Uri.decode(it) }
        } else {
            null
        }
    return listOfNotNull(
        "Title" to track.title,
        track.artist.takeIf { it.isNotBlank() }?.let { "Artist" to it },
        track.album.takeIf { it.isNotBlank() }?.let { "Album" to it },
        track.durationMs.takeIf { it > 0 }?.let { "Duration" to "%d:%02d".format(totalSec / 60, totalSec % 60) },
        playingFromSource(state)?.let { "Source" to it },
        qualityPill(state)?.let { "Format" to it },
        state.bitrateKbps?.takeIf { it > 0 }?.let { "Bitrate" to "$it kbps" },
        state.sampleRateHz?.let { "Sample rate" to "%.1f kHz".format(java.util.Locale.US, it / 1000f) },
        state.bitDepth?.let { "Bit depth" to "$it-bit" },
        "App output" to output.app,
        usbInfo(output.usb),
        "Device output" to "Unknown",
        path?.let { "Path" to it },
    )
}

private fun usbInfo(status: String?) = status?.let { "USB mixer" to it }

private val LOSSLESS_CODECS = setOf("FLAC", "ALAC", "WAV", "PCM", "AIFF", "APE", "WV")

internal fun providerLabel(id: String): String =
    when (id) {
        "youtube_music" -> "YouTube Music"
        else -> id.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
