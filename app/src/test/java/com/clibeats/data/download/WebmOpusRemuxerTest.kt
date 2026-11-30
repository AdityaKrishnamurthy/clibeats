package com.clibeats.data.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
                AudioTagWriter.writeBytes(
                    out,
                    "song.opus",
                    AudioExportMetadata(
                        title = "Test Song",
                        artist = "Test Artist",
                        album = "Test Album",
                        lyrics = "[00:01.00] first line",
                        coverArt = cover,
                        coverMimeType = cover?.let { "image/jpeg" },
                    ),
                ) ?: out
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
