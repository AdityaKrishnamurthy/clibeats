@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.component

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clibeats.data.download.DownloadStatus
import com.clibeats.data.download.TrackDownloadManager
import com.clibeats.domain.model.Track
import com.clibeats.domain.repository.LibraryRepository
import com.clibeats.domain.repository.PlaybackRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Shared by every song list: swipe right adds to the queue, swipe left adds to ♥ Favorites, and the
 * hold menu's actions. Each one posts a short confirmation above the player bar.
 */
@HiltViewModel
class TrackActionsViewModel
    @Inject
    constructor(
        private val libraryRepository: LibraryRepository,
        private val playbackRepository: PlaybackRepository,
        private val downloadManager: TrackDownloadManager,
        private val notices: Notices,
        private val appPreferences: com.clibeats.data.preferences.AppPreferences? = null,
        private val playlistPicks: PlaylistPicks? = null,
    ) : ViewModel() {
        private val gestures =
            (appPreferences?.gestures ?: kotlinx.coroutines.flow.flowOf(com.clibeats.domain.model.GestureSettings()))
                .stateIn(viewModelScope, SharingStarted.Eagerly, com.clibeats.domain.model.GestureSettings())

        /** Swiping a song right: whatever Settings → Gestures says (add to queue by default). */
        fun swipeRight(track: Track) = perform(gestures.value.songSwipeRight, track)

        /** Swiping a song left: whatever Settings → Gestures says (add to ♥ Favorites by default). */
        fun swipeLeft(track: Track) = perform(gestures.value.songSwipeLeft, track)

        fun perform(
            action: com.clibeats.domain.model.SwipeAction,
            track: Track,
        ) {
            when (action) {
                com.clibeats.domain.model.SwipeAction.QUEUE -> addToQueue(track)
                com.clibeats.domain.model.SwipeAction.PLAY_NEXT -> playNext(track)
                com.clibeats.domain.model.SwipeAction.FAVORITE -> favorite(track)
                com.clibeats.domain.model.SwipeAction.ADD_TO_PLAYLIST -> playlistPicks?.request(track)
                com.clibeats.domain.model.SwipeAction.REMOVE, com.clibeats.domain.model.SwipeAction.OFF -> Unit
            }
        }

        val downloadedTrackIds: StateFlow<Set<String>> = downloadManager.downloadedTrackIds
        val downloads: StateFlow<Map<String, DownloadStatus>> = downloadManager.downloads

        /** Songs queued or downloading (shown greyed out in Downloaded until done). */
        val pendingTrackIds: StateFlow<Set<String>> =
            downloadManager.pendingTracks
                .map { list -> list.mapTo(HashSet()) { it.id } }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptySet())

        /** The song playing now, so every list can highlight it. */
        val playingTrackId: StateFlow<String?> =
            playbackRepository.playbackState
                .map { it.currentTrack?.id }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

        /** Selected songs: download the ones not downloaded yet (they show in Downloaded at once, greyed out). */
        fun downloadAll(tracks: List<Track>) {
            viewModelScope.launch { notices.download(downloadManager, tracks) }
        }

        fun addAllToQueue(tracks: List<Track>) = enqueue(tracks, next = false)

        fun playAllNext(tracks: List<Track>) = enqueue(tracks, next = true)

        fun favoriteAll(tracks: List<Track>) {
            viewModelScope.launch { notices.favorites(libraryRepository, tracks) }
        }

        fun favorite(track: Track) = favoriteAll(listOf(track))

        fun addToQueue(track: Track) = addAllToQueue(listOf(track))

        fun playNext(track: Track) = playAllNext(listOf(track))

        private fun enqueue(
            tracks: List<Track>,
            next: Boolean,
        ) {
            if (tracks.isEmpty()) return
            // Distinct instances identify only this insertion, even when the same song is already queued.
            val inserted = tracks.map { it.copy() }
            if (next) {
                inserted.asReversed().forEach(playbackRepository::playNext)
            } else {
                inserted.forEach(playbackRepository::addToQueue)
            }
            val count = if (tracks.size == 1) "" else " ${tracks.size} songs"
            notices.undo(if (next) "Playing$count next" else "Added$count to queue") {
                val queue = playbackRepository.queueState.value
                val indices = queue.indices.filter { i -> inserted.any { it === queue[i] } }
                if (indices.size == inserted.size && playbackRepository.playbackState.value.currentIndex !in indices) {
                    indices.asReversed().forEach(playbackRepository::removeFromQueue)
                } else {
                    notices.show("Queue changed · can't undo")
                }
            }
        }

        fun download(track: Track) = downloadAll(listOf(track))

        fun removeDownload(track: Track) {
            viewModelScope.launch {
                notices.confirm("Removed download") { downloadManager.deleteDownload(track.id) }
            }
        }

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
