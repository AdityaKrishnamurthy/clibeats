@file:Suppress("ForbiddenImport", "ktlint:standard:function-naming", "TooManyFunctions", "ReturnCount")

package com.clibeats.presentation.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clibeats.data.home.HomeFeedRepository
import com.clibeats.data.network.NetworkMonitor
import com.clibeats.data.network.recoverOnConnection
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.model.HomeItem
import com.clibeats.domain.model.Track
import com.clibeats.domain.provider.MusicProvider
import com.clibeats.domain.provider.ProviderRegistry
import com.clibeats.domain.provider.ProviderResult
import com.clibeats.domain.repository.PlaybackRepository
import com.clibeats.domain.repository.PlaylistRepository
import com.clibeats.playback.StreamResolver
import com.clibeats.presentation.component.Notices
import com.clibeats.presentation.component.addSongs
import com.clibeats.presentation.home.OpenedCollection
import com.clibeats.presentation.home.loadCollection
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val ONLINE_DEBOUNCE_MS = 300L
private const val MIN_QUERY_LENGTH = 2
private const val WARM_TRACKS_COUNT = 8

private data class LocalTrackSnapshot(
    val query: String,
    val tracks: List<Track>,
    val done: Boolean,
)

private data class OnlineTrackSnapshot(
    val query: String,
    val tracks: List<Track> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

@Suppress("LongParameterList")
@HiltViewModel
class SearchViewModel
    @Inject
    constructor(
        private val providerRegistry: ProviderRegistry,
        private val appPreferences: AppPreferences,
        private val playbackRepository: PlaybackRepository,
        private val streamResolver: StreamResolver? = null,
        private val homeFeedRepository: HomeFeedRepository? = null,
        private val playlistRepository: PlaylistRepository? = null,
        private val notices: Notices = Notices(),
        private val network: NetworkMonitor? = null,
    ) : ViewModel() {
        private val retries = MutableStateFlow(0)

        fun retrySearch() {
            retries.value++
        }

        private val _query = MutableStateFlow("")
        val query: StateFlow<String> = _query.asStateFlow()

        private val _playlistsExpanded = MutableStateFlow(false)

        /** Collapsed by default for each new search query; preserved when returning from an opened playlist. */
        val playlistsExpanded: StateFlow<Boolean> = _playlistsExpanded.asStateFlow()

        fun togglePlaylistsExpanded() {
            _playlistsExpanded.value = !_playlistsExpanded.value
        }

        private val localProvider: MusicProvider? =
            providerRegistry.providers.firstOrNull { it.providerId == UnifiedSearchMerger.LOCAL_PROVIDER_ID }

        private val onlineProvider: MusicProvider? =
            providerRegistry.providers.firstOrNull { it.providerId == ProviderRegistry.DEFAULT_PROVIDER_ID }
                ?: providerRegistry.providers.firstOrNull { it.providerId != UnifiedSearchMerger.LOCAL_PROVIDER_ID }
                ?: providerRegistry.defaultProvider()
                    .takeUnless { it.providerId == UnifiedSearchMerger.LOCAL_PROVIDER_ID }

        private val autoplayEnabled: StateFlow<Boolean> =
            appPreferences.autoplayEnabled
                .stateIn(viewModelScope, SharingStarted.Eagerly, true)

        /** Plays the tapped result from the unified list with the rest queued after it when autoplay is off. */
        fun onPlay(
            tracks: List<Track>,
            index: Int,
        ) {
            if (index !in tracks.indices) return
            val picked = tracks[index]
            if (autoplayEnabled.value) {
                playbackRepository.playFrom(listOf(picked), 0, SOURCE)
            } else {
                playbackRepository.playFrom(tracks, index, SOURCE)
            }
            viewModelScope.launch { appPreferences.addRecentSearchTrack(picked) }
        }

        private val trimmedQuery: Flow<String> =
            _query.map { it.trim() }.distinctUntilChanged()

        @Suppress("OPT_IN_USAGE")
        private val localTrackSearch: Flow<LocalTrackSnapshot> =
            combine(trimmedQuery, retries) { q, _ -> q }
                .flatMapLatest { q ->
                    if (q.length < MIN_QUERY_LENGTH) {
                        flowOf(LocalTrackSnapshot(q, emptyList(), done = true))
                    } else if (localProvider == null) {
                        flowOf(LocalTrackSnapshot(q, emptyList(), done = true))
                    } else {
                        flow {
                            val found =
                                when (val result = localProvider.search(q)) {
                                    is ProviderResult.Success -> result.data
                                    else -> emptyList()
                                }
                            emit(LocalTrackSnapshot(q, found, done = true))
                        }
                    }
                }

        @Suppress("OPT_IN_USAGE")
        private val onlineTrackSearch: Flow<OnlineTrackSnapshot> =
            trimmedQuery
                .debounce(ONLINE_DEBOUNCE_MS)
                .distinctUntilChanged()
                .combine(retries) { q, _ -> q }
                .flatMapLatest { q ->
                    val provider = onlineProvider
                    if (q.length < MIN_QUERY_LENGTH || provider == null) {
                        flowOf(OnlineTrackSnapshot(q))
                    } else {
                        channelFlow {
                            recoverOnConnection(
                                network?.connections,
                                { send(OnlineTrackSnapshot(q, error = "Search unavailable")) },
                            ) {
                                send(OnlineTrackSnapshot(q, loading = true))
                                when (val result = provider.search(q)) {
                                    is ProviderResult.Success -> {
                                        send(OnlineTrackSnapshot(q, tracks = result.data))
                                        launch { streamResolver?.warmTracks(result.data, WARM_TRACKS_COUNT) }
                                        true
                                    }
                                    else -> {
                                        val error = result as? ProviderResult.Error
                                        send(OnlineTrackSnapshot(q, error = error?.message ?: "Search unavailable"))
                                        false
                                    }
                                }
                            }
                        }
                    }
                }.onStart { emit(OnlineTrackSnapshot("")) }

        val searchResults: StateFlow<SearchUiState> =
            combine(trimmedQuery, localTrackSearch, onlineTrackSearch) { q, local, online ->
                buildUnifiedState(q, local, online)
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = SearchUiState.Idle,
            )

        private fun buildUnifiedState(
            query: String,
            local: LocalTrackSnapshot,
            online: OnlineTrackSnapshot,
        ): SearchUiState {
            if (query.length < MIN_QUERY_LENGTH) return SearchUiState.Idle
            val localMatches = if (local.query == query) local.tracks else emptyList()
            val localReady = local.query == query && local.done
            val onlineMatchesQuery = online.query == query
            val onlineTracks = if (onlineMatchesQuery) online.tracks else emptyList()
            val onlineLoading = onlineProvider != null && (!onlineMatchesQuery || online.loading)
            val onlineError = if (onlineMatchesQuery) online.error else null

            val merged = UnifiedSearchMerger.mergeTracks(query, localMatches, onlineTracks)
            return when {
                merged.isNotEmpty() ->
                    SearchUiState.Success(
                        tracks = merged,
                        onlineLoading = onlineLoading,
                        onlineError = onlineError,
                    )
                onlineLoading || !localReady -> SearchUiState.Loading
                onlineError != null -> SearchUiState.Error(onlineError)
                else -> SearchUiState.Success(emptyList())
            }
        }

        fun onQueryChange(query: String) {
            if (query.trim() != _query.value.trim()) {
                _playlistsExpanded.value = false
            }
            _query.value = query
        }

        fun clearQuery() {
            _playlistsExpanded.value = false
            _query.value = ""
        }

        fun rememberPick(track: Track) {
            viewModelScope.launch { appPreferences.addRecentSearchTrack(track) }
        }

        val recentSearches: StateFlow<List<Track>> =
            appPreferences.recentSearchTracks
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

        init {
            if (streamResolver != null) {
                viewModelScope.launch {
                    recentSearches.collect { recent ->
                        if (recent.isNotEmpty()) {
                            streamResolver.warmTracks(recent, WARM_RECENT_COUNT)
                        }
                    }
                }
            }
        }

        fun clearRecentSearches() {
            viewModelScope.launch {
                notices.confirm("Search history cleared") { appPreferences.clearRecentSearchTracks() }
            }
        }

        fun onPlayRecent(
            tracks: List<Track>,
            index: Int,
        ) = onPlay(tracks, index)

        private val localPlaylistMatches: Flow<Pair<String, List<HomeItem.Collection>>> =
            combine(
                trimmedQuery,
                playlistRepository?.getAllPlaylistsAsFlow() ?: flowOf(emptyList()),
                playlistRepository?.getPlaylistCoversAsFlow() ?: flowOf(emptyMap()),
            ) { q, playlists, covers ->
                q to UnifiedSearchMerger.filterLocalPlaylists(q, playlists, covers)
            }

        @Suppress("OPT_IN_USAGE")
        private val onlinePlaylistMatches: Flow<Pair<String, List<HomeItem.Collection>>> =
            trimmedQuery
                .debounce(ONLINE_DEBOUNCE_MS)
                .distinctUntilChanged()
                .combine(retries) { q, _ -> q }
                .flatMapLatest { q ->
                    val repo = homeFeedRepository
                    if (q.length < MIN_QUERY_LENGTH || repo == null) {
                        flowOf(q to emptyList<HomeItem.Collection>())
                    } else {
                        channelFlow<Pair<String, List<HomeItem.Collection>>> {
                            send(q to emptyList())
                            recoverOnConnection(network?.connections, {}) {
                                val results = repo.searchPlaylists(q)
                                send(q to results.orEmpty())
                                results != null
                            }
                        }
                    }
                }.onStart { emit("" to emptyList()) }

        /** Combined matching local and online playlists (collapsed by default in the UI). */
        val playlistResults: StateFlow<List<HomeItem.Collection>> =
            combine(trimmedQuery, localPlaylistMatches, onlinePlaylistMatches) { q, local, online ->
                if (q.length < MIN_QUERY_LENGTH) {
                    emptyList()
                } else {
                    val localList = if (local.first == q) local.second else emptyList()
                    val onlineList = if (online.first == q) online.second else emptyList()
                    UnifiedSearchMerger.mergePlaylists(localList, onlineList)
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

        private val _opened = MutableStateFlow<OpenedCollection?>(null)
        val opened: StateFlow<OpenedCollection?> = _opened.asStateFlow()
        private var openJob: Job? = null

        fun openPlaylist(item: HomeItem.Collection) {
            openJob?.cancel()
            if (item.browseId.startsWith(UnifiedSearchMerger.LOCAL_PLAYLIST_PREFIX)) {
                val id = item.browseId.removePrefix(UnifiedSearchMerger.LOCAL_PLAYLIST_PREFIX)
                val repo = playlistRepository ?: return
                openJob =
                    viewModelScope.launch {
                        val tracks =
                            runCatching { repo.getSongsForPlaylistAsFlow(id).first() }.getOrDefault(emptyList())
                        _opened.value = OpenedCollection(item, tracks = tracks, title = item.title)
                    }
                return
            }
            val repo = homeFeedRepository ?: return
            openJob =
                _opened.loadCollection(viewModelScope, repo, network, item) {
                    streamResolver?.warmTracks(it, WARM_RECENT_COUNT)
                }
        }

        fun closePlaylist() {
            openJob?.cancel()
            _opened.value = null
        }

        fun playCollection(
            tracks: List<Track>,
            index: Int,
            source: String,
        ) {
            if (tracks.isNotEmpty()) playbackRepository.playFrom(tracks, index, source)
        }

        fun saveCollection(
            name: String,
            tracks: List<Track>,
        ) {
            val repo = playlistRepository ?: return
            viewModelScope.launch { notices.addSongs(repo, tracks, newName = name) }
        }

        private companion object {
            const val SOURCE = "Search"
            const val WARM_RECENT_COUNT = 5
        }
    }
