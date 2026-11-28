@file:Suppress(
    "MagicNumber",
    "ReturnCount",
    "NestedBlockDepth",
    "CyclomaticComplexMethod",
    "TooManyFunctions",
)

package com.clibeats.data.download

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Pure-Kotlin MP4/M4A (`ftyp`) tag writer handling both progressive (`stco`/`co64`) and YouTube DASH
 * fragmented (`moov` + `sidx` + `moof`/`mdat`) containers without modifying audio samples.
 */
internal object Mp4TagWriter {
    private data class Box(
        val type: String,
        val start: Int,
        val size: Int,
        val headerSize: Int,
    ) {
        val contentStart: Int get() = start + headerSize
        val end: Int get() = start + size
    }

    fun write(
        bytes: ByteArray,
        meta: AudioExportMetadata,
    ): ByteArray? {
        val topBoxes = parseBoxes(bytes, 0, bytes.size)
        val moov = topBoxes.firstOrNull { it.type == "moov" } ?: return null
        val oldMoovEnd = moov.end
        val moovChildren = parseBoxes(bytes, moov.contentStart, moov.end)
        val oldUdta = moovChildren.firstOrNull { it.type == "udta" }
        val newUdta = buildUdta(bytes, oldUdta, meta)
        val newMoov = rebuildBox("moov", bytes, moov, oldUdta, newUdta)

        val out = bytes.copyOfRange(0, moov.start) + newMoov + bytes.copyOfRange(moov.end, bytes.size)
        val delta = newMoov.size - moov.size
        if (delta != 0) {
            patchChunkOffsets(out, moov.start, moov.start + newMoov.size, oldMoovEnd, delta)
            patchFragmentOffsets(out, moov.start + newMoov.size, oldMoovEnd, delta)
        }
        return out
    }

    private fun buildUdta(
        bytes: ByteArray,
        oldUdta: Box?,
        meta: AudioExportMetadata,
    ): ByteArray {
        val udtaChildren = oldUdta?.let { parseBoxes(bytes, it.contentStart, it.end) }.orEmpty()
        val oldMeta = udtaChildren.firstOrNull { it.type == "meta" }
        val newMeta = buildMeta(bytes, oldMeta, meta)
        val payload = ByteArrayOutputStream()
        udtaChildren.filter { it.type != "meta" }.forEach { child ->
            payload.write(bytes, child.start, child.size)
        }
        payload.write(newMeta)
        return box("udta", payload.toByteArray())
    }

    private fun buildMeta(
        bytes: ByteArray,
        oldMeta: Box?,
        meta: AudioExportMetadata,
    ): ByteArray {
        val metaChildren =
            oldMeta
                ?.takeIf { it.contentStart + 4 <= it.end }
                ?.let { parseBoxes(bytes, it.contentStart + 4, it.end) }
                .orEmpty()
        val oldIlst = metaChildren.firstOrNull { it.type == "ilst" }
        val newIlst = buildIlst(bytes, oldIlst, meta)

        val payload = ByteArrayOutputStream()
        payload.write(ByteArray(4)) // FullBox version + flags
        val hasHdlr = metaChildren.any { it.type == "hdlr" }
        if (!hasHdlr) payload.write(defaultMetaHdlr())
        metaChildren.filter { it.type != "ilst" }.forEach { child ->
            payload.write(bytes, child.start, child.size)
        }
        payload.write(newIlst)
        return box("meta", payload.toByteArray())
    }

    private fun buildIlst(
        bytes: ByteArray,
        oldIlst: Box?,
        meta: AudioExportMetadata,
    ): ByteArray {
        val replacements = linkedMapOf<String, ByteArray>()
        AudioTagWriter.cleanValue(meta.title)?.let { replacements[ATOM_TITLE] = textAtom(ATOM_TITLE, it) }
        AudioTagWriter.cleanValue(meta.artist)?.let { replacements[ATOM_ARTIST] = textAtom(ATOM_ARTIST, it) }
        AudioTagWriter.cleanValue(meta.album)?.let { replacements[ATOM_ALBUM] = textAtom(ATOM_ALBUM, it) }
        AudioTagWriter.cleanValue(meta.albumArtist ?: meta.artist)?.let {
            replacements[ATOM_ALBUM_ARTIST] = textAtom(ATOM_ALBUM_ARTIST, it)
        }
        AudioTagWriter.cleanValue(meta.lyrics)?.let { replacements[ATOM_LYRICS] = textAtom(ATOM_LYRICS, it) }
        meta.coverArt?.takeIf { it.isNotEmpty() }?.let { cover ->
            val typeCode =
                if (AudioTagWriter.sniffImageMime(cover, meta.coverMimeType) == "image/png") {
                    DATA_TYPE_PNG
                } else {
                    DATA_TYPE_JPEG
                }
            replacements[ATOM_COVER] = dataAtom(ATOM_COVER, typeCode, cover)
        }

        val payload = ByteArrayOutputStream()
        val existing = oldIlst?.let { parseBoxes(bytes, it.contentStart, it.end) }.orEmpty()
        existing.filter { it.type !in replacements.keys }.forEach { child ->
            payload.write(bytes, child.start, child.size)
        }
        replacements.values.forEach { atom -> payload.write(atom) }
        return box("ilst", payload.toByteArray())
    }

    private fun defaultMetaHdlr(): ByteArray {
        val content = ByteArrayOutputStream()
        content.write(ByteArray(8)) // version/flags + pre_defined
        content.write("mdirappl".toByteArray(Charsets.ISO_8859_1))
        content.write(ByteArray(9)) // reserved + empty name null terminator
        return box("hdlr", content.toByteArray())
    }

    private fun textAtom(
        type: String,
        value: String,
    ): ByteArray = dataAtom(type, DATA_TYPE_UTF8, value.toByteArray(Charsets.UTF_8))

    private fun dataAtom(
        type: String,
        dataType: Int,
        payloadBytes: ByteArray,
    ): ByteArray {
        val dataContent = ByteBuffer.allocate(8 + payloadBytes.size)
        dataContent.putInt(dataType)
        dataContent.putInt(0) // locale
        dataContent.put(payloadBytes)
        return box(type, box("data", dataContent.array()))
    }

    private fun rebuildBox(
        type: String,
        bytes: ByteArray,
        parent: Box,
        replacedChild: Box?,
        replacement: ByteArray,
    ): ByteArray {
        val payload = ByteArrayOutputStream()
        val children = parseBoxes(bytes, parent.contentStart, parent.end)
        var inserted = false
        children.forEach { child ->
            if (replacedChild != null && child.start == replacedChild.start) {
                payload.write(replacement)
                inserted = true
            } else {
                payload.write(bytes, child.start, child.size)
            }
        }
        if (!inserted) payload.write(replacement)
        return box(type, payload.toByteArray())
    }

    private fun box(
        type: String,
        payload: ByteArray,
    ): ByteArray {
        val buf = ByteBuffer.allocate(8 + payload.size)
        buf.putInt(8 + payload.size)
        buf.put(type.toByteArray(Charsets.ISO_8859_1), 0, 4)
        buf.put(payload)
        return buf.array()
    }

    private fun parseBoxes(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): List<Box> {
        val result = mutableListOf<Box>()
        var at = start
        while (at + 8 <= end) {
            val rawSize = Integer.toUnsignedLong(ByteBuffer.wrap(bytes, at, 4).int)
            val type = String(bytes, at + 4, 4, Charsets.ISO_8859_1)
            val headerSize = if (rawSize == 1L) 16 else 8
            val actualSize =
                when {
                    rawSize == 0L -> (end - at).toLong()
                    rawSize == 1L && at + 16 <= end -> ByteBuffer.wrap(bytes, at + 8, 8).long
                    rawSize == 1L -> -1L
                    else -> rawSize
                }
            if (actualSize < headerSize || at + actualSize > end) break
            result += Box(type, at, actualSize.toInt(), headerSize)
            at += actualSize.toInt()
        }
        return result
    }

    private fun patchChunkOffsets(
        bytes: ByteArray,
        start: Int,
        end: Int,
        oldMoovEnd: Int,
        delta: Int,
    ) {
        parseBoxes(bytes, start, end).forEach { child ->
            when (child.type) {
                "stco" -> shiftStco(bytes, child, oldMoovEnd, delta)
                "co64" -> shiftCo64(bytes, child, oldMoovEnd, delta.toLong())
                in CONTAINER_BOXES -> patchChunkOffsets(bytes, child.contentStart, child.end, oldMoovEnd, delta)
            }
        }
    }

    private fun shiftStco(
        bytes: ByteArray,
        box: Box,
        threshold: Int,
        delta: Int,
    ) {
        if (box.contentStart + 8 > box.end) return
        val buf = ByteBuffer.wrap(bytes)
        val count = buf.getInt(box.contentStart + 4)
        var pos = box.contentStart + 8
        repeat(count.coerceAtLeast(0)) {
            if (pos + 4 > box.end) return
            val offset = Integer.toUnsignedLong(buf.getInt(pos))
            if (offset >= threshold) buf.putInt(pos, (offset + delta).toInt())
            pos += 4
        }
    }

    private fun shiftCo64(
        bytes: ByteArray,
        box: Box,
        threshold: Int,
        delta: Long,
    ) {
        if (box.contentStart + 8 > box.end) return
        val buf = ByteBuffer.wrap(bytes)
        val count = buf.getInt(box.contentStart + 4)
        var pos = box.contentStart + 8
        repeat(count.coerceAtLeast(0)) {
            if (pos + 8 > box.end) return
            val offset = buf.getLong(pos)
            if (offset >= threshold) buf.putLong(pos, offset + delta)
            pos += 8
        }
    }

    private fun patchFragmentOffsets(
        bytes: ByteArray,
        start: Int,
        oldMoovEnd: Int,
        delta: Int,
    ) {
        parseBoxes(bytes, start, bytes.size).filter { it.type == "moof" }.forEach { moof ->
            parseBoxes(bytes, moof.contentStart, moof.end)
                .filter { it.type == "traf" }
                .forEach { traf ->
                    val tfhd = parseBoxes(bytes, traf.contentStart, traf.end).firstOrNull { it.type == "tfhd" }
                    if (tfhd != null && tfhd.contentStart + 16 <= tfhd.end) {
                        val buf = ByteBuffer.wrap(bytes)
                        val flags = buf.getInt(tfhd.contentStart) and 0x00FFFFFF
                        if (flags and 0x000001 != 0) {
                            val baseOffset = buf.getLong(tfhd.contentStart + 8)
                            if (baseOffset >= oldMoovEnd) {
                                buf.putLong(tfhd.contentStart + 8, baseOffset + delta)
                            }
                        }
                    }
                }
        }
    }

    private const val DATA_TYPE_UTF8 = 1
    private const val DATA_TYPE_JPEG = 13
    private const val DATA_TYPE_PNG = 14
    private const val ATOM_TITLE = "\u00A9nam"
    private const val ATOM_ARTIST = "\u00A9ART"
    private const val ATOM_ALBUM = "\u00A9alb"
    private const val ATOM_ALBUM_ARTIST = "aART"
    private const val ATOM_LYRICS = "\u00A9lyr"
    private const val ATOM_COVER = "covr"
    private val CONTAINER_BOXES = setOf("moov", "trak", "mdia", "minf", "stbl")
}
