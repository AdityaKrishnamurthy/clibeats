@file:Suppress("ForbiddenImport")

package com.clibeats.data.download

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
        val existing = setOf("track - artist.m4a", "track - artist (2).m4a")
        val picked = DownloadExporter.uniqueFileName("Track - Artist", "m4a", existing)
        assertThat(picked).isEqualTo("Track - Artist (3).m4a")
    }

    @Test
    fun `resolveExportSpec preserves lossless flac and exports webm audio as mka`() {
        val flac = tempFolder.newFile("test.flac")
        flac.writeBytes(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte(), 0, 0))
        val flacSpec = DownloadExporter.resolveExportSpec(flac, "audio/flac")
        assertThat(flacSpec.extension).isEqualTo("flac")
        assertThat(flacSpec.mimeType).isEqualTo("audio/flac")

        val webm = tempFolder.newFile("test.webm")
        webm.writeBytes(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0))
        val webmSpec = DownloadExporter.resolveExportSpec(webm, "audio/webm")
        assertThat(webmSpec.extension).isEqualTo("mka")
        assertThat(webmSpec.mimeType).isEqualTo("audio/x-matroska")
    }
}
