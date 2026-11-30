@file:Suppress("ForbiddenImport")

package com.clibeats.data.download

import android.content.Context
import com.clibeats.data.local.dao.DownloadedTrackDao
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File

class OpusExportTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `legacy audio remains until a valid Opus replacement is committed`() =
        runTest {
            val webm = requireNotNull(javaClass.getResourceAsStream("/audio/tone_opus.webm")).use { it.readBytes() }
            val files = folder.newFolder("files")
            val staging = folder.newFolder("staging")
            val context = mock<Context>()
            whenever(context.filesDir).thenReturn(files)
            val dao = mock<DownloadedTrackDao>()
            val store = DownloadStore(context, dao, mock())
            val original = File(store.downloadsDir, "song.m4a").apply { writeText("legacy") }
            val item = ExportableDownload("song1", "Song", "Artist", file = original, mimeType = "audio/mp4")
            val url = "https://example.com/audio"
            val fetcher = mock<DownloadStreamFetcher>()
            whenever(fetcher.resolveStreamUrl(item.toTrack(), forceRefresh = true)).thenReturn(url)
            val format = DownloadFormat("webm", "audio/webm")
            var payload = "legacy".toByteArray()
            whenever(fetcher.fetch(eq(url), any(), any(), any())).thenAnswer {
                it.getArgument<File>(1).writeBytes(payload)
                format
            }
            whenever(
                dao.replaceFile(
                    eq(item.songId),
                    eq(original.absolutePath),
                    any(),
                    eq(webm.size.toLong()),
                    eq(format.mimeType),
                ),
            ).thenReturn(0, 1)

            assertThat(OpusExport.redownload(item, staging, fetcher, store)).isNull()
            assertThat(original.readText()).isEqualTo("legacy")

            payload = webm
            assertThat(OpusExport.redownload(item, staging, fetcher, store)).isNull()
            assertThat(store.downloadsDir.listFiles()!!.toList()).containsExactly(original)

            val upgraded = requireNotNull(OpusExport.redownload(item, staging, fetcher, store))
            assertThat(upgraded.file.readBytes()).isEqualTo(webm)
            assertThat(upgraded.mimeType).isEqualTo("audio/webm")
            assertThat(original.exists()).isFalse()
            assertThat(staging.listFiles()!!.toList()).isEmpty()
        }
}
