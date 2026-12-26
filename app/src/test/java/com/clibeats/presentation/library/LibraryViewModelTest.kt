package com.clibeats.presentation.library

import com.clibeats.domain.model.Track
import com.clibeats.domain.repository.PlaybackRepository
import com.clibeats.domain.repository.SongRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var songRepository: SongRepository
    private lateinit var playbackRepository: PlaybackRepository
    private lateinit var viewModel: LibraryViewModel

    private val fakeOnlineTracksFlow = MutableStateFlow<List<Track>>(emptyList())
    private val fakeLocalTracksFlow = MutableStateFlow<List<Track>>(emptyList())

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        songRepository = mock()
        playbackRepository = mock()
        whenever(songRepository.getPlayedOnlineTracksAsFlow()).thenReturn(fakeOnlineTracksFlow)
        whenever(songRepository.getLocalTracksAsFlow()).thenReturn(fakeLocalTracksFlow)
        viewModel = LibraryViewModel(songRepository, playbackRepository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `uiState is Empty when no tracks in repository`() =
        runTest {
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiState.collect {}
            }
            fakeOnlineTracksFlow.value = emptyList()
            fakeLocalTracksFlow.value = emptyList()
            testDispatcher.scheduler.runCurrent()

            assertThat(viewModel.uiState.value).isEqualTo(LibraryUiState.Empty)
        }

    @Test
    fun `uiState merges online and local tracks into unified artists and albums`() =
        runTest {
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiState.collect {}
            }
            val online = Track("1", "Online Song", "Artist A", "Album X", 180000L, null, null, "yt_music")
            val local = Track("2", "Local Song", "Artist A", "Album X", 200000L, null, null, "local")
            fakeOnlineTracksFlow.value = listOf(online)
            fakeLocalTracksFlow.value = listOf(local)
            testDispatcher.scheduler.runCurrent()

            assertThat(viewModel.uiState.value).isInstanceOf(LibraryUiState.Success::class.java)
            val success = viewModel.uiState.value as LibraryUiState.Success
            assertThat(success.tracks).hasSize(2)
            assertThat(success.artists).hasSize(1)
            assertThat(success.artists[0].name).isEqualTo("Artist A")
            assertThat(success.artists[0].trackCount).isEqualTo(2)
            assertThat(success.albums).hasSize(1)
            assertThat(success.albums[0].trackCount).isEqualTo(2)

            viewModel.setSourceFilter(LibrarySourceFilter.LOCAL)
            testDispatcher.scheduler.runCurrent()
            val localOnly = viewModel.uiState.value as LibraryUiState.Success
            assertThat(localOnly.tracks).containsExactly(local)
        }

    @Test
    fun `onTrackClick starts a fresh radio from the tapped track when autoplay is on`() =
        runTest {
            val t1 = Track("1", "Song 1", "Artist A", "Album X", 180000L, null, null, "local")
            val t2 = Track("2", "Song 2", "Artist A", "Album Y", 200000L, null, null, "local")

            viewModel.onTrackClick(t2, listOf(t1, t2), 1)
            testDispatcher.scheduler.runCurrent()

            verify(playbackRepository).playFrom(listOf(t2), 0, "Library")
        }
}
