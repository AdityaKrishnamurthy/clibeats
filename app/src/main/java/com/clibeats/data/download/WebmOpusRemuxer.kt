// A byte-level WebM reader and Ogg writer: long, branchy parsing code by nature.
@file:Suppress(
    "MagicNumber",
    "ReturnCount",
    "TooManyFunctions",
    "LongParameterList",
    "LongMethod",
    "LargeClass",
    "CyclomaticComplexMethod",
    "NestedBlockDepth",
)

package com.clibeats.data.download

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Turns an Opus WebM (what YouTube streams, and what CLIBeats downloads) into a standard Ogg Opus `.opus` file.
 *
 * The Opus audio packets are copied exactly as they are: nothing is decoded or re-encoded, so the sound is
 * bit-for-bit the same. Only the wrapping changes, from Matroska blocks to Ogg pages, because `.opus` is the file
 * music players, tag editors and Android's media scanner all understand (tags then go in its OpusTags header).
 */
internal object WebmOpusRemuxer {
    /** The `.opus` bytes for [webm], or null when it isn't a single-track Opus WebM this can read. */
    fun remux(webm: ByteArray): ByteArray? {
        val parsed = runCatching { parse(webm) }.getOrNull() ?: return null
        if (parsed.packets.isEmpty()) return null
        return runCatching { writeOgg(parsed) }.getOrNull()
    }

    private class ParsedOpus(
        val head: ByteArray,
        val packets: List<ByteArray>,
        /** Padding after the last real sample (WebM's DiscardPadding), cut with the last page's granule. */
        val endTrimSamples: Long,
    )

    // ── WebM (EBML) reading ──

    private const val ID_SEGMENT = 0x18538067
    private const val ID_TRACKS = 0x1654AE6B
    private const val ID_TRACK_ENTRY = 0xAE
    private const val ID_TRACK_NUMBER = 0xD7
    private const val ID_CODEC_ID = 0x86
    private const val ID_CODEC_PRIVATE = 0x63A2
    private const val ID_CODEC_DELAY = 0x56AA
    private const val ID_AUDIO = 0xE1
    private const val ID_CHANNELS = 0x9F
    private const val ID_CLUSTER = 0x1F43B675
    private const val ID_SIMPLE_BLOCK = 0xA3
    private const val ID_BLOCK_GROUP = 0xA0
    private const val ID_BLOCK = 0xA1
    private const val ID_DISCARD_PADDING = 0x75A2

    /** Top-level elements: where a cluster of unknown size ends. */
    private val TOP_LEVEL =
        setOf(ID_CLUSTER, 0x1C53BB6B, 0x1254C367, 0x1941A469, 0x1043A770, ID_TRACKS, 0x1549A966, 0x114D9B74)

    private const val UNKNOWN_SIZE = -1L

    private class Header(
        val id: Int,
        val dataStart: Int,
        /** Data size, or [UNKNOWN_SIZE]. */
        val size: Long,
    ) {
        fun end(limit: Int): Int = if (size == UNKNOWN_SIZE) limit else minOf(limit.toLong(), dataStart + size).toInt()
    }

    private fun parse(bytes: ByteArray): ParsedOpus? {
        var pos = 0
        var segment: Header? = null
        while (pos < bytes.size) {
            val h = readHeader(bytes, pos) ?: return null
            if (h.id == ID_SEGMENT) {
                segment = h
                break
            }
            pos = h.end(bytes.size)
        }
        segment ?: return null
        val segEnd = segment.end(bytes.size)

        var opusTrack = -1L
        var head: ByteArray? = null
        var channels = 2
        var codecDelayNs = 0L
        val packets = ArrayList<ByteArray>()
        val discard = LongArray(1)

        pos = segment.dataStart
        while (pos < segEnd) {
            val h = readHeader(bytes, pos) ?: break
            when (h.id) {
                ID_TRACKS -> {
                    forEachChild(bytes, h.dataStart, h.end(segEnd)) { entry ->
                        if (entry.id != ID_TRACK_ENTRY || opusTrack >= 0) return@forEachChild
                        var number = -1L
                        var codec = ""
                        var private: ByteArray? = null
                        var delay = 0L
                        var ch = 2
                        forEachChild(bytes, entry.dataStart, entry.end(segEnd)) { field ->
                            val fieldEnd = field.end(segEnd)
                            when (field.id) {
                                ID_TRACK_NUMBER -> number = readUInt(bytes, field.dataStart, fieldEnd)
                                ID_CODEC_ID -> codec = String(bytes, field.dataStart, fieldEnd - field.dataStart)
                                ID_CODEC_PRIVATE -> private = bytes.copyOfRange(field.dataStart, fieldEnd)
                                ID_CODEC_DELAY -> delay = readUInt(bytes, field.dataStart, fieldEnd)
                                ID_AUDIO ->
                                    forEachChild(bytes, field.dataStart, fieldEnd) { a ->
                                        if (a.id == ID_CHANNELS) {
                                            ch = readUInt(bytes, a.dataStart, a.end(segEnd)).toInt()
                                        }
                                    }
                            }
                        }
                        if (codec.trimEnd('\u0000') == "A_OPUS") {
                            opusTrack = number
                            head = private
                            codecDelayNs = delay
                            channels = ch
                        }
                    }
                    pos = h.end(segEnd)
                }
                ID_CLUSTER -> pos = readCluster(bytes, h, segEnd, opusTrack, packets, discard)
                else -> {
                    if (h.size == UNKNOWN_SIZE) return null
                    pos = h.end(segEnd)
                }
            }
        }
        if (opusTrack < 0) return null
        val opusHead =
            head?.takeIf { it.size >= OPUS_HEAD_MIN && String(it, 0, 8, Charsets.ISO_8859_1) == "OpusHead" }
                ?: buildOpusHead(channels, preSkip = (codecDelayNs * OPUS_RATE / NANOS_PER_SECOND).toInt())
        return ParsedOpus(opusHead, packets, endTrimSamples = discard[0] * OPUS_RATE / NANOS_PER_SECOND)
    }

    /** Collects [track]'s packets from one cluster; returns where the next element starts. */
    private fun readCluster(
        bytes: ByteArray,
        cluster: Header,
        segEnd: Int,
        track: Long,
        out: MutableList<ByteArray>,
        lastDiscardNs: LongArray,
    ): Int {
        val end = cluster.end(segEnd)
        var pos = cluster.dataStart
        while (pos < end) {
            val h = readHeader(bytes, pos) ?: return end
            // A cluster of unknown size ends where the next top-level element begins.
            if (cluster.size == UNKNOWN_SIZE && h.id in TOP_LEVEL) return pos
            val hEnd = h.end(end)
            when (h.id) {
                ID_SIMPLE_BLOCK ->
                    blockFrames(bytes, h.dataStart, hEnd, track)?.let {
                        out.addAll(it)
                        lastDiscardNs[0] = 0L
                    }
                ID_BLOCK_GROUP -> {
                    var frames: List<ByteArray>? = null
                    var discardNs = 0L
                    forEachChild(bytes, h.dataStart, hEnd) { b ->
                        when (b.id) {
                            ID_BLOCK -> frames = blockFrames(bytes, b.dataStart, b.end(hEnd), track)
                            ID_DISCARD_PADDING -> discardNs = readSInt(bytes, b.dataStart, b.end(hEnd))
                        }
                    }
                    frames?.let {
                        out.addAll(it)
                        // Only the stream's final block's padding is trimmed.
                        lastDiscardNs[0] = discardNs.coerceAtLeast(0L)
                    }
                }
            }
            pos = hEnd
        }
        return end
    }

    /** The frames in one (Simple)Block of [track]: unlaced, or Xiph / fixed / EBML laced. */
    private fun blockFrames(
        bytes: ByteArray,
        start: Int,
        end: Int,
        track: Long,
    ): List<ByteArray>? {
        val (number, numberLen) = readVint(bytes, start, keepMarker = false) ?: return null
        if (number != track) return null
        var pos = start + numberLen + 2 // timecode (int16)
        if (pos >= end) return null
        val flags = bytes[pos].toInt() and 0xFF
        pos++
        return when ((flags shr 1) and 0x03) {
            0 -> listOf(bytes.copyOfRange(pos, end))
            else -> lacedFrames(bytes, pos, end, (flags shr 1) and 0x03)
        }
    }

    private fun lacedFrames(
        bytes: ByteArray,
        start: Int,
        end: Int,
        lacing: Int,
    ): List<ByteArray>? {
        var pos = start
        val count = (bytes[pos].toInt() and 0xFF) + 1
        pos++
        val sizes = LongArray(count)
        when (lacing) {
            1 -> // Xiph
                for (i in 0 until count - 1) {
                    var size = 0L
                    while (true) {
                        val b = bytes[pos++].toInt() and 0xFF
                        size += b
                        if (b != 255) break
                    }
                    sizes[i] = size
                }
            3 -> { // EBML
                val (first, len) = readVint(bytes, pos, keepMarker = false) ?: return null
                sizes[0] = first
                pos += len
                for (i in 1 until count - 1) {
                    val (raw, l) = readVint(bytes, pos, keepMarker = false) ?: return null
                    val bias = (1L shl (7 * l - 1)) - 1
                    sizes[i] = sizes[i - 1] + (raw - bias)
                    pos += l
                }
            }
            else -> { // fixed
                val each = (end - pos) / count
                for (i in 0 until count - 1) sizes[i] = each.toLong()
            }
        }
        sizes[count - 1] = end - pos - sizes.take(count - 1).sum()
        val frames = ArrayList<ByteArray>(count)
        for (size in sizes) {
            if (size < 0 || pos + size > end) return null
            frames += bytes.copyOfRange(pos, (pos + size).toInt())
            pos += size.toInt()
        }
        return frames
    }

    private inline fun forEachChild(
        bytes: ByteArray,
        start: Int,
        end: Int,
        block: (Header) -> Unit,
    ) {
        var pos = start
        while (pos < end) {
            val h = readHeader(bytes, pos) ?: return
            block(h)
            if (h.size == UNKNOWN_SIZE) return
            pos = h.end(end)
        }
    }

    private fun readHeader(
        bytes: ByteArray,
        pos: Int,
    ): Header? {
        val (id, idLen) = readVint(bytes, pos, keepMarker = true) ?: return null
        val (size, sizeLen) = readVint(bytes, pos + idLen, keepMarker = false) ?: return null
        val allOnes = (1L shl (7 * sizeLen)) - 1
        return Header(id.toInt(), pos + idLen + sizeLen, if (size == allOnes) UNKNOWN_SIZE else size)
    }

    /** An EBML variable-length integer: (value, length in bytes). */
    private fun readVint(
        bytes: ByteArray,
        pos: Int,
        keepMarker: Boolean,
    ): Pair<Long, Int>? {
        if (pos >= bytes.size) return null
        val first = bytes[pos].toInt() and 0xFF
        if (first == 0) return null
        var len = 1
        while (len <= 8 && (first and (0x80 shr (len - 1))) == 0) len++
        if (len > 8 || pos + len > bytes.size) return null
        var value = if (keepMarker) first.toLong() else (first and (0xFF shr len)).toLong()
        for (i in 1 until len) value = (value shl 8) or (bytes[pos + i].toLong() and 0xFF)
        return value to len
    }

    private fun readUInt(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): Long {
        var v = 0L
        for (i in start until end) v = (v shl 8) or (bytes[i].toLong() and 0xFF)
        return v
    }

    private fun readSInt(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): Long {
        if (end <= start) return 0L
        var v = bytes[start].toLong() // sign-extended first byte
        for (i in start + 1 until end) v = (v shl 8) or (bytes[i].toLong() and 0xFF)
        return v
    }

    private fun buildOpusHead(
        channels: Int,
        preSkip: Int,
    ): ByteArray =
        ByteBuffer.allocate(OPUS_HEAD_MIN).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusHead".toByteArray(Charsets.ISO_8859_1))
            put(1) // version
            put(channels.coerceIn(1, 2).toByte())
            putShort(preSkip.toShort())
            putInt(OPUS_RATE.toInt())
            putShort(0) // output gain
            put(0) // channel mapping family
        }.array()

    // ── Ogg writing ──

    /** Samples (at 48 kHz) in one Opus packet, from its TOC byte (RFC 6716 §3.1). */
    internal fun samplesIn(packet: ByteArray): Int {
        if (packet.isEmpty()) return 0
        val toc = packet[0].toInt() and 0xFF
        val config = toc shr 3
        val frameSamples =
            when {
                config < 12 -> intArrayOf(480, 960, 1920, 2880)[config % 4]
                config < 16 -> if (config % 2 == 0) 480 else 960
                else -> intArrayOf(120, 240, 480, 960)[config % 4]
            }
        val frames =
            when (toc and 0x03) {
                0 -> 1
                1, 2 -> 2
                else -> if (packet.size > 1) packet[1].toInt() and 0x3F else 0
            }
        return frameSamples * frames
    }

    private fun writeOgg(parsed: ParsedOpus): ByteArray {
        val serial = parsed.head.contentHashCode() xor parsed.packets.size
        val out = ByteArrayOutputStream(parsed.packets.sumOf { it.size } + parsed.packets.size / 50 * 30 + 1024)
        var sequence = 0
        out.write(page(FLAG_BOS, 0L, serial, sequence++, listOf(parsed.head)))
        out.write(page(0, 0L, serial, sequence++, listOf(opusTags())))

        var granule = 0L
        var lastPageGranule = 0L
        val pending = ArrayList<ByteArray>()
        var segments = 0
        var bytes = 0
        parsed.packets.forEachIndexed { index, packet ->
            val needed = packet.size / 255 + 1
            if (pending.isNotEmpty() && (segments + needed > MAX_SEGMENTS || bytes >= PAGE_TARGET_BYTES)) {
                out.write(page(0, granule, serial, sequence++, pending))
                lastPageGranule = granule
                pending.clear()
                segments = 0
                bytes = 0
            }
            pending += packet
            segments += needed
            bytes += packet.size
            granule += samplesIn(packet)
            if (index == parsed.packets.lastIndex) {
                // The last page's granule ends the song where WebM said to (drops the encoder's padding).
                val end = (granule - parsed.endTrimSamples).coerceAtLeast(lastPageGranule)
                out.write(page(FLAG_EOS, end, serial, sequence++, pending))
            }
        }
        return out.toByteArray()
    }

    /** An empty OpusTags header (the tag writer fills in title, artist, cover...). */
    private fun opusTags(): ByteArray {
        val vendor = "CLIBeats".toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(8 + 4 + vendor.size + 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusTags".toByteArray(Charsets.ISO_8859_1))
            putInt(vendor.size)
            put(vendor)
            putInt(0)
        }.array()
    }

    /** One Ogg page holding whole [packets] (each laced as 255-byte segments plus the rest). */
    private fun page(
        flags: Int,
        granule: Long,
        serial: Int,
        sequence: Int,
        packets: List<ByteArray>,
    ): ByteArray {
        val lacing = ByteArrayOutputStream()
        packets.forEach { packet ->
            var remaining = packet.size
            while (remaining >= 255) {
                lacing.write(255)
                remaining -= 255
            }
            lacing.write(remaining)
        }
        val segmentTable = lacing.toByteArray()
        require(segmentTable.size <= MAX_SEGMENTS) { "too many segments for one page" }
        val payloadSize = packets.sumOf { it.size }
        val page = ByteArray(OGG_HEADER + segmentTable.size + payloadSize)
        val buf = ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OggS".toByteArray(Charsets.ISO_8859_1))
        buf.put(0)
        buf.put(flags.toByte())
        buf.putLong(granule)
        buf.putInt(serial)
        buf.putInt(sequence)
        buf.putInt(0)
        buf.put(segmentTable.size.toByte())
        buf.put(segmentTable)
        packets.forEach { buf.put(it) }
        buf.putInt(CRC_OFFSET, crc(page))
        return page
    }

    private val CRC_TABLE: IntArray =
        IntArray(256) { i ->
            var r = i shl 24
            repeat(8) { r = if ((r and 0x80000000.toInt()) != 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
            r
        }

    private fun crc(bytes: ByteArray): Int {
        var crc = 0
        for (b in bytes) crc = (crc shl 8) xor CRC_TABLE[((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF]
        return crc
    }

    private const val FLAG_BOS = 0x02
    private const val FLAG_EOS = 0x04
    private const val MAX_SEGMENTS = 255
    private const val PAGE_TARGET_BYTES = 4_000
    private const val OGG_HEADER = 27
    private const val CRC_OFFSET = 22
    private const val OPUS_HEAD_MIN = 19
    private const val OPUS_RATE = 48_000L
    private const val NANOS_PER_SECOND = 1_000_000_000L
}
