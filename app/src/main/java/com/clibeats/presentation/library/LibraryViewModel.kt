@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.model.Track
import com.clibeats.domain.repository.HistoryRepository
import com.clibeats.domain.repository.PlaybackRepository
import com.clibeats.domain.repository.SongRepository
import com.clibeats.presentation.component.Notices
import com.clibeats.presentation.playlist.PlaylistViewMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Library sections, in the order of the switch at the top. Artists and Albums unify online played songs and
 * local device music into a single directory instead of duplicating them across separate Online / Local tabs.
 */
enum class LibraryMode { PLAYLISTS, TRACKS, ARTISTS, ALBUMS }

/** Source filter applied across Tracks, Artists, and Albums. */
enum class LibrarySourceFilter(val label: String) {
    ALL("ALL"),
    ONLINE("ONLINE"),
    LOCAL("LOCAL"),
}

@HiltViewModel
class LibraryViewModel
    @Inject
    constructor(
        private val songRepository: SongRepository,
        private val playbackRepository: PlaybackRepository,
        private val appPreferences: AppPreferences? = null,
        private val historyRepository: HistoryRepository? = null,
        private val notices: Notices = Notices(),
    ) : ViewModel() {
        private val _mode = MutableStateFlow(LibraryMode.TRACKS)
        val mode: StateFlow<LibraryMode> = _mode.asStateFlow()

        private val _sourceFilter = MutableStateFlow(LibrarySourceFilter.ALL)
        val sourceFilter: StateFlow<LibrarySourceFilter> = _sourceFilter.asStateFlow()

        init {
            viewModelScope.launch {
                appPreferences?.librarySection?.first()
                    ?.let { saved ->
                        when (saved) {
                            "ONLINE", "LOCAL", "OFFLINE" -> LibraryMode.TRACKS
                            else -> LibraryMode.entries.firstOrNull { it.name == saved }
                        }
                    }
                    ?.let { _mode.value = it }
            }
        }

        val localFolderChosen: StateFlow<Boolean> =
            (appPreferences?.localMusicTreeUris ?: flowOf(emptyList()))
                .map { it.isNotEmpty() }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), true)

        private fun sortFlow(saved: kotlinx.coroutines.flow.Flow<String?>?): StateFlow<GroupSort> =
            (saved ?: flowOf(null))
                .map { name -> GroupSort.entries.firstOrNull { it.name == name } ?: GroupSort.RECENT }
                .stateIn(viewModelScope, SharingStarted.Eagerly, GroupSort.RECENT)

        /** How Artists are ordered (recently played first unless changed; remembered). */
        val artistSort: StateFlow<GroupSort> = sortFlow(appPreferences?.libraryArtistSort)

        /** How Albums are ordered (recently played first unless changed; remembered separately). */
        val albumSort: StateFlow<GroupSort> = sortFlow(appPreferences?.libraryAlbumSort)

        fun setArtistSort(sort: GroupSort) {
            viewModelScope.launch { appPreferences?.setLibrarySort(albums = false, sort.name) }
        }

        fun setAlbumSort(sort: GroupSort) {
            viewModelScope.launch { appPreferences?.setLibrarySort(albums = true, sort.name) }
        }

        /** Artists / Albums layout (grids, list, details); remembered across launches. */
        val groupView: StateFlow<PlaylistViewMode> =
            (appPreferences?.libraryGroupView ?: flowOf(null))
                .map { name -> name?.let(PlaylistViewMode::fromName) ?: PlaylistViewMode.GRID_LARGE }
                .stateIn(viewModelScope, SharingStarted.Eagerly, PlaylistViewMode.GRID_LARGE)

        fun setGroupView(mode: PlaylistViewMode) {
            viewModelScope.launch { appPreferences?.setLibraryGroupView(mode.name) }
        }

        fun setSourceFilter(filter: LibrarySourceFilter) {
            _sourceFilter.value = filter
            _opened.value = null
        }

        private val _opened = MutableStateFlow<OpenedGroup?>(null)

        /** The artist or album open over the list; null when none is. */
        val opened: StateFlow<OpenedGroup?> = _opened.asStateFlow()

        fun open(group: OpenedGroup?) {
            _opened.value = group
        }

        private val playCounts = historyRepository?.getPlayCounts() ?: flowOf(emptyMap())
        private val lastPlayed = historyRepository?.getLastPlayed() ?: flowOf(emptyMap())

        @OptIn(ExperimentalCoroutinesApi::class)
        private val onlineTracksFlow =
            (appPreferences?.libraryHistoryClearedAt ?: flowOf(0L)).flatMapLatest { since ->
                songRepository.getPlayedOnlineTracksAsFlow(since)
            }

        private val localTracksFlow = songRepository.getLocalTracksAsFlow()

        @OptIn(ExperimentalCoroutinesApi::class)
        val uiState: StateFlow<LibraryUiState> =
            combine(
                _mode,
                _sourceFilter,
            ) { mode, filter -> mode to filter }
                .flatMapLatest { (mode, filter) ->
                    if (mode == LibraryMode.PLAYLISTS) {
                        flowOf(emptyList())
                    } else {
                        when (filter) {
                            LibrarySourceFilter.ONLINE -> onlineTracksFlow
                            LibrarySourceFilter.LOCAL -> localTracksFlow
                            LibrarySourceFilter.ALL ->
                                combine(onlineTracksFlow, localTracksFlow) { online, local ->
                                    (online + local).distinctBy { it.id }
                                }
                        }
                    }
                }.let { tracksFlow ->
                    combine(
                        tracksFlow,
                        playCounts,
                        lastPlayed,
                        artistSort,
                        albumSort,
                    ) { tracks, counts, last, aSort, alSort ->
                        if (tracks.isEmpty()) {
                            LibraryUiState.Empty
                        } else {
                            LibraryUiState.Success(
                                tracks = tracks,
                                artists = buildArtists(tracks, counts, aSort, last),
                                albums = buildAlbums(tracks, counts, alSort, last),
                            )
                        }
                    }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5_000L),
                    initialValue = LibraryUiState.Loading,
                )

        /** Clears the Library's played online list only; Home "Recently played" keeps its own. */
        fun clearPlayedHistory() {
            viewModelScope.launch {
                notices.confirm(
                    "Play history cleared",
                ) { appPreferences?.setLibraryHistoryClearedAt(System.currentTimeMillis()) }
            }
        }

        fun setMode(mode: LibraryMode) {
            _mode.value = mode
            _opened.value = null
            viewModelScope.launch { appPreferences?.setLibrarySection(mode.name) }
        }

        /** Re-tapping the Library tab: the next section along (Playlists → Tracks → Artists → Albums). */
        fun nextMode() {
            val all = LibraryMode.entries
            setMode(all[(all.indexOf(_mode.value) + 1) % all.size])
        }

        /** Plays an artist's or album's songs from [index]; "Playing from" shows its name. */
        fun playGroup(
            tracks: List<Track>,
            index: Int,
            source: String,
        ) {
            if (tracks.isNotEmpty()) playbackRepository.playFrom(tracks, index, source)
        }

        /**
         * Back (or tapping the Library tab again): closes an open artist/album back to its list.
         * Returns false when there's nothing nested to close.
         */
        fun stepBack(): Boolean =
            when {
                _opened.value != null -> {
                    _opened.value = null
                    true
                }
                else -> false
            }

        @Suppress("UnusedParameter")
        fun onTrackClick(
            track: Track,
            tracks: List<Track>,
            index: Int,
        ) {
            viewModelScope.launch {
                // Autoplay on: the song starts a fresh radio of related songs (the old radio is dropped).
                // Autoplay off: the rest of the list plays after it, so the music doesn't stop.
                val radio = appPreferences?.autoplayEnabled?.first() ?: true
                if (radio) {
                    playbackRepository.playFrom(listOf(track), 0, "Library")
                } else {
                    playbackRepository.playFrom(tracks, index, "Library")
                }
            }
        }
    }
