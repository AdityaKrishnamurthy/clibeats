@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clibeats.data.download.TrackDownloadManager
import com.clibeats.data.playlist.PlaylistExchangeManager
import com.clibeats.domain.model.Track
import com.clibeats.presentation.component.Notices
import com.clibeats.presentation.component.download
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** After restoring a backup: the songs that were downloaded there, offered for download again. */
@HiltViewModel
class RestoreDownloadsViewModel
    @Inject
    constructor(
        private val exchange: PlaylistExchangeManager,
        private val downloadManager: TrackDownloadManager,
        private val notices: Notices = Notices(),
    ) : ViewModel() {
        val pending: StateFlow<List<Track>> = exchange.pendingDownloads

        fun downloadAll(tracks: List<Track>) {
            viewModelScope.launch { notices.download(downloadManager, tracks) }
        }

        fun dismiss() = exchange.clearPendingDownloads()
    }
