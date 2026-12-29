@file:Suppress("ForbiddenImport", "MagicNumber")

package com.clibeats.presentation.search

import com.clibeats.data.home.HomeFeedRepository
import com.clibeats.data.network.NetworkMonitor
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.model.CollectionKind
import com.clibeats.domain.model.HomeItem
import com.clibeats.domain.model.Playlist
import com.clibeats.domain.model.Track
import com.clibeats.domain.provider.MusicProvider
import com.clibeats.domain.provider.ProviderRegistry
import com.clibeats.domain.provider.ProviderResult
import com.clibeats.domain.repository.PlaybackRepository
import com.clibeats.domain.repository.PlaylistRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var onlineProvider: MusicProvider
    private lateinit var localProvider: MusicProvider
    private lateinit var providerRegistry: ProviderRegistry
    private lateinit var appPreferences: AppPreferences
    private lateinit var playbackRepository: PlaybackRepository
    private lateinit var viewModel: SearchViewModel
    private val autoplayEnabledFlow = MutableStateFlow(true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        onlineProvider = mock()
        localProvider = mock()
        providerRegistry = mock()
        appPreferences = mock()
        playbackRepository = mock()
        autoplayEnabledFlow.value = true

        whenever(onlineProvider.providerId).thenReturn("youtube_music")
        whenever(localProvider.providerId).thenReturn("local")
        whenever(providerRegistry.getProvider("youtube_music")).thenReturn(onlineProvider)
        whenever(providerRegistry.getProvider("local")).thenReturn(localProvider)
        whenever(providerRegistry.defaultProvider()).thenReturn(onlineProvider)
        whenever(providerRegistry.providers).thenReturn(listOf(onlineProvider, localProvider))
        whenever(appPreferences.activeProviderId).thenReturn(flowOf("youtube_music"))
        whenever(appPreferences.autoQueueRelated).thenReturn(flowOf(false))
        whenever(appPreferences.autoplayEnabled).thenReturn(autoplayEnabledFlow)
        whenever(appPreferences.recentSearchTracks).thenReturn(flowOf(emptyList()))

        viewModel = SearchViewModel(providerRegistry, appPreferences, playbackRepository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `failed online search retries on validated handoff while keeping local results usable offline`() =
        runTest {
            val monitor = mock<NetworkMonitor>()
            val connections = MutableStateFlow(0L)
            whenever(monitor.connections).thenReturn(connections)
            val localTrack = track("local:1", "Blinding Lights", "The Weeknd", "local")
            val onlineRemix = track("yt:2", "Blinding Lights (Remix)", "The Weeknd", "youtube_music")
            whenever(localProvider.search(any(), any())).thenReturn(ProviderResult.Success(listOf(localTrack)))
            whenever(onlineProvider.search(any(), any()))
                .thenReturn(ProviderResult.Error("Offline"), ProviderResult.Success(listOf(onlineRemix)))

            val vm = SearchViewModel(providerRegistry, appPreferences, playbackRepository, network = monitor)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.searchResults.collect() }

            vm.onQueryChange("Blinding")
            testDispatcher.scheduler.runCurrent()
            // Local match shows immediately before the 300ms online debounce fires!
            val immediate = vm.searchResults.value as SearchUiState.Success
            assertThat(immediate.tracks.map { it.id }).containsExactly("local:1")
            assertThat(immediate.onlineLoading).isTrue()

            advanceTimeBy(400L)
            testDispatcher.scheduler.runCurrent()
            val offline = vm.searchResults.value as SearchUiState.Success
            assertThat(offline.tracks.map { it.id }).containsExactly("local:1")
            assertThat(offline.onlineError).isEqualTo("Offline")

            // Connectivity returns -> online remix merges automatically underneath local track
            connections.value++
            testDispatcher.scheduler.runCurrent()
            val recovered = vm.searchResults.value as SearchUiState.Success
            assertThat(recovered.tracks.map { it.id }).containsExactly("local:1", "yt:2").inOrder()
            assertThat(recovered.onlineError).isNull()

            // Further connectivity updates do not re-fetch completed online search
            connections.value++
            testDispatcher.scheduler.runCurrent()
            verify(onlineProvider, times(2)).search(any(), any())
        }

    @Test
    fun `initial state is Idle and single char query stays Idle`() =
        runTest {
            assertThat(viewModel.searchResults.value).isEqualTo(SearchUiState.Idle)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.searchResults.collect()
            }
            viewModel.onQueryChange("a")
            advanceTimeBy(500L)
            assertThat(viewModel.searchResults.value).isEqualTo(SearchUiState.Idle)
        }

    @Test
    fun `clearQuery resets query and returns to Idle`() =
        runTest {
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.searchResults.collect()
            }
            whenever(localProvider.search(any(), any())).thenReturn(ProviderResult.Success(emptyList()))
            whenever(onlineProvider.search(any(), any())).thenReturn(ProviderResult.Success(emptyList()))

            viewModel.onQueryChange("test")
            advanceTimeBy(400L)
            testDispatcher.scheduler.runCurrent()
            assertThat(viewModel.searchResults.value).isInstanceOf(SearchUiState.Success::class.java)

            viewModel.clearQuery()
            advanceTimeBy(400L)
            testDispatcher.scheduler.runCurrent()
            assertThat(viewModel.query.value).isEmpty()
            assertThat(viewModel.searchResults.value).isEqualTo(SearchUiState.Idle)
        }

    @Test
    fun `online only matches appear directly and error state shows when both local empty and online fails`() =
        runTest {
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.searchResults.collect()
            }
            val onlineTrack = track("yt:w", "Wonderwall", "Oasis", "youtube_music")
            whenever(localProvider.search(any(), any())).thenReturn(ProviderResult.Success(emptyList()))
            whenever(onlineProvider.search(any(), any())).thenReturn(ProviderResult.Success(listOf(onlineTrack)))

            viewModel.onQueryChange("Wonderwall")
            advanceTimeBy(400L)
            testDispatcher.scheduler.runCurrent()
            val success = viewModel.searchResults.value as SearchUiState.Success
            assertThat(success.tracks).containsExactly(onlineTrack)

            whenever(onlineProvider.search(any(), any())).thenReturn(ProviderResult.Error("Search failed"))
            viewModel.onQueryChange("broken query")
            advanceTimeBy(400L)
            testDispatcher.scheduler.runCurrent()
            assertThat(viewModel.searchResults.value).isEqualTo(SearchUiState.Error("Search failed"))
        }

    @Test
    fun `rapid typing cancels obsolete online requests and never lets stale results replace newer query`() =
        runTest {
            val firstGate = CompletableDeferred<ProviderResult<List<Track>>>()
            val trackFirst = track("yt:old", "Old Song", "Artist", "youtube_music")
            val trackSecond = track("yt:new", "New Song", "Artist", "youtube_music")
            val suspendingOnline =
                object : MusicProvider {
                    override val providerId = "youtube_music"
                    override val displayName = "YouTube Music"

                    override suspend fun search(
                        query: String,
                        limit: Int,
                    ): ProviderResult<List<Track>> =
                        if (query == "old") {
                            firstGate.await()
                        } else {
                            ProviderResult.Success(listOf(trackSecond))
                        }

                    override suspend fun trending(limit: Int) = ProviderResult.Success(emptyList<Track>())

                    override suspend fun getTrack(trackId: String) = ProviderResult.Error("unused")

                    override suspend fun stream(trackId: String) = ProviderResult.Error("unused")

                    override suspend fun playlists() = ProviderResult.Success(emptyList<Playlist>())

                    override suspend fun queue() = ProviderResult.Success(emptyList<Track>())
                }
            val registry =
                object : ProviderRegistry {
                    override val providers = listOf(suspendingOnline, localProvider)

                    override fun getProvider(id: String) = providers.firstOrNull { it.providerId == id }

                    override fun defaultProvider() = suspendingOnline
                }
            whenever(localProvider.search(any(), any())).thenReturn(ProviderResult.Success(emptyList()))

            val vm = SearchViewModel(registry, appPreferences, playbackRepository)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.searchResults.collect() }

            vm.onQueryChange("old")
            advanceTimeBy(350L)
            testDispatcher.scheduler.runCurrent()

            // User changes query while "old" is still in flight
            vm.onQueryChange("new")
            advanceTimeBy(350L)
            testDispatcher.scheduler.runCurrent()

            // Even if old completes late, UI shows only "new"
            firstGate.complete(ProviderResult.Success(listOf(trackFirst)))
            testDispatcher.scheduler.runCurrent()

            val state = vm.searchResults.value as SearchUiState.Success
            assertThat(state.tracks).containsExactly(trackSecond)
        }

    @Test
    fun `playlists default collapsed per query and preserve expansion across opening and closing a playlist`() =
        runTest {
            val playlistRepo = mock<PlaylistRepository>()
            val homeRepo = mock<HomeFeedRepository>()
            val localP = Playlist("lp1", "Blinding Hits", null, null, 3, isOwned = true, providerId = "local")
            val onlineP = HomeItem.Collection("VL1", "Blinding Mix", "YouTube", null, CollectionKind.PLAYLIST)
            whenever(playlistRepo.getAllPlaylistsAsFlow()).thenReturn(flowOf(listOf(localP)))
            whenever(playlistRepo.getPlaylistCoversAsFlow()).thenReturn(flowOf(emptyMap()))
            whenever(playlistRepo.getSongsForPlaylistAsFlow("lp1")).thenReturn(flowOf(emptyList()))
            whenever(homeRepo.searchPlaylists("blinding")).thenReturn(listOf(onlineP))
            whenever(localProvider.search(any(), any())).thenReturn(ProviderResult.Success(emptyList()))
            whenever(onlineProvider.search(any(), any())).thenReturn(ProviderResult.Success(emptyList()))

            val vm =
                SearchViewModel(
                    providerRegistry = providerRegistry,
                    appPreferences = appPreferences,
                    playbackRepository = playbackRepository,
                    homeFeedRepository = homeRepo,
                    playlistRepository = playlistRepo,
                )
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.playlistResults.collect() }

            vm.onQueryChange("blinding")
            advanceTimeBy(400L)
            testDispatcher.scheduler.runCurrent()

            assertThat(vm.playlistResults.value.map { it.title })
                .containsExactly("Blinding Hits", "Blinding Mix")
                .inOrder()
            assertThat(vm.playlistsExpanded.value).isFalse()

            // Expand, open a local playlist, return -> expansion state preserved!
            vm.togglePlaylistsExpanded()
            assertThat(vm.playlistsExpanded.value).isTrue()
            vm.openPlaylist(vm.playlistResults.value.first())
            testDispatcher.scheduler.runCurrent()
            assertThat(vm.opened.value?.title).isEqualTo("Blinding Hits")
            vm.closePlaylist()
            assertThat(vm.opened.value).isNull()
            assertThat(vm.playlistsExpanded.value).isTrue()

            // New query resets playlist section back to collapsed
            vm.onQueryChange("starboy")
            assertThat(vm.playlistsExpanded.value).isFalse()
        }

    @Test
    fun `selecting local or online version of identical recording plays that exact provider`() =
        runTest {
            val localCopy = track("local:bl", "Blinding Lights", "The Weeknd", "local")
            val onlineCopy = track("yt:bl", "Blinding Lights", "The Weeknd", "youtube_music")
            whenever(localProvider.search(any(), any())).thenReturn(ProviderResult.Success(listOf(localCopy)))
            whenever(onlineProvider.search(any(), any())).thenReturn(ProviderResult.Success(listOf(onlineCopy)))

            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.searchResults.collect() }

            viewModel.onQueryChange("Blinding Lights")
            advanceTimeBy(400L)
            testDispatcher.scheduler.runCurrent()

            val tracks = (viewModel.searchResults.value as SearchUiState.Success).tracks
            assertThat(tracks).containsExactly(localCopy, onlineCopy).inOrder()

            // Selecting local row plays the local track
            viewModel.onPlay(tracks, 0)
            testDispatcher.scheduler.advanceUntilIdle()
            verify(playbackRepository).playFrom(listOf(localCopy), 0, "Search")

            // Selecting online row plays the online track even when identical local copy exists
            viewModel.onPlay(tracks, 1)
            testDispatcher.scheduler.advanceUntilIdle()
            verify(playbackRepository).playFrom(listOf(onlineCopy), 0, "Search")
        }

    @Test
    fun `picking a result adds to recent searches and mixed queue playback preserves order and source`() =
        runTest {
            val localTrack = track("local:1", "Song 1", "Artist", "local")
            val onlineTrack = track("yt:2", "Song 2", "Artist", "youtube_music")
            viewModel.rememberPick(localTrack)
            testDispatcher.scheduler.advanceUntilIdle()
            verify(appPreferences, times(1)).addRecentSearchTrack(localTrack)

            // Autoplay on -> single tapped track with Search source
            viewModel.onPlay(listOf(localTrack, onlineTrack), 1)
            testDispatcher.scheduler.advanceUntilIdle()
            verify(playbackRepository).playFrom(listOf(onlineTrack), 0, "Search")

            // Autoplay off -> full mixed local+online queue starting at tapped index
            autoplayEnabledFlow.value = false
            testDispatcher.scheduler.advanceUntilIdle()
            viewModel.onPlay(listOf(localTrack, onlineTrack), 0)
            testDispatcher.scheduler.advanceUntilIdle()
            verify(playbackRepository).playFrom(listOf(localTrack, onlineTrack), 0, "Search")
        }

    private fun track(
        id: String,
        title: String,
        artist: String,
        providerId: String,
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album",
        durationMs = 200_000L,
        artworkUrl = null,
        streamUrl = null,
        providerId = providerId,
    )
}
