@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.detail

import com.clibeats.data.network.NetworkMonitor
import com.clibeats.domain.model.Track
import com.clibeats.domain.provider.MusicProvider
import com.clibeats.domain.provider.ProviderRegistry
import com.clibeats.domain.provider.ProviderResult
import com.clibeats.domain.repository.SongRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class EntityRecoveryTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val provider = mock<MusicProvider>()
    private val songs = mock<SongRepository>()
    private val registry = mock<ProviderRegistry>()
    private val network = mock<NetworkMonitor>()
    private val changes = MutableStateFlow(0L)
    private val song = Track("one", "One", "Artist", "Album", 1000, null, null, "online")
    private lateinit var vm: EntityDetailViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        whenever(registry.getProvider("online")).thenReturn(provider)
        whenever(network.connections).thenReturn(changes)
        vm = EntityDetailViewModel(registry, songs, mock(), network = network)
    }

    @After
    fun tearDown() {
        vm.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `a stalled artist request restarts on wifi and stops retrying once loaded`() =
        runTest(dispatcher) {
            whenever(songs.getTracksByArtist("Artist")).thenReturn(emptyList())
            var attempts = 0
            whenever(provider.search(any(), any())).doSuspendableAnswer {
                if (++attempts == 1) awaitCancellation()
                ProviderResult.Success(listOf(song))
            }
            vm.loadArtist("Artist", null, "online")
            assertThat(vm.uiState.value).isEqualTo(EntityDetailUiState.Loading)
            changes.value++
            changes.value++
            assertThat((vm.uiState.value as EntityDetailUiState.Success).tracks).containsExactly(song)
            assertThat(attempts).isEqualTo(2)
        }

    @Test
    fun `album retry replaces failure and closing stops recovery`() =
        runTest(dispatcher) {
            whenever(songs.getTracksByAlbum("Album", "Artist")).thenReturn(emptyList())
            whenever(provider.search(any(), any()))
                .thenReturn(ProviderResult.Error("Offline"), ProviderResult.Success(listOf(song)))
            vm.loadAlbum("Album", "Artist", null, "online")
            assertThat(vm.uiState.value).isInstanceOf(EntityDetailUiState.Error::class.java)
            vm.retry()
            assertThat((vm.uiState.value as EntityDetailUiState.Success).tracks).containsExactly(song)
            vm.close()
            changes.value++
            assertThat((vm.uiState.value as EntityDetailUiState.Success).tracks).containsExactly(song)
        }
}
