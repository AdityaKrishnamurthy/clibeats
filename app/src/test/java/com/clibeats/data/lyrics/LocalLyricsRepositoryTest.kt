@file:Suppress("ForbiddenImport")

package com.clibeats.data.lyrics

import app.cash.paparazzi.Paparazzi
import com.clibeats.data.download.AudioExportMetadata
import com.clibeats.data.download.AudioTagWriter
import com.clibeats.data.download.DownloadExporter
import com.clibeats.data.download.OpusExport
import com.clibeats.domain.model.LyricLine
import com.clibeats.domain.model.LyricWord
import com.clibeats.domain.model.Lyrics
import com.clibeats.domain.model.Track
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalLyricsRepositoryTest {
    @get:Rule
    val paparazzi = Paparazzi()

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `scan refreshes lyrics embedded in an Opus export at the same path`() =
        runTest {
            val webm = requireNotNull(javaClass.getResourceAsStream("/audio/tone_opus.webm")).use { it.readBytes() }
            val opus = requireNotNull(OpusExport.toOgg(webm))
            val file = temp.newFile("song.opus").apply { writeBytes(opus) }
            temp.newFile("song.lrc").writeText("[00:01.23]External sidecar")
            val track = Track("local:song", "Song", "Artist", "Album", 0, null, file.path, "local")
            val repository = LocalLyricsRepository(paparazzi.context)
            assertThat(repository.lyricsFor(track)).isNull()

            val line = LyricLine(1_230, 1_800, "Café", listOf(LyricWord("Café", 1_230, 1_800)))
            val (plain, timed) = DownloadExporter.formatExportLyrics(Lyrics.Synced(listOf(line)))
            val metadata = AudioExportMetadata("Song", "Artist", lyrics = timed, unsyncedLyrics = plain)
            val originalTimestamp = file.lastModified()
            file.writeBytes(requireNotNull(AudioTagWriter.writeBytes(opus, file.name, metadata)))
            assertThat(file.setLastModified(originalTimestamp)).isTrue()

            repository.onScanCompleted()
            assertThat((repository.lyricsFor(track) as Lyrics.Synced).lines).containsExactly(line)

            file.writeBytes(opus)
            repository.onScanCompleted()
            assertThat(repository.lyricsFor(track)).isNull()
        }
}
