@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.component

import com.clibeats.data.download.TrackDownloadManager
import com.clibeats.domain.model.Playlist
import com.clibeats.domain.model.Track
import com.clibeats.domain.repository.LibraryRepository
import com.clibeats.domain.repository.PlaybackRepository
import com.clibeats.domain.repository.PlaylistRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class TrackActionsViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val library: LibraryRepository = mock()
    private val playback: PlaybackRepository = mock()
    private val downloadManager: TrackDownloadManager = mock()
    private val notices = Notices()
    private lateinit var viewModel: TrackActionsViewModel
    private val track = Track("1", "Title", "Artist", "Album", 180_000L, null, null, "youtube_music")

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        whenever(downloadManager.downloadedTrackIds).thenReturn(MutableStateFlow(emptySet()))
        whenever(downloadManager.downloads).thenReturn(MutableStateFlow(emptyMap()))
        whenever(downloadManager.getDownloadedTracks()).thenReturn(flowOf(emptyList()))
        whenever(library.isLiked(track.id)).thenReturn(flowOf(false))
        viewModel = TrackActionsViewModel(library, playback, downloadManager, notices)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `each action does its job and posts a confirmation`() =
        runTest(dispatcher) {
            val shown = mutableListOf<String>()
            val job = backgroundScope.launch { notices.messages.map { it.text }.toList(shown) }

            viewModel.addToQueue(track)
            viewModel.playNext(track)
            viewModel.favorite(track)
            viewModel.download(track)

            verify(playback).addToQueue(track)
            verify(playback).playNext(track)
            verify(library).addToFavorites(track)
            verify(downloadManager).downloadAll(listOf(track))
            assertThat(shown).containsExactly(
                "Added to queue",
                "Playing next",
                "Added to Favorites",
                "Download started",
            ).inOrder()
            job.cancel()
        }

    @Test
    fun `duplicate favorite never offers to undo a preexisting like`() =
        runTest(dispatcher) {
            whenever(library.isLiked(track.id)).thenReturn(flowOf(true))
            val shown = mutableListOf<Notice>()
            backgroundScope.launch { notices.messages.toList(shown) }
            viewModel.favorite(track)
            verify(library, never()).addToFavorites(track)
            assertThat(shown.single().text).isEqualTo("Already in Favorites")
            assertThat(shown.single().action).isNull()
        }

    @Test
    fun `partial playlist save retries failures only and keeps duplicates separate`() =
        runTest(dispatcher) {
            val repo = mock<PlaylistRepository>()
            val other = track.copy(id = "other")
            val failed = track.copy(id = "failed")
            whenever(repo.getPlaylistById("p")).thenReturn(Playlist("p", "Road Trip", null, null, 1, true, "local"))
            whenever(repo.addTrackToPlaylist("p", track)).thenReturn(true)
            whenever(repo.addTrackToPlaylist("p", other)).thenReturn(false)
            whenever(repo.addTrackToPlaylist("p", failed)).thenThrow(IllegalStateException()).thenReturn(true)
            val shown = mutableListOf<Notice>()
            backgroundScope.launch { notices.messages.toList(shown) }
            notices.addSongs(repo, listOf(track, other, failed), "p")
            assertThat(shown.single().text).contains("1 already added")
            assertThat(shown.single().text).contains("1 failed")
            requireNotNull(shown.single().action).invoke()
            verify(repo).addTrackToPlaylist("p", track)
            verify(repo).addTrackToPlaylist("p", other)
            verify(repo, times(2)).addTrackToPlaylist("p", failed)
            assertThat(shown.last().playlistId).isEqualTo("p")
            requireNotNull(shown.first().undoAddition).invoke()
            verify(repo).removeSongFromPlaylist("p", track.id)
            verify(repo, times(0)).removeSongFromPlaylist("p", other.id)
            verify(repo, times(0)).removeSongFromPlaylist("p", failed.id)
            requireNotNull(shown.last().undoAddition).invoke()
            verify(repo).removeSongFromPlaylist("p", failed.id)
        }

    @Test
    fun `removeDownload calls manager and posts notice`() =
        runTest(dispatcher) {
            val shown = mutableListOf<String>()
            val job = backgroundScope.launch { notices.messages.map { it.text }.toList(shown) }

            viewModel.removeDownload(track)

            verify(downloadManager).deleteDownload(track.id)
            assertThat(shown).contains("Removed download")
            job.cancel()
        }
}
