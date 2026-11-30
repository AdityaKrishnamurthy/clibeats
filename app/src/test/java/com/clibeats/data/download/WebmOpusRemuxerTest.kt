package com.clibeats.data.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Opus in WebM becomes a standard Ogg Opus file with the same audio packets. */
class WebmOpusRemuxerTest {
    private fun resource(name: String): ByteArray =
        requireNotNull(javaClass.classLoader?.getResourceAsStream("audio/$name")).use { it.readBytes() }

    @Test
    fun opusWebmBecomesOggOpus() {
        val ogg = requireNotNull(WebmOpusRemuxer.remux(resource("tone_opus.webm")))
        assertEquals("OggS", String(ogg, 0, 4, Charsets.ISO_8859_1))
        // First page: OpusHead; second: OpusTags.
        assertTrue(String(ogg, 28, 8, Charsets.ISO_8859_1) == "OpusHead")
        assertTrue(ogg.indexOf("OpusTags") > 0)
        // Optional: a larger file to check by ear / with ffmpeg (CLIBEATS_REMUX_IN / _OUT).
        System.getenv("CLIBEATS_REMUX_IN")?.let { input ->
            val out = requireNotNull(WebmOpusRemuxer.remux(File(input).readBytes()))
            val cover = System.getenv("CLIBEATS_REMUX_COVER")?.let { File(it).readBytes() }
            val tagged =
                requireNotNull(
                    AudioTagWriter.writeBytes(
                        out,
                        "song.opus",
                        AudioExportMetadata(
                            title = "Test Song",
                            artist = "Test Artist",
                            album = "Test Album",
                            albumArtist = "Test Artist",
                            lyrics = "[00:01.00] first line",
                            coverArt = cover,
                            coverMimeType = cover?.let { "image/jpeg" },
                            unsyncedLyrics = "first line",
                        ),
                    ),
                )
            File(System.getenv("CLIBEATS_REMUX_OUT") ?: "$input.opus").writeBytes(tagged)
        }
    }

    @Test
    fun tagsCanBeWrittenIntoTheResult() {
        val ogg = WebmOpusRemuxer.remux(resource("tone_opus.webm"))!!
        val tagged =
            AudioTagWriter.writeBytes(
                ogg,
                "song.opus",
                AudioExportMetadata(title = "Song", artist = "Artist", album = "Album"),
            )
        assertNotNull(tagged)
        val text = String(tagged!!, Charsets.ISO_8859_1)
        assertTrue(text.contains("TITLE=Song"))
        assertTrue(text.contains("ARTIST=Artist"))
    }

    @Test
    fun somethingElseIsLeftAlone() {
        assertNull(WebmOpusRemuxer.remux(ByteArray(64)))
        assertNull(WebmOpusRemuxer.remux(resource("tone.opus")))
    }

    @Test
    fun packetLengthsFollowTheTocByte() {
        // CELT 20 ms, one frame: 960 samples; SILK 60 ms, two frames: 5760.
        assertEquals(960, WebmOpusRemuxer.samplesIn(byteArrayOf((31 shl 3).toByte())))
        assertEquals(5760, WebmOpusRemuxer.samplesIn(byteArrayOf(((3 shl 3) or 1).toByte())))
    }

    @Test
    fun taggingKeepsEveryPagesTiming() {
        val ogg = WebmOpusRemuxer.remux(resource("tone_opus.webm"))!!
        val tagged = AudioTagWriter.writeBytes(ogg, "song.opus", AudioExportMetadata(title = "Song", artist = "A"))!!
        // The last page's granule (total samples) is unchanged by tagging.
        assertEquals(lastGranule(ogg), lastGranule(tagged))
        assertTrue(lastGranule(tagged) > 0)
    }

    @Test
    fun retaggingKeepsTheOpusHeadAndAudioGranulesAndWritesEachTagOnce() {
        val original = requireNotNull(WebmOpusRemuxer.remux(resource("tone_opus.webm")))
        val jpeg = resource("export_cover.jpg")
        val lrc = "[00:01.00]Café\n".repeat(5_000).trimEnd()
        val metadata =
            AudioExportMetadata(
                title = "Song",
                artist = "Lead, Guest",
                album = "Album",
                albumArtist = "Lead",
                lyrics = lrc,
                coverArt = jpeg,
                unsyncedLyrics = "Café",
            )

        fun write(
            bytes: ByteArray,
            tags: AudioExportMetadata,
        ): ByteArray = requireNotNull(AudioTagWriter.writeBytes(bytes, "song.opus", tags))
        val first = write(original, metadata.copy(lyrics = "old lyrics"))
        val tagged = write(first, metadata)
        val originalPages = oggPages(original)
        val taggedPages = oggPages(tagged)
        assertTrue(taggedPages.first().contentEquals(originalPages.first()))
        val commentPages = taggedPages.drop(1).takeWhile { granule(it) <= 0L }
        assertTrue(commentPages.size > 1)
        assertTrue(commentPages.dropLast(1).all { granule(it) == -1L })
        assertEquals(0L, granule(commentPages.last()))
        assertEquals(originalPages.drop(2).map(::granule), taggedPages.drop(1 + commentPages.size).map(::granule))

        val comments = commentsOf(commentPages)
        assertEquals(
            listOf(
                "TITLE=Song",
                "ARTIST=Lead, Guest",
                "ALBUM=Album",
                "ALBUMARTIST=Lead",
                "LYRICS=$lrc",
                "UNSYNCEDLYRICS=Café",
            ),
            comments.filterNot { it.startsWith("METADATA_BLOCK_PICTURE=") },
        )
        val picture = comments.single { it.startsWith("METADATA_BLOCK_PICTURE=") }.substringAfter('=')
        val pictureBlock = ByteBuffer.wrap(Base64.getDecoder().decode(picture))
        assertEquals(3, pictureBlock.int)
        val mime = ByteArray(pictureBlock.int).also(pictureBlock::get).toString(Charsets.US_ASCII)
        assertEquals("image/jpeg", mime)
        assertEquals(listOf(0, 32, 32, 24, 0, jpeg.size), List(6) { pictureBlock.int })
        assertTrue(ByteArray(pictureBlock.remaining()).also(pictureBlock::get).contentEquals(jpeg))

        val noExtras = write(tagged, metadata.copy(lyrics = null, unsyncedLyrics = null, coverArt = null))
        val remaining = commentsOf(oggPages(noExtras).drop(1).take(1))
        assertEquals(listOf("TITLE=Song", "ARTIST=Lead, Guest", "ALBUM=Album", "ALBUMARTIST=Lead"), remaining)
    }

    private fun commentsOf(pages: List<ByteArray>): List<String> {
        val payload = ByteArrayOutputStream()
        for (page in pages) {
            val start = 27 + (page[26].toInt() and 0xFF)
            payload.write(page, start, page.size - start)
        }
        val reader = ByteBuffer.wrap(payload.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)

        fun readText(): String = ByteArray(reader.int).also(reader::get).toString(Charsets.UTF_8)
        reader.position(8)
        assertEquals("CLIBeats", readText())
        return List(reader.int) { readText() }
    }

    private fun granule(page: ByteArray): Long = ByteBuffer.wrap(page, 6, 8).order(ByteOrder.LITTLE_ENDIAN).long

    private fun oggPages(ogg: ByteArray): List<ByteArray> =
        buildList {
            var start = 0
            while (start < ogg.size) {
                val segments = ogg[start + 26].toInt() and 0xFF
                val payload = (0 until segments).sumOf { ogg[start + 27 + it].toInt() and 0xFF }
                val end = start + 27 + segments + payload
                add(ogg.copyOfRange(start, end))
                start = end
            }
        }

    private fun lastGranule(ogg: ByteArray): Long {
        var at = 0
        var granule = -1L
        while (at + 27 <= ogg.size) {
            granule = java.nio.ByteBuffer.wrap(ogg, at + 6, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
            val segments = ogg[at + 26].toInt() and 0xFF
            var size = 0
            for (i in 0 until segments) size += ogg[at + 27 + i].toInt() and 0xFF
            at += 27 + segments + size
        }
        return granule
    }

    private fun ByteArray.indexOf(text: String): Int = String(this, Charsets.ISO_8859_1).indexOf(text)
}
