@file:Suppress("TooGenericExceptionCaught", "MagicNumber", "ReturnCount")

package com.clibeats.data.download

import java.io.File

data class AudioExportMetadata(
    val title: String,
    val artist: String,
    val album: String? = null,
    val albumArtist: String? = null,
    val lyrics: String? = null,
    val coverArt: ByteArray? = null,
    val coverMimeType: String? = null,
    val unsyncedLyrics: String? = null,
) {
    fun hasAnyTag(): Boolean =
        title.isNotBlank() ||
            artist.isNotBlank() ||
            !album.isNullOrBlank() ||
            !lyrics.isNullOrBlank() ||
            !unsyncedLyrics.isNullOrBlank() ||
            (coverArt != null && coverArt.isNotEmpty())

    companion object {
        private val FEATURE_SPLIT_REGEX =
            Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+|\s*[,;&×x]\s+""", RegexOption.IGNORE_CASE)

        /** Returns cleaned [album], falling back to cleaned [title] when [album] is empty or unknown. */
        fun normalizeAlbum(
            album: String?,
            title: String,
        ): String? = AudioTagWriter.cleanValue(album) ?: AudioTagWriter.cleanValue(title)

        /** Extracts the primary album artist credit cleanly for `aART` grouping. */
        fun primaryAlbumArtist(artist: String?): String? {
            val cleaned = AudioTagWriter.cleanValue(artist) ?: return null
            val primary = cleaned.split(FEATURE_SPLIT_REGEX, limit = 2).firstOrNull()?.trim()
            return primary?.takeIf { it.isNotEmpty() } ?: cleaned
        }
    }
}

/**
 * Compiles track metadata (title, artist, album, cover art, and lyrics) directly into exported
 * local audio files across MP4/M4A, WebM/WebA, OGG/Opus, FLAC, and MP3 without re-encoding audio.
 */
object AudioTagWriter {
    fun write(
        file: File,
        metadata: AudioExportMetadata,
    ): Boolean {
        if (!file.isFile || file.length() <= 0L || !metadata.hasAnyTag()) return false
        return runCatching {
            val bytes = file.readBytes()
            val updated = writeBytes(bytes, file.name, metadata) ?: return false
            file.writeBytes(updated)
            true
        }.getOrDefault(false)
    }

    fun writeBytes(
        bytes: ByteArray,
        fileNameHint: String,
        metadata: AudioExportMetadata,
    ): ByteArray? {
        if (bytes.size < MIN_HEADER_BYTES || !metadata.hasAnyTag()) return null
        return when {
            isMp4(bytes) -> Mp4TagWriter.write(bytes, metadata)
            isWebm(bytes) -> WebmTagWriter.write(bytes, metadata)
            isFlac(bytes) -> OggFlacId3TagWriter.writeFlac(bytes, metadata)
            isOgg(bytes) -> OggFlacId3TagWriter.writeOgg(bytes, metadata)
            isMp3(bytes, fileNameHint) -> OggFlacId3TagWriter.writeMp3(bytes, metadata)
            else -> null
        }
    }

    private fun isMp4(bytes: ByteArray): Boolean =
        bytes.size >= MP4_MIN_BYTES && String(bytes, MP4_FTYP_OFFSET, FOUR, Charsets.ISO_8859_1) == "ftyp"

    private fun isWebm(bytes: ByteArray): Boolean {
        return bytes[0] == EBML_0 &&
            bytes[1] == EBML_1 &&
            bytes[2] == EBML_2 &&
            bytes[3] == EBML_3
    }

    private fun isFlac(bytes: ByteArray): Boolean = String(bytes, 0, FOUR, Charsets.ISO_8859_1) == "fLaC"

    private fun isOgg(bytes: ByteArray): Boolean = String(bytes, 0, FOUR, Charsets.ISO_8859_1) == "OggS"

    private fun isMp3(
        bytes: ByteArray,
        fileNameHint: String,
    ): Boolean {
        if (String(bytes, 0, THREE, Charsets.ISO_8859_1) == "ID3") return true
        val b0 = bytes[0].toInt() and BYTE_MASK
        val b1 = bytes[1].toInt() and BYTE_MASK
        val hasSync = b0 == BYTE_MASK && (b1 and MP3_SYNC_MASK) == MP3_SYNC_MASK
        return hasSync && fileNameHint.endsWith(".mp3", ignoreCase = true)
    }

    internal fun cleanValue(value: String?): String? =
        value?.trim()?.takeIf {
            it.isNotEmpty() &&
                !it.equals("Unknown Artist", ignoreCase = true) &&
                !it.equals("Unknown Album", ignoreCase = true)
        }

    internal fun sniffImageMime(
        coverArt: ByteArray,
        hintMime: String?,
    ): String {
        val isPng =
            coverArt.size >= FOUR &&
                coverArt[0] == PNG_0 &&
                coverArt[1] == 'P'.code.toByte() &&
                coverArt[2] == 'N'.code.toByte() &&
                coverArt[3] == 'G'.code.toByte()
        if (isPng) return "image/png"
        val isJpeg = coverArt.size >= 2 && coverArt[0] == JPEG_0 && coverArt[1] == JPEG_1
        if (isJpeg) return "image/jpeg"
        if (isWebp(coverArt)) return "image/webp"
        return hintMime?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
    }

    internal fun isWebp(bytes: ByteArray): Boolean =
        bytes.size >= TWELVE &&
            String(bytes, 0, FOUR, Charsets.ISO_8859_1) == "RIFF" &&
            String(bytes, MP4_MIN_BYTES, FOUR, Charsets.ISO_8859_1) == "WEBP"

    private const val MIN_HEADER_BYTES = 4
    private const val MP4_MIN_BYTES = 8
    private const val MP4_FTYP_OFFSET = 4
    private const val THREE = 3
    private const val FOUR = 4
    private const val TWELVE = 12
    private const val BYTE_MASK = 0xFF
    private const val MP3_SYNC_MASK = 0xE0
    private const val EBML_0 = 0x1A.toByte()
    private const val EBML_1 = 0x45.toByte()
    private const val EBML_2 = 0xDF.toByte()
    private const val EBML_3 = 0xA3.toByte()
    private const val PNG_0 = 0x89.toByte()
    private const val JPEG_0 = 0xFF.toByte()
    private const val JPEG_1 = 0xD8.toByte()
}
