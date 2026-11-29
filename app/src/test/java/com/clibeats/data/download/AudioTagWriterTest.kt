@file:Suppress("ForbiddenImport")

package com.clibeats.data.download

import com.clibeats.data.lyrics.ByteArraySource
import com.clibeats.data.lyrics.ChannelSource
import com.clibeats.data.lyrics.LrcFormatter
import com.clibeats.data.lyrics.LrcParser
import com.clibeats.data.lyrics.TagLyricsReader
import com.clibeats.domain.model.LyricLine
import com.clibeats.domain.model.LyricWord
import com.clibeats.domain.model.Lyrics
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioTagWriterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `LrcFormatter round-trips word-synced and line-synced lyrics through LrcParser`() {
        val synced =
            Lyrics.Synced(
                listOf(
                    LyricLine(
                        startMs = 9730L,
                        endMs = 11200L,
                        text = "The club",
                        words =
                            listOf(
                                LyricWord("The ", 9730L, 10100L),
                                LyricWord("club", 10100L, 11200L),
                            ),
                    ),
                ),
                source = "LyricsPlus",
            )
        val formatted = LrcFormatter.format(synced, title = "Track", artist = "Artist", album = "Album")
        assertThat(formatted).contains("[ti:Track]")
        assertThat(formatted).contains("[ar:Artist]")
        assertThat(formatted).contains("[al:Album]")

        val parsed = LrcParser.parse(formatted) as Lyrics.Synced
        assertThat(parsed.hasWordTiming).isTrue()
        assertThat(parsed.lines).hasSize(1)
        assertThat(parsed.lines[0].text).isEqualTo("The club")
        assertThat(parsed.lines[0].words.map { it.text }).containsExactly("The ", "club").inOrder()
    }

    @Test
    fun `AudioTagWriter compiles metadata cover and lyrics into fragmented MP4 and shifts stco offsets`() {
        val dummyMdatPayload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val progressiveMp4 = buildMinimalProgressiveMp4(dummyMdatPayload)
        val coverJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 9, 8)
        val meta =
            AudioExportMetadata(
                title = "Midnight",
                artist = "Kavinsky",
                album = "OutRun",
                lyrics = "[00:05.00]Nightcall",
                coverArt = coverJpeg,
            )

        val tagged = AudioTagWriter.writeBytes(progressiveMp4, "track.m4a", meta)
        assertThat(tagged).isNotNull()

        val lyrics = TagLyricsReader.read(ByteArraySource(tagged!!))
        assertThat(lyrics).containsExactly("[00:05.00]Nightcall")
        assertThat(String(tagged, Charsets.ISO_8859_1)).contains("Midnight")
        assertThat(String(tagged, Charsets.ISO_8859_1)).contains("Kavinsky")
        assertThat(String(tagged, Charsets.ISO_8859_1)).contains("OutRun")

        // Verify stco chunk offset still points to the untouched mdat payload bytes!
        val stcoIdx = findAscii(tagged, "stco")
        assertThat(stcoIdx).isGreaterThan(0)
        val updatedOffset = ByteBuffer.wrap(tagged, stcoIdx + 12, 4).int
        assertThat(tagged.copyOfRange(updatedOffset, updatedOffset + dummyMdatPayload.size))
            .isEqualTo(dummyMdatPayload)
    }

    @Test
    fun `AudioTagWriter compiles artist album cover and lyrics into WebM readable via ChannelSource`() {
        val rawWebm = buildMinimalWebm()
        val coverPng = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2)
        val file = tempFolder.newFile("song.weba").apply { writeBytes(rawWebm) }
        val meta =
            AudioExportMetadata(
                title = "Resonance",
                artist = "HOME",
                album = "Odyssey",
                lyrics = "[00:12.34]Synth wave",
                coverArt = coverPng,
            )

        assertThat(AudioTagWriter.write(file, meta)).isTrue()

        val readBack =
            FileInputStream(file).use { input ->
                WebmTagWriter.readTags(ChannelSource(input.channel))
            }
        assertThat(readBack).isNotNull()
        assertThat(readBack!!.title).isEqualTo("Resonance")
        assertThat(readBack.artist).isEqualTo("HOME")
        assertThat(readBack.album).isEqualTo("Odyssey")
        assertThat(readBack.lyrics).isEqualTo("[00:12.34]Synth wave")
        assertThat(readBack.coverArt).isEqualTo(coverPng)

        val lyricsFromReader = FileInputStream(file).use { TagLyricsReader.read(ChannelSource(it.channel)) }
        assertThat(lyricsFromReader).containsExactly("[00:12.34]Synth wave")
    }

    @Test
    fun `AudioTagWriter compiles metadata and lyrics into Ogg Opus FLAC and MP3`() {
        val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
        val meta =
            AudioExportMetadata(
                title = "Horizon",
                artist = "Daft Punk",
                album = "Discovery",
                lyrics = "[00:01.00]One more time",
                coverArt = cover,
            )

        val flac = AudioTagWriter.writeBytes(buildMinimalFlac(), "track.flac", meta)!!
        assertThat(TagLyricsReader.read(ByteArraySource(flac))).containsExactly("[00:01.00]One more time")

        val ogg = AudioTagWriter.writeBytes(buildMinimalOggOpus(), "track.opus", meta)!!
        assertThat(TagLyricsReader.read(ByteArraySource(ogg))).containsExactly("[00:01.00]One more time")

        val mp3Frame = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)
        val mp3 = AudioTagWriter.writeBytes(mp3Frame, "track.mp3", meta)!!
        assertThat(TagLyricsReader.read(ByteArraySource(mp3))).containsExactly("[00:01.00]One more time")
    }

    @Test
    fun `normalizeAlbum and primaryAlbumArtist sanitize blank and featured credits`() {
        assertThat(AudioExportMetadata.normalizeAlbum("", "Nightcall")).isEqualTo("Nightcall")
        assertThat(AudioExportMetadata.normalizeAlbum("Unknown Album", "Nightcall")).isEqualTo("Nightcall")
        assertThat(AudioExportMetadata.normalizeAlbum("OutRun", "Nightcall")).isEqualTo("OutRun")

        assertThat(AudioExportMetadata.primaryAlbumArtist("Daft Punk feat. Pharrell Williams"))
            .isEqualTo("Daft Punk")
        assertThat(AudioExportMetadata.primaryAlbumArtist("Artist A & Artist B")).isEqualTo("Artist A")
        assertThat(AudioExportMetadata.primaryAlbumArtist("Unknown Artist")).isNull()
    }

    @Test
    fun `AudioTagWriter detects WebP image header and Mp4FastStartRemuxer detects fragmented moof`() {
        val webpHeader =
            "RIFF".toByteArray(Charsets.ISO_8859_1) +
                byteArrayOf(10, 0, 0, 0) +
                "WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)
        assertThat(AudioTagWriter.isWebp(webpHeader)).isTrue()
        assertThat(AudioTagWriter.sniffImageMime(webpHeader, "image/jpeg")).isEqualTo("image/webp")

        val progressiveFile =
            tempFolder.newFile("progressive.m4a").apply {
                writeBytes(buildMinimalProgressiveMp4(byteArrayOf(1, 2, 3, 4)))
            }
        assertThat(Mp4FastStartRemuxer.isFragmentedMp4(progressiveFile)).isFalse()

        val fragmentedBytes =
            mp4Box("ftyp", "dash".toByteArray() + ByteArray(4)) +
                mp4Box("moov", ByteArray(8)) +
                mp4Box("moof", ByteArray(8)) +
                mp4Box("mdat", byteArrayOf(1, 2, 3))
        val fragmentedFile = tempFolder.newFile("fragmented.m4a").apply { writeBytes(fragmentedBytes) }
        assertThat(Mp4FastStartRemuxer.isFragmentedMp4(fragmentedFile)).isTrue()
    }

    private fun buildMinimalProgressiveMp4(mdatPayload: ByteArray): ByteArray {
        val ftyp = mp4Box("ftyp", "M4A ".toByteArray() + ByteArray(8))
        val mdatHeader = 8
        // Temporary stco offset updated once moov size is known.
        val stcoPayload = ByteBuffer.allocate(12).putInt(0).putInt(1).putInt(0).array()
        val stco = mp4Box("stco", stcoPayload)
        val stbl = mp4Box("stbl", stco)
        val minf = mp4Box("minf", stbl)
        val mdia = mp4Box("mdia", minf)
        val trak = mp4Box("trak", mdia)
        val moov = mp4Box("moov", trak)
        val mdat = mp4Box("mdat", mdatPayload)
        val combined = ftyp + moov + mdat
        val stcoIdx = findAscii(combined, "stco")
        ByteBuffer.wrap(combined).putInt(stcoIdx + 12, ftyp.size + moov.size + mdatHeader)
        return combined
    }

    private fun mp4Box(
        type: String,
        payload: ByteArray,
    ): ByteArray =
        ByteBuffer.allocate(8 + payload.size)
            .putInt(8 + payload.size)
            .put(type.toByteArray(Charsets.ISO_8859_1))
            .put(payload)
            .array()

    private fun buildMinimalWebm(): ByteArray {
        // Minimal EBML + Segment with 8-byte VINT size + dummy Cluster
        val ebml =
            byteArrayOf(
                0x1A,
                0x45,
                0xDF.toByte(),
                0xA3.toByte(),
                0x84.toByte(),
                0x42,
                0x86.toByte(),
                0x81.toByte(),
                0x01,
            )
        val cluster =
            byteArrayOf(
                0x1F,
                0x43,
                0xB6.toByte(),
                0x75,
                0x84.toByte(),
                0xE7.toByte(),
                0x81.toByte(),
                0x00,
                0x00,
            )
        val segSize = ByteBuffer.allocate(8).putLong(0x0100000000000000L or cluster.size.toLong()).array()
        return ebml + byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67) + segSize + cluster
    }

    private fun buildMinimalFlac(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
        out.write(0x80) // STREAMINFO + last flag
        out.write(0)
        out.write(0)
        out.write(4)
        out.write(ByteArray(4))
        out.write(byteArrayOf(0xFF.toByte(), 0xF8.toByte()))
        return out.toByteArray()
    }

    private fun buildMinimalOggOpus(): ByteArray {
        val head = "OpusHead".toByteArray() + ByteArray(11)
        val emptyTags = "OpusTags".toByteArray() + ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).array()
        val p0 = minimalOggPage(flags = 0x02, seq = 0, payload = head)
        val p1 = minimalOggPage(flags = 0x00, seq = 1, payload = emptyTags)
        return p0 + p1
    }

    private fun minimalOggPage(
        flags: Int,
        seq: Int,
        payload: ByteArray,
    ): ByteArray {
        val buf = ByteBuffer.allocate(28 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OggS".toByteArray())
        buf.put(0)
        buf.put(flags.toByte())
        buf.putLong(0L)
        buf.putInt(42)
        buf.putInt(seq)
        buf.putInt(0)
        buf.put(1)
        buf.put(payload.size.toByte())
        buf.put(payload)
        return buf.array()
    }

    private fun findAscii(
        haystack: ByteArray,
        needle: String,
    ): Int {
        val target = needle.toByteArray(Charsets.ISO_8859_1)
        for (i in 0..(haystack.size - target.size)) {
            if (target.indices.all { haystack[i + it] == target[it] }) return i
        }
        return -1
    }
}
