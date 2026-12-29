@file:Suppress("ForbiddenImport", "MagicNumber")

package com.clibeats.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.clibeats.domain.model.Track
import com.clibeats.util.DiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One pending retry per player. Only failed loads schedule work, with a finite network budget. */
internal class StreamRecovery(
    private val player: ExoPlayer,
    private val scope: CoroutineScope,
    private val resolver: StreamResolver,
    private val queue: QueueController,
) {
    private var pending: Job? = null
    private var round = 0
    private var transient = false
    private val waits = longArrayOf(10_000, 20_000, 40_000, 60_000)

    fun record(
        error: PlaybackException,
        attempt: Int,
    ) {
        val http = error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
        transient = PlayerMediaBridge.isConnectionError(error) || http?.responseCode == 429 ||
            (http?.responseCode ?: 0) >= 500 ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        DiagnosticLogger.logError(
            "player",
            "MEDIA_ERROR",
            "code=${error.errorCodeName} cause=${error.cause?.javaClass?.simpleName} " +
                "pos=${player.currentPosition} buf=${player.bufferedPosition} attempt=$attempt round=$round",
        )
    }

    fun rememberTimeout(track: Track) {
        // Evict independently of `pending` so replacing the media item during recovery never cancels cleanup.
        scope.launch(Dispatchers.IO) { resolver.evictFailedStream(track.id) }
    }

    fun cancel() {
        pending?.cancel()
        pending = null
        round = 0
        transient = false
    }

    fun defer(track: Track?): Boolean {
        val canResume = transient && round < waits.size && player.playWhenReady
        if (track == null || track.providerId == "local" || !canResume) {
            return false
        }
        schedule(track, waits[round++]) {
            resolver.invalidate(track.providerId, track.id)
            player.prepare()
        }
        return true
    }

    fun retry(
        track: Track,
        attempt: Int,
        resume: () -> Unit,
    ) {
        schedule(track, (attempt - 1) * 2_000L, resume)
    }

    fun rescue(
        track: Track,
        index: Int,
        failed: () -> Unit,
    ) {
        val failedItem = player.currentMediaItem
        val generation = queue.queueGeneration
        pending =
            scope.launch {
                val fallbackUrl = withContext(Dispatchers.IO) { resolver.resolveFallbackByMetadata(track) }
                // A slow search must never take over from a skip, queue change or manual retry.
                if (generation != queue.queueGeneration || player.currentMediaItemIndex != index) return@launch
                if (player.currentMediaItem !== failedItem || player.playbackState != Player.STATE_IDLE) return@launch
                if (fallbackUrl != null) {
                    val rescued = track.copy(streamUrl = fallbackUrl)
                    queue.replaceTrackAt(index, rescued)
                    val item = PlayerMediaBridge.buildMediaItem(rescued, null, fallbackUrl)
                    PlayerMediaBridge.retryAtCurrentPosition(player, index, item)
                } else {
                    failed()
                }
            }
    }

    fun retryFormat(
        track: Track,
        index: Int,
        error: PlaybackException,
        attempt: Int,
    ) {
        if (attempt == 1) {
            rememberTimeout(track)
            resolver.preferAlternateFormat(track.providerId, track.id)
        } else {
            resolver.invalidate(track.providerId, track.id)
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
                resolver.preferFallback(track.providerId, track.id)
            }
        }
        val fresh = track.copy(streamUrl = null)
        queue.replaceTrackAt(index, fresh)
        val item = PlayerMediaBridge.buildMediaItem(fresh, null, recovery = true)
        PlayerMediaBridge.retryAtCurrentPosition(player, index, item)
    }

    private fun schedule(
        track: Track,
        waitMs: Long,
        resume: () -> Unit,
    ) {
        pending?.cancel()
        val failed = player.currentMediaItem
        val index = player.currentMediaItemIndex
        pending =
            scope.launch {
                delay(waitMs)
                if (player.currentMediaItem !== failed || !player.playWhenReady) return@launch
                resolver.evictFailedStream(track.id)
                if (player.currentMediaItemIndex != index) return@launch
                if (player.currentMediaItem === failed &&
                    player.playWhenReady && player.playbackState == Player.STATE_IDLE
                ) {
                    resume()
                }
            }
    }
}
