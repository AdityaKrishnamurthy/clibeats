@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.home

import com.clibeats.data.home.HomeFeedRepository
import com.clibeats.data.network.NetworkMonitor
import com.clibeats.data.network.recoverOnConnection
import com.clibeats.domain.model.HomeItem
import com.clibeats.domain.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private const val CHART_TIMEOUT_MS = 120_000L
private const val PAGE_TIMEOUT_MS = 20_000L

internal fun MutableStateFlow<OpenedCollection?>.loadCollection(
    scope: CoroutineScope,
    repo: HomeFeedRepository,
    monitor: NetworkMonitor?,
    item: HomeItem.Collection,
    warm: suspend (List<Track>) -> Unit,
): Job {
    val chart = item.browseId.startsWith(HomeFeedRepository.SPOTIFY_PREFIX)
    val initial = value?.takeIf { it.item == item } ?: OpenedCollection(item)
    value = initial.copy(failed = false)
    return scope.launch {
        val fail = { value = value?.copy(failed = true, progress = null) }
        recoverOnConnection(monitor?.connections, { fail() }, if (chart) CHART_TIMEOUT_MS else PAGE_TIMEOUT_MS) {
            if (chart) {
                loadChart(repo, item)
            } else {
                val page = repo.collection(item.browseId)
                currentCoroutineContext().ensureActive()
                if (page == null || page.second.isEmpty()) {
                    fail()
                    false
                } else {
                    value = OpenedCollection(item, tracks = page.second, title = page.first.ifBlank { item.title })
                    launch { warm(page.second) }
                    true
                }
            }
        }
    }
}

private suspend fun MutableStateFlow<OpenedCollection?>.loadChart(
    repo: HomeFeedRepository,
    item: HomeItem.Collection,
): Boolean {
    val previous = value?.tracks.orEmpty()
    var complete = false
    repo.spotifyChart(item.browseId.removePrefix(HomeFeedRepository.SPOTIFY_PREFIX)).collect { p ->
        currentCoroutineContext().ensureActive()
        complete = p.done && p.tracks.isNotEmpty() && p.tracks.size == p.total
        val tracks = if (complete) p.tracks else (p.tracks + previous).distinctBy { it.id }
        value =
            OpenedCollection(
                item,
                tracks = tracks.takeIf { it.isNotEmpty() || p.done },
                failed = p.done && !complete,
                progress = if (p.done) null else "Finding songs ${p.tried}/${p.total}…",
            )
    }
    return complete
}
