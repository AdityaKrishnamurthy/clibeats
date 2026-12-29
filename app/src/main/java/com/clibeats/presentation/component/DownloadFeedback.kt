@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.component

import com.clibeats.data.download.DownloadStatus
import com.clibeats.data.download.TrackDownloadManager
import com.clibeats.domain.model.Track
import kotlinx.coroutines.flow.first

private fun DownloadStatus?.pending() = this is DownloadStatus.Downloading || this is DownloadStatus.Queued

internal suspend fun Notices.download(
    manager: TrackDownloadManager,
    tracks: List<Track>,
) {
    val statuses = manager.downloads.value
    val todo =
        tracks.distinctBy { it.id }.filter {
            it.providerId != "local" && it.id !in manager.downloadedTrackIds.value && !statuses[it.id].pending()
        }
    if (todo.isEmpty()) {
        show(if (tracks.any { statuses[it.id].pending() }) "Already downloading" else "Already available offline")
        return
    }
    manager.downloadAll(todo)
    show(if (todo.size == 1) "Download started" else "Downloading ${todo.size} songs")
    val done = manager.downloads.first { updates -> todo.none { updates[it.id].pending() } }
    val count = todo.count { done[it.id] is DownloadStatus.Completed }
    val failed = todo.filter { done[it.id] is DownloadStatus.Failed }
    when {
        failed.isNotEmpty() -> {
            val reason = (done[failed.first().id] as DownloadStatus.Failed).message
            val message =
                when {
                    reason.contains("ENOSPC") || reason.contains("no space", true) -> "Not enough storage available"
                    todo.size == 1 -> "Download failed · ${todo.first().title}"
                    else -> "$count downloaded · ${failed.size} failed"
                }
            post(Notice(message, Tone.ERROR, "Retry") { download(manager, failed) })
        }
        count == 1 -> show("Downloaded · ${todo.first { done[it.id] is DownloadStatus.Completed }.title}")
        count > 1 -> show("$count songs downloaded")
    }
}
