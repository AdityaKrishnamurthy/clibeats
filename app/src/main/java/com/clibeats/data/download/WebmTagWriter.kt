@file:Suppress(
    "ForbiddenImport",
    "MagicNumber",
    "ReturnCount",
    "NestedBlockDepth",
    "CyclomaticComplexMethod",
    "TooManyFunctions",
    "LargeClass",
)

package com.clibeats.data.download

import com.clibeats.data.lyrics.ByteSource
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

internal data class WebmTagData(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val lyrics: String? = null,
    val coverArt: ByteArray? = null,
)

/**
 * Pure-Kotlin EBML/Matroska/WebM tag & attachment writer and reader.
 * Appends `Tags` and `Attachments` at the end of `Segment` and updates `Segment`'s VINT size in-place
 * (preserving every existing `SeekHead`, `Info`, `Tracks`, `Cues`, and `Cluster` byte offset).
 */
internal object WebmTagWriter {
    private const val ID_EBML = 0x1A45DFA3
    private const val ID_SEGMENT = 0x18538067
    private const val ID_TAGS = 0x1254C367
    private const val ID_TAG = 0x7373
    private const val ID_SIMPLE_TAG = 0x67C8
    private const val ID_TAG_NAME = 0x45A3
    private const val ID_TAG_STRING = 0x4487
    private const val ID_ATTACHMENTS = 0x1941A469
    private const val ID_ATTACHED_FILE = 0x61A7
    private const val ID_FILE_NAME = 0x466E
    private const val ID_FILE_MIME = 0x4660
    private const val ID_FILE_DATA = 0x465C
    private const val ID_FILE_UID = 0x46AE

    fun write(
        bytes: ByteArray,
        meta: AudioExportMetadata,
    ): ByteArray? {
        val seg = findSegment(bytes) ?: return null
        val trailingStart = findTrailingMetadataStart(bytes, seg.dataStart, seg.dataEnd)
        val coreSegmentEnd = trailingStart ?: seg.dataEnd

        val appended = ByteArrayOutputStream()
        buildTagsElement(meta)?.let(appended::write)
        meta.coverArt?.takeIf { it.isNotEmpty() }?.let { cover ->
            val mime = AudioTagWriter.sniffImageMime(cover, meta.coverMimeType)
            appended.write(buildAttachmentsElement(cover, mime))
        }
        val extra = appended.toByteArray()
        if (extra.isEmpty() && trailingStart == null) return bytes

        val newPayloadSize = (coreSegmentEnd - seg.dataStart).toLong() + extra.size.toLong()
        val header =
            if (seg.sizeFieldLength == 8 || seg.isUnknownSize) {
                encodeVintSize8(if (seg.isUnknownSize) -1L else newPayloadSize)
            } else {
                // Only widen when non-8-byte; rare in practice, updates Segment size accurately.
                val fixed = encodeVintSize8(newPayloadSize)
                val out = ByteArrayOutputStream(bytes.size + extra.size + 8)
                out.write(bytes, 0, seg.sizeFieldStart)
                out.write(fixed)
                out.write(bytes, seg.dataStart, coreSegmentEnd - seg.dataStart)
                out.write(extra)
                return out.toByteArray()
            }

        val out = ByteArrayOutputStream(coreSegmentEnd + extra.size)
        out.write(bytes, 0, seg.sizeFieldStart)
        out.write(header)
        out.write(bytes, seg.dataStart, coreSegmentEnd - seg.dataStart)
        out.write(extra)
        return out.toByteArray()
    }

    fun readTags(source: ByteSource): WebmTagData? {
        val seg = findSegment(source) ?: return null
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var lyrics: String? = null
        var coverArt: ByteArray? = null

        var pos = seg.first
        var elements = 0
        while (pos < seg.second && elements++ < MAX_SEGMENT_ELEMENTS) {
            val el = readElementHeader(source, pos, seg.second) ?: break
            val isMeta = (el.id == ID_TAGS || el.id == ID_ATTACHMENTS) && el.size in 1L..MAX_META_BYTES
            if (isMeta) {
                val slice = source.read(el.dataStart, el.size.toInt())
                when (el.id) {
                    ID_TAGS -> {
                        val parsed = parseTagsElement(slice, 0, slice.size)
                        title = title ?: parsed["TITLE"]
                        artist = artist ?: parsed["ARTIST"] ?: parsed["ALBUM_ARTIST"]
                        album = album ?: parsed["ALBUM"]
                        lyrics = lyrics ?: parsed["LYRICS"] ?: parsed["UNSYNCEDLYRICS"]
                    }
                    ID_ATTACHMENTS -> coverArt = coverArt ?: parseFirstAttachment(slice, 0, slice.size)
                }
            }
            pos = el.dataEnd
        }
        val hasAny = listOfNotNull(title, artist, album, lyrics, coverArt?.takeIf { it.isNotEmpty() }).isNotEmpty()
        return if (hasAny) {
            WebmTagData(title, artist, album, lyrics, coverArt)
        } else {
            null
        }
    }

    fun readTags(bytes: ByteArray): WebmTagData? {
        val seg = findSegment(bytes) ?: return null
        return readTags(bytes, seg.dataStart, seg.dataEnd)
    }

    fun readTags(
        bytes: ByteArray,
        segStart: Int,
        segEnd: Int,
    ): WebmTagData? {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var lyrics: String? = null
        var coverArt: ByteArray? = null

        var pos = segStart
        while (pos < segEnd) {
            val el = readElement(bytes, pos, segEnd) ?: break
            when (el.id) {
                ID_TAGS -> {
                    val parsed = parseTagsElement(bytes, el.dataStart, el.dataEnd)
                    title = title ?: parsed["TITLE"]
                    artist = artist ?: parsed["ARTIST"] ?: parsed["ALBUM_ARTIST"]
                    album = album ?: parsed["ALBUM"]
                    lyrics = lyrics ?: parsed["LYRICS"] ?: parsed["UNSYNCEDLYRICS"]
                }
                ID_ATTACHMENTS -> coverArt = coverArt ?: parseFirstAttachment(bytes, el.dataStart, el.dataEnd)
            }
            pos = el.dataEnd
        }
        val hasAny = listOfNotNull(title, artist, album, lyrics, coverArt?.takeIf { it.isNotEmpty() }).isNotEmpty()
        return if (hasAny) {
            WebmTagData(title, artist, album, lyrics, coverArt)
        } else {
            null
        }
    }

    private fun parseTagsElement(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): Map<String, String> {
        val result = linkedMapOf<String, String>()
        forEachElement(bytes, start, end) { tagEl ->
            if (tagEl.id == ID_TAG) {
                forEachElement(bytes, tagEl.dataStart, tagEl.dataEnd) { simple ->
                    if (simple.id == ID_SIMPLE_TAG) {
                        var name: String? = null
                        var value: String? = null
                        forEachElement(bytes, simple.dataStart, simple.dataEnd) { child ->
                            when (child.id) {
                                ID_TAG_NAME -> name = String(bytes, child.dataStart, child.size, Charsets.UTF_8)
                                ID_TAG_STRING -> value = String(bytes, child.dataStart, child.size, Charsets.UTF_8)
                            }
                        }
                        if (!name.isNullOrBlank() && !value.isNullOrBlank()) {
                            result.putIfAbsent(name!!.trim().uppercase(), value!!)
                        }
                    }
                }
            }
        }
        return result
    }

    private fun parseFirstAttachment(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): ByteArray? {
        var data: ByteArray? = null
        forEachElement(bytes, start, end) { el ->
            if (el.id == ID_ATTACHED_FILE && data == null) {
                forEachElement(bytes, el.dataStart, el.dataEnd) { child ->
                    if (child.id == ID_FILE_DATA && child.size > 0) {
                        data = bytes.copyOfRange(child.dataStart, child.dataEnd)
                    }
                }
            }
        }
        return data
    }

    private fun buildTagsElement(meta: AudioExportMetadata): ByteArray? {
        val tags = linkedMapOf<String, String>()
        AudioTagWriter.cleanValue(meta.title)?.let { tags["TITLE"] = it }
        AudioTagWriter.cleanValue(meta.artist)?.let { tags["ARTIST"] = it }
        AudioTagWriter.cleanValue(meta.album)?.let { tags["ALBUM"] = it }
        AudioTagWriter.cleanValue(meta.albumArtist ?: meta.artist)?.let { tags["ALBUM_ARTIST"] = it }
        AudioTagWriter.cleanValue(meta.lyrics)?.let { tags["LYRICS"] = it }
        if (tags.isEmpty()) return null

        val tagContent = ByteArrayOutputStream()
        tags.forEach { (name, value) ->
            val simpleBody =
                element(ID_TAG_NAME, name.toByteArray(Charsets.UTF_8)) +
                    element(ID_TAG_STRING, value.toByteArray(Charsets.UTF_8))
            tagContent.write(element(ID_SIMPLE_TAG, simpleBody))
        }
        return element(ID_TAGS, element(ID_TAG, tagContent.toByteArray()))
    }

    private fun buildAttachmentsElement(
        cover: ByteArray,
        mimeType: String,
    ): ByteArray {
        val ext = if (mimeType == "image/png") "png" else "jpg"
        val uidBytes = ByteBuffer.allocate(8).putLong(1L).array()
        val body =
            element(ID_FILE_NAME, "cover.$ext".toByteArray(Charsets.UTF_8)) +
                element(ID_FILE_MIME, mimeType.toByteArray(Charsets.UTF_8)) +
                element(ID_FILE_DATA, cover) +
                element(ID_FILE_UID, uidBytes)
        return element(ID_ATTACHMENTS, element(ID_ATTACHED_FILE, body))
    }

    private data class SegmentHeader(
        val sizeFieldStart: Int,
        val sizeFieldLength: Int,
        val dataStart: Int,
        val dataEnd: Int,
        val isUnknownSize: Boolean,
    )

    private data class EbmlElement(
        val id: Int,
        val dataStart: Int,
        val size: Int,
        val dataEnd: Int,
    )

    private fun findSegment(bytes: ByteArray): SegmentHeader? {
        var pos = 0
        while (pos < bytes.size) {
            val id = readVintId(bytes, pos) ?: return null
            val sizeOffset = pos + id.second
            val sz = readVintSize(bytes, sizeOffset) ?: return null
            val dataStart = sizeOffset + sz.second
            if (id.first == ID_SEGMENT) {
                val unknown = sz.first < 0L
                val end = if (unknown) bytes.size else minOf(bytes.size.toLong(), dataStart + sz.first).toInt()
                return SegmentHeader(sizeOffset, sz.second, dataStart, end, unknown)
            }
            if (id.first != ID_EBML || sz.first < 0L) return null
            pos = dataStart + sz.first.toInt()
        }
        return null
    }

    private fun findTrailingMetadataStart(
        bytes: ByteArray,
        segStart: Int,
        segEnd: Int,
    ): Int? {
        var candidate: Int? = null
        var pos = segStart
        while (pos < segEnd) {
            val el = readElement(bytes, pos, segEnd) ?: break
            val isMeta = el.id == ID_TAGS || el.id == ID_ATTACHMENTS
            candidate = if (isMeta) candidate ?: pos else null
            pos = el.dataEnd
        }
        return candidate
    }

    private fun forEachElement(
        bytes: ByteArray,
        start: Int,
        end: Int,
        visit: (EbmlElement) -> Unit,
    ) {
        var pos = start
        while (pos < end) {
            val el = readElement(bytes, pos, end) ?: break
            visit(el)
            pos = el.dataEnd
        }
    }

    private fun readElement(
        bytes: ByteArray,
        pos: Int,
        limit: Int,
    ): EbmlElement? {
        val id = readVintId(bytes, pos) ?: return null
        val sz = readVintSize(bytes, pos + id.second) ?: return null
        val dataStart = pos + id.second + sz.second
        if (sz.first < 0L || dataStart + sz.first > limit) return null
        val size = sz.first.toInt()
        return EbmlElement(id.first, dataStart, size, dataStart + size)
    }

    private fun readVintId(
        bytes: ByteArray,
        pos: Int,
    ): Pair<Int, Int>? {
        if (pos >= bytes.size) return null
        val first = bytes[pos].toInt() and 0xFF
        val width = vintWidth(first)
        if (width <= 0 || width > 4 || pos + width > bytes.size) return null
        var value = 0
        for (i in 0 until width) value = (value shl 8) or (bytes[pos + i].toInt() and 0xFF)
        return value to width
    }

    private fun readVintSize(
        bytes: ByteArray,
        pos: Int,
    ): Pair<Long, Int>? {
        if (pos >= bytes.size) return null
        val first = bytes[pos].toInt() and 0xFF
        val width = vintWidth(first)
        if (width <= 0 || pos + width > bytes.size) return null
        val mask = (1 shl (8 - width)) - 1
        var value = (first and mask).toLong()
        var allOnes = value == mask.toLong()
        for (i in 1 until width) {
            val b = bytes[pos + i].toInt() and 0xFF
            if (b != 0xFF) allOnes = false
            value = (value shl 8) or b.toLong()
        }
        return (if (allOnes) -1L else value) to width
    }

    private fun vintWidth(firstByte: Int): Int =
        when {
            firstByte == 0 -> -1
            else -> Integer.numberOfLeadingZeros(firstByte) - 23
        }

    private fun element(
        id: Int,
        payload: ByteArray,
    ): ByteArray {
        val idBytes = encodeId(id)
        val sizeBytes = encodeVintSizeCompact(payload.size.toLong())
        val out = ByteArrayOutputStream(idBytes.size + sizeBytes.size + payload.size)
        out.write(idBytes)
        out.write(sizeBytes)
        out.write(payload)
        return out.toByteArray()
    }

    private fun encodeId(id: Int): ByteArray {
        val len =
            when {
                id <= 0xFF -> 1
                id <= 0xFFFF -> 2
                id <= 0xFFFFFF -> 3
                else -> 4
            }
        return ByteArray(len) { idx -> ((id shr ((len - 1 - idx) * 8)) and 0xFF).toByte() }
    }

    private fun encodeVintSizeCompact(value: Long): ByteArray {
        val len =
            when {
                value < 0x7FL -> 1
                value < 0x3FFFL -> 2
                value < 0x1FFFFFL -> 3
                value < 0xFFFFFFFL -> 4
                else -> 8
            }
        val marker = 1L shl (len * 7)
        val encoded = marker or value
        return ByteArray(len) { idx -> ((encoded shr ((len - 1 - idx) * 8)) and 0xFF).toByte() }
    }

    private fun findSegment(source: ByteSource): Pair<Long, Long>? {
        var pos = 0L
        var hops = 0
        while (pos < source.size && hops++ < 8) {
            val el = readElementHeader(source, pos, source.size, allowUnknown = true) ?: return null
            if (el.id == ID_SEGMENT) return el.dataStart to el.dataEnd
            if (el.id != ID_EBML || el.size < 0L) return null
            pos = el.dataEnd
        }
        return null
    }

    private data class SourceElement(
        val id: Int,
        val dataStart: Long,
        val size: Long,
        val dataEnd: Long,
    )

    private fun readElementHeader(
        source: ByteSource,
        pos: Long,
        limit: Long,
        allowUnknown: Boolean = false,
    ): SourceElement? {
        val raw = source.read(pos, 16)
        val id = readVintId(raw, 0) ?: return null
        val sz = readVintSize(raw, id.second) ?: return null
        val dataStart = pos + id.second + sz.second
        if (sz.first < 0L) {
            return if (allowUnknown) SourceElement(id.first, dataStart, -1L, limit) else null
        }
        val end = minOf(limit, dataStart + sz.first)
        if (end < dataStart) return null
        return SourceElement(id.first, dataStart, sz.first, end)
    }

    private const val MAX_SEGMENT_ELEMENTS = 50_000
    private const val MAX_META_BYTES = 16L * 1024 * 1024

    private fun encodeVintSize8(value: Long): ByteArray {
        val encoded = if (value < 0L) 0x01FFFFFFFFFFFFFFL else (0x0100000000000000L or value)
        return ByteBuffer.allocate(8).putLong(encoded).array()
    }
}
