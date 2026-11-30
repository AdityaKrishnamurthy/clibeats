@file:Suppress("ForbiddenImport")

package com.clibeats.data.scan

import android.content.ContentResolver
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import app.cash.paparazzi.Paparazzi
import com.clibeats.data.local.dao.PlaylistDao
import com.clibeats.data.local.dao.SongDao
import com.clibeats.data.local.entity.SongEntity
import com.clibeats.data.lyrics.LocalLyricsRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class LocalMusicScannerRescanTest {
    @get:Rule
    val paparazzi = Paparazzi()

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `rescan removes every deleted song when the music folder is readable and empty`() =
        runTest {
            val (scanner, songs, tree) = scannerWithEmptyFolder(rootExists = true)
            assertThat(scanner.scan(listOf(tree), force = true)).isEqualTo(0)
            assertThat(scanner.status.value).isEqualTo(ScanStatus.Done(0))
            verify(songs).deleteByIds(songIds)
        }

    @Test
    fun `an empty listing for an unavailable folder keeps its saved songs`() =
        runTest {
            val (scanner, songs, tree) = scannerWithEmptyFolder(rootExists = false)
            assertThat(scanner.scan(listOf(tree), force = true)).isEqualTo(songIds.size)
            assertThat(scanner.status.value).isInstanceOf(ScanStatus.Failed::class.java)
            verify(songs, never()).deleteByIds(any())
        }

    private suspend fun scannerWithEmptyFolder(rootExists: Boolean): Triple<LocalMusicScanner, SongDao, Uri> {
        val context = mock<Context>()
        val resolver = mock<ContentResolver>()
        whenever(context.filesDir).thenReturn(temp.root)
        whenever(context.contentResolver).thenReturn(resolver)
        val tree = DocumentsContract.buildTreeDocumentUri("test.storage", "Music")
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, "Music")
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, "Music")
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val empty = MatrixCursor(columns)
        val folder =
            MatrixCursor(arrayOf(Document.COLUMN_MIME_TYPE)).apply {
                if (rootExists) addRow(arrayOf(Document.MIME_TYPE_DIR))
            }
        whenever(resolver.query(eq(children), any(), eq(null), eq(null), eq(null))).thenReturn(empty)
        whenever(resolver.query(eq(root), any(), eq(null), eq(null), eq(null))).thenReturn(folder)

        val songs = mock<SongDao>()
        val playlists = mock<PlaylistDao>()
        whenever(songs.getLocalSongs()).thenReturn(
            songIds.map { SongEntity(it, "Song", "Artist", "Album", 1_000, null, null, "local") },
        )
        whenever(playlists.getLocalFilePlaylistIds()).thenReturn(emptyList())
        return Triple(LocalMusicScanner(context, songs, playlists, LocalLyricsRepository(context)), songs, tree)
    }

    private companion object {
        val songIds = (1..28).map { "local:Music/song$it.opus" }
    }
}
