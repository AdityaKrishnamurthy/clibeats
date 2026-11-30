@file:Suppress(
    "MagicNumber",
    "ReturnCount",
    "NestedBlockDepth",
    "CyclomaticComplexMethod",
    "TooManyFunctions",
    "LargeClass",
)

package com.clibeats.data.download

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * Pure-Kotlin writer for FLAC Vorbis comments/pictures, Ogg Opus/Vorbis comment packets (with exact
 * RFC 3533 CRC-32 recalculation), and MP3 ID3v2.3 tags.
 */
internal object OggFlacId3TagWriter {
    // ── FLAC ──

    fun writeFlac(
        bytes: ByteArray,
        meta: AudioExportMetadata,
    ): ByteArray? {
        if (bytes.size < 4) return null
        val blocks = mutableListOf<Pair<Int, ByteArray>>()
        var at = 4
        var lastSeen = false
        while (!lastSeen && at + 4 <= bytes.size) {
            val hdr = bytes[at].toInt() and 0xFF
            lastSeen = (hdr and 0x80) != 0
            val type = hdr and 0x7F
            val len =
                ((bytes[at + 1].toInt() and 0xFF) shl 16) or
                    ((bytes[at + 2].toInt() and 0xFF) shl 8) or
                    (bytes[at + 3].toInt() and 0xFF)
            if (at + 4 + len > bytes.size) return null
            blocks += type to bytes.copyOfRange(at + 4, at + 4 + len)
            at += 4 + len
        }

        val existingComments =
            blocks.firstOrNull { it.first == FLAC_VORBIS_COMMENT }?.second?.let(::parseVorbisCommentPairs)
        val merged = mergeVorbisComments(existingComments, meta, includePictureBase64 = false)
        val commentBlock = buildVorbisCommentBlock(merged.first, merged.second)

        val kept =
            blocks.filterNot { (type, _) ->
                type == FLAC_VORBIS_COMMENT || (meta.coverArt != null && type == FLAC_PICTURE)
            }.toMutableList()
        val insertAt = if (kept.isNotEmpty() && kept.first().first == 0) 1 else 0
        kept.add(insertAt, FLAC_VORBIS_COMMENT to commentBlock)
        meta.coverArt?.takeIf { it.isNotEmpty() }?.let { cover ->
            val mime = AudioTagWriter.sniffImageMime(cover, meta.coverMimeType)
            kept.add(insertAt + 1, FLAC_PICTURE to buildFlacPictureBlock(cover, mime))
        }

        val out = ByteArrayOutputStream(bytes.size + commentBlock.size + (meta.coverArt?.size ?: 0))
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
        kept.forEachIndexed { idx, (type, payload) ->
            val isLast = idx == kept.lastIndex
            val headByte = if (isLast) (type or 0x80) else type
            out.write(headByte)
            out.write((payload.size ushr 16) and 0xFF)
            out.write((payload.size ushr 8) and 0xFF)
            out.write(payload.size and 0xFF)
            out.write(payload)
        }
        out.write(bytes, at, bytes.size - at)
        return out.toByteArray()
    }

    // ── OGG (Opus / Vorbis) ──

    private data class OggPage(
        val flags: Int,
        val granule: Long,
        val serial: Int,
        val sequence: Int,
        val payload: ByteArray,
        val segmentLengths: List<Int>,
    )

    fun writeOgg(
        bytes: ByteArray,
        meta: AudioExportMetadata,
    ): ByteArray? {
        val pages = parseOggPages(bytes) ?: return null
        if (pages.size < 2) return null

        val packet2 = ByteArrayOutputStream()
        val commentEndIdx = (1 until pages.size).firstOrNull { i -> pages[i].segmentLengths.any { it < 255 } }
        commentEndIdx ?: return null
        for (i in 1 until commentEndIdx) {
            packet2.write(pages[i].payload)
        }
        val lastCommentPage = pages[commentEndIdx]
        val lastCommentSegment = lastCommentPage.segmentLengths.indexOfFirst { it < 255 }
        val commentSegments = lastCommentPage.segmentLengths.take(lastCommentSegment + 1)
        val commentBytes = commentSegments.sum()
        packet2.write(lastCommentPage.payload, 0, commentBytes)
        val rawPacket = packet2.toByteArray()
        val isOpus = pages[0].payload.toString(Charsets.ISO_8859_1).startsWith("OpusHead")
        val prefix =
            when {
                isOpus && rawPacket.size >= 8 && String(rawPacket, 0, 8, Charsets.ISO_8859_1) == "OpusTags" ->
                    rawPacket.copyOfRange(0, 8)
                !isOpus && rawPacket.size >= 7 && rawPacket[0].toInt() == 3 &&
                    String(rawPacket, 1, 6, Charsets.ISO_8859_1) == "vorbis" ->
                    rawPacket.copyOfRange(0, 7)
                else -> return null
            }

        val existing = parseVorbisCommentPairs(rawPacket.copyOfRange(prefix.size, rawPacket.size))
        val (vendor, comments) = mergeVorbisComments(existing, meta, includePictureBase64 = true)
        val commentBlock = buildVorbisCommentBlock(if (isOpus) "CLIBeats" else vendor, comments)
        val rebuiltPacket = if (isOpus) prefix + commentBlock else prefix + commentBlock + 1.toByte()

        val serial = pages[1].serial
        val replacementPages = encodePacketToOggPages(rebuiltPacket, serial, startSequence = 1)
        val out = ByteArrayOutputStream(bytes.size + rebuiltPacket.size)
        val firstPage = pages[0]
        out.write(bytes, 0, 27 + firstPage.segmentLengths.size + firstPage.payload.size)
        replacementPages.forEach { out.write(encodeOggPage(it)) }

        var seq = 1 + replacementPages.size
        val remainingSegments = lastCommentPage.segmentLengths.drop(lastCommentSegment + 1)
        if (remainingSegments.isNotEmpty()) {
            val remainingPage =
                lastCommentPage.copy(
                    flags = lastCommentPage.flags and 0xFE,
                    sequence = seq++,
                    payload = lastCommentPage.payload.copyOfRange(commentBytes, lastCommentPage.payload.size),
                    segmentLengths = remainingSegments,
                )
            out.write(encodeOggPage(remainingPage))
        }
        for (i in (commentEndIdx + 1) until pages.size) {
            out.write(encodeOggPage(pages[i].copy(sequence = seq++)))
        }
        return out.toByteArray()
    }

    // ── MP3 (ID3v2.3) ──

    fun writeMp3(
        bytes: ByteArray,
        meta: AudioExportMetadata,
    ): ByteArray {
        val audioOffset =
            if (bytes.size >= 10 && String(bytes, 0, 3, Charsets.ISO_8859_1) == "ID3") {
                val tagSize = syncSafeDecode(bytes, 6)
                minOf(bytes.size, 10 + tagSize)
            } else {
                0
            }

        val frames = ByteArrayOutputStream()
        AudioTagWriter.cleanValue(meta.title)?.let { frames.write(id3TextFrame("TIT2", it)) }
        AudioTagWriter.cleanValue(meta.artist)?.let { frames.write(id3TextFrame("TPE1", it)) }
        AudioTagWriter.cleanValue(meta.albumArtist ?: meta.artist)?.let { frames.write(id3TextFrame("TPE2", it)) }
        AudioTagWriter.cleanValue(meta.album)?.let { frames.write(id3TextFrame("TALB", it)) }
        AudioTagWriter.cleanValue(meta.lyrics)?.let { frames.write(id3UsltFrame(it)) }
        meta.coverArt?.takeIf { it.isNotEmpty() }?.let { cover ->
            val mime = AudioTagWriter.sniffImageMime(cover, meta.coverMimeType)
            frames.write(id3ApicFrame(cover, mime))
        }

        val frameBytes = frames.toByteArray()
        val header = ByteBuffer.allocate(10)
        header.put("ID3".toByteArray(Charsets.ISO_8859_1))
        header.put(3) // ID3v2.3
        header.put(0)
        header.put(0)
        header.putInt(syncSafeEncode(frameBytes.size))

        val out = ByteArrayOutputStream(10 + frameBytes.size + (bytes.size - audioOffset))
        out.write(header.array())
        out.write(frameBytes)
        out.write(bytes, audioOffset, bytes.size - audioOffset)
        return out.toByteArray()
    }

    private fun id3TextFrame(
        id: String,
        value: String,
    ): ByteArray {
        val text = value.toByteArray(Charsets.UTF_16LE)
        val payload = ByteArrayOutputStream(3 + text.size)
        payload.write(1) // UTF-16 with BOM
        payload.write(0xFF)
        payload.write(0xFE)
        payload.write(text)
        return id3Frame(id, payload.toByteArray())
    }

    private fun id3UsltFrame(lyrics: String): ByteArray {
        val text = lyrics.toByteArray(Charsets.UTF_16LE)
        val payload = ByteArrayOutputStream(8 + text.size)
        payload.write(1) // UTF-16 with BOM
        payload.write("eng".toByteArray(Charsets.ISO_8859_1))
        // Empty UTF-16 description terminated by two null bytes, followed by BOM + lyrics text.
        payload.write(0x00)
        payload.write(0x00)
        payload.write(0xFF)
        payload.write(0xFE)
        payload.write(text)
        return id3Frame("USLT", payload.toByteArray())
    }

    private fun id3ApicFrame(
        cover: ByteArray,
        mimeType: String,
    ): ByteArray {
        val payload = ByteArrayOutputStream(4 + mimeType.length + cover.size)
        payload.write(0) // ISO-8859-1 MIME + description
        payload.write(mimeType.toByteArray(Charsets.ISO_8859_1))
        payload.write(0)
        payload.write(3) // Cover (front)
        payload.write(0) // empty description
        payload.write(cover)
        return id3Frame("APIC", payload.toByteArray())
    }

    private fun id3Frame(
        id: String,
        payload: ByteArray,
    ): ByteArray {
        val buf = ByteBuffer.allocate(10 + payload.size)
        buf.put(id.toByteArray(Charsets.ISO_8859_1), 0, 4)
        buf.putInt(payload.size)
        buf.putShort(0)
        buf.put(payload)
        return buf.array()
    }

    // ── Vorbis comment & FLAC picture helpers ──

    private fun parseVorbisCommentPairs(data: ByteArray): Pair<String, List<Pair<String, String>>>? {
        if (data.size < 8) return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val vendorLen = buf.int
        if (vendorLen < 0 || vendorLen > buf.remaining()) return null
        val vendor = ByteArray(vendorLen).also(buf::get).toString(Charsets.UTF_8)
        if (buf.remaining() < 4) return vendor to emptyList()
        val count = buf.int.coerceIn(0, 10_000)
        val list = mutableListOf<Pair<String, String>>()
        repeat(count) {
            if (buf.remaining() < 4) return@repeat
            val len = buf.int
            if (len < 0 || len > buf.remaining()) return@repeat
            val entry = ByteArray(len).also(buf::get).toString(Charsets.UTF_8)
            val eq = entry.indexOf('=')
            if (eq > 0) list += entry.substring(0, eq).uppercase() to entry.substring(eq + 1)
        }
        return vendor to list
    }

    private fun mergeVorbisComments(
        existing: Pair<String, List<Pair<String, String>>>?,
        meta: AudioExportMetadata,
        includePictureBase64: Boolean,
    ): Pair<String, List<Pair<String, String>>> {
        val vendor = existing?.first?.ifBlank { "CLIBeats" } ?: "CLIBeats"
        val map = linkedMapOf<String, String>()
        existing?.second?.forEach { (k, v) -> map[k] = v }
        if (includePictureBase64) {
            map.keys.removeAll { "LYRICS" in it || it == "METADATA_BLOCK_PICTURE" }
        }
        AudioTagWriter.cleanValue(meta.title)?.let { map["TITLE"] = it }
        AudioTagWriter.cleanValue(meta.artist)?.let { map["ARTIST"] = it }
        AudioTagWriter.cleanValue(meta.album)?.let { map["ALBUM"] = it }
        AudioTagWriter.cleanValue(meta.albumArtist ?: meta.artist)?.let { map["ALBUMARTIST"] = it }
        AudioTagWriter.cleanValue(meta.lyrics)?.let { map["LYRICS"] = it }
        AudioTagWriter.cleanValue(meta.unsyncedLyrics)?.let { map["UNSYNCEDLYRICS"] = it }
        if (includePictureBase64) {
            meta.coverArt?.takeIf { it.isNotEmpty() }?.let { cover ->
                val mime = AudioTagWriter.sniffImageMime(cover, meta.coverMimeType)
                val flacPic = buildFlacPictureBlock(cover, mime)
                map["METADATA_BLOCK_PICTURE"] = Base64.getEncoder().encodeToString(flacPic)
            }
        }
        return vendor to map.entries.map { it.key to it.value }
    }

    private fun buildVorbisCommentBlock(
        vendor: String,
        comments: List<Pair<String, String>>,
    ): ByteArray {
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        val encoded = comments.map { (k, v) -> "$k=$v".toByteArray(Charsets.UTF_8) }
        val total = 4 + vendorBytes.size + 4 + encoded.sumOf { 4 + it.size }
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(vendorBytes.size)
        buf.put(vendorBytes)
        buf.putInt(encoded.size)
        encoded.forEach { entry ->
            buf.putInt(entry.size)
            buf.put(entry)
        }
        return buf.array()
    }

    private fun buildFlacPictureBlock(
        cover: ByteArray,
        mimeType: String,
    ): ByteArray {
        val mimeBytes = mimeType.toByteArray(Charsets.US_ASCII)
        val dimensions = if (mimeType == "image/jpeg") jpegDimensions(cover) else null
        val buf = ByteBuffer.allocate(32 + mimeBytes.size + cover.size)
        buf.putInt(3) // Front cover
        buf.putInt(mimeBytes.size)
        buf.put(mimeBytes)
        buf.putInt(0) // description
        buf.putInt(dimensions?.first ?: 0)
        buf.putInt(dimensions?.second ?: 0)
        buf.putInt(if (dimensions != null) 24 else 0)
        buf.putInt(0) // indexed colors
        buf.putInt(cover.size)
        buf.put(cover)
        return buf.array()
    }

    private fun jpegDimensions(bytes: ByteArray): Pair<Int, Int>? {
        val jpeg = ByteBuffer.wrap(bytes)
        var offset = 2
        while (offset + 4 <= bytes.size && bytes[offset] == 0xFF.toByte()) {
            while (offset + 4 <= bytes.size && bytes[offset + 1] == 0xFF.toByte()) offset++
            if (offset + 4 > bytes.size) return null
            val marker = bytes[offset + 1].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) return null
            val length = jpeg.getShort(offset + 2).toInt() and 0xFFFF
            if (length < 2 || length > bytes.size - offset - 2) return null
            if (marker in 0xC0..0xC2 && length >= 8) {
                val height = jpeg.getShort(offset + 5).toInt() and 0xFFFF
                val width = jpeg.getShort(offset + 7).toInt() and 0xFFFF
                return width to height
            }
            offset += 2 + length
        }
        return null
    }

    // ── Ogg framing + CRC-32 (RFC 3533 polynomial 0x04C11DB7) ──

    private fun parseOggPages(bytes: ByteArray): List<OggPage>? {
        val pages = mutableListOf<OggPage>()
        var at = 0
        while (at < bytes.size) {
            if (at + 27 > bytes.size) return null
            if (String(bytes, at, 4, Charsets.ISO_8859_1) != "OggS") return null
            // Absolute reads index the whole array, so they need this page's offset (reading index 6, 14, 18 took
            // the first page's values for every page: all audio pages lost their timing).
            val hdr = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val flags = bytes[at + 5].toInt() and 0xFF
            val granule = hdr.getLong(at + 6)
            val serial = hdr.getInt(at + 14)
            val seq = hdr.getInt(at + 18)
            val segCount = bytes[at + 26].toInt() and 0xFF
            if (at + 27 + segCount > bytes.size) return null
            val segs = List(segCount) { idx -> bytes[at + 27 + idx].toInt() and 0xFF }
            val payloadSize = segs.sum()
            val payloadStart = at + 27 + segCount
            if (payloadStart + payloadSize > bytes.size) return null
            pages +=
                OggPage(
                    flags = flags,
                    granule = granule,
                    serial = serial,
                    sequence = seq,
                    payload = bytes.copyOfRange(payloadStart, payloadStart + payloadSize),
                    segmentLengths = segs,
                )
            at = payloadStart + payloadSize
        }
        return pages
    }

    private fun encodePacketToOggPages(
        packet: ByteArray,
        serial: Int,
        startSequence: Int,
    ): List<OggPage> {
        val segments = mutableListOf<Int>()
        var remaining = packet.size
        while (remaining >= 255) {
            segments += 255
            remaining -= 255
        }
        segments += remaining

        val result = mutableListOf<OggPage>()
        var segIdx = 0
        var byteOffset = 0
        var seq = startSequence
        while (segIdx < segments.size) {
            val take = minOf(255, segments.size - segIdx)
            val pageSegs = segments.subList(segIdx, segIdx + take)
            val payloadLen = pageSegs.sum()
            val continued = if (byteOffset > 0) 0x01 else 0x00
            result +=
                OggPage(
                    flags = continued,
                    granule = if (segIdx + take == segments.size) 0L else -1L,
                    serial = serial,
                    sequence = seq++,
                    payload = packet.copyOfRange(byteOffset, byteOffset + payloadLen),
                    segmentLengths = pageSegs.toList(),
                )
            byteOffset += payloadLen
            segIdx += take
        }
        return result
    }

    private fun encodeOggPage(page: OggPage): ByteArray {
        val total = 27 + page.segmentLengths.size + page.payload.size
        val out = ByteArray(total)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OggS".toByteArray(Charsets.ISO_8859_1))
        buf.put(0) // version
        buf.put(page.flags.toByte())
        buf.putLong(page.granule)
        buf.putInt(page.serial)
        buf.putInt(page.sequence)
        buf.putInt(0) // zero CRC slot before computing
        buf.put(page.segmentLengths.size.toByte())
        page.segmentLengths.forEach { buf.put(it.toByte()) }
        buf.put(page.payload)
        buf.putInt(22, oggCrc32(out))
        return out
    }

    private val OGG_CRC_TABLE: IntArray =
        IntArray(256) { i ->
            var r = i shl 24
            repeat(8) {
                val shifted = r shl 1
                r = if (r < 0) shifted xor 0x04C11DB7 else shifted
            }
            r
        }

    private fun oggCrc32(bytes: ByteArray): Int {
        var crc = 0
        for (b in bytes) {
            crc = (crc shl 8) xor OGG_CRC_TABLE[((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF]
        }
        return crc
    }

    private fun syncSafeDecode(
        bytes: ByteArray,
        at: Int,
    ): Int =
        ((bytes[at].toInt() and 0x7F) shl 21) or
            ((bytes[at + 1].toInt() and 0x7F) shl 14) or
            ((bytes[at + 2].toInt() and 0x7F) shl 7) or
            (bytes[at + 3].toInt() and 0x7F)

    private fun syncSafeEncode(value: Int): Int =
        ((value and 0x0FE00000) shl 3) or
            ((value and 0x001FC000) shl 2) or
            ((value and 0x00003F80) shl 1) or
            (value and 0x0000007F)

    private const val FLAC_VORBIS_COMMENT = 4
    private const val FLAC_PICTURE = 6
}
