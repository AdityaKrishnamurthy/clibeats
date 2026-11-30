@file:Suppress("ForbiddenImport")

package com.clibeats.data.download

import com.clibeats.domain.model.LyricLine
import com.clibeats.domain.model.LyricWord
import com.clibeats.domain.model.Lyrics
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadExporterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `sanitizeBaseName replaces invalid chars and formats title and artist`() {
        val name = DownloadExporter.sanitizeBaseName("Song: /Name*?", "Artist <One>")
        assertThat(name).isEqualTo("Song_ _Name_ - Artist _One_")
    }

    @Test
    fun `sanitizeBaseName omits unknown artist and handles blanks`() {
        assertThat(DownloadExporter.sanitizeBaseName("Only Title", "Unknown Artist")).isEqualTo("Only Title")
        assertThat(DownloadExporter.sanitizeBaseName("   ", "")).isEqualTo("CLIBeats_Track")
    }

    @Test
    fun `uniqueFileName appends numeric suffix on collision case-insensitively`() {
        val existing = setOf("track - artist.opus", "track - artist (2).lrc")
        assertThat(DownloadExporter.uniqueFileName("Track - Artist", existing, withLyrics = true))
            .isEqualTo("Track - Artist (3).opus")
        assertThat(DownloadExporter.uniqueFileName("Track - Artist", existing, withLyrics = false))
            .isEqualTo("Track - Artist (2).opus")
    }

    @Test
    fun `export MIME uses Android mapping with an explicit binary LRC override`() {
        val lookup = mapOf("opus" to "audio/ogg", "lrc" to "text/plain")::get
        assertThat(DownloadExporter.exportMimeType("Title.OPUS", lookup)).isEqualTo("audio/ogg")
        assertThat(DownloadExporter.exportMimeType("Title.lrc", lookup)).isEqualTo("application/octet-stream")
        assertThat(DownloadExporter.exportMimeType("Title.opus") { null }).isEqualTo("application/octet-stream")
    }

    @Test
    fun `source detection uses the container bytes and malformed WebM cannot be exported`() {
        val webm = tempFolder.newFile("test.webm")
        webm.writeBytes(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0))
        assertThat(OpusExport.sourceFormat(webm)?.extension).isEqualTo("webm")
        assertThat(OpusExport.toOgg(webm.readBytes())).isNull()
        webm.writeBytes(byteArrayOf(0, 0, 0, 0) + "ftyp".toByteArray())
        assertThat(OpusExport.sourceFormat(webm)).isNull()
    }

    @Test
    fun `credits remove trailing video labels and topic suffixes while keeping musical qualifiers`() {
        val title = " Song (feat. X) (Remix) (Live) (Acoustic) (Remastered)"
        val labels =
            "(Official Video) (oFFicial AUDIO) (Lyric Video) (Lyrics) " +
                "[Official Music Video] (Visualizer) (Audio)"
        val (cleanTitle, artist) = DownloadExporter.cleanCredits("$title $labels ", " Lead - Topic & Guest - TOPIC ")
        assertThat(cleanTitle).isEqualTo(title.trim())
        assertThat(artist).isEqualTo("Lead, Guest")
        assertThat(AudioExportMetadata.primaryAlbumArtist(artist)).isEqualTo("Lead")
        assertThat(AudioExportMetadata.normalizeAlbum(" Record ", cleanTitle)).isEqualTo("Record")
        assertThat(AudioExportMetadata.normalizeAlbum("", cleanTitle)).isEqualTo(cleanTitle)
    }

    @Test
    fun `synced lyrics produce matching plain lyrics and line timed LRC`() {
        val line = LyricLine(1_230, 1_800, "Café", listOf(LyricWord("Café", 1_230, 1_800)))
        assertThat(DownloadExporter.formatExportLyrics(Lyrics.Synced(listOf(line))))
            .isEqualTo("Café" to "[00:01.23]Café")
        assertThat(DownloadExporter.formatExportLyrics(Lyrics.Plain("Café"))).isEqualTo("Café" to null)
    }
}
