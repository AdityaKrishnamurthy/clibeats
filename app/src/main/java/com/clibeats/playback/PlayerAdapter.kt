// ForbiddenImport: playback engine implementation imports are legitimate
@file:Suppress("ForbiddenImport", "TooManyFunctions", "ReturnCount", "LargeClass")

package com.clibeats.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import com.clibeats.data.cache.MediaCaches
import com.clibeats.data.local.dao.DownloadedTrackDao
import com.clibeats.domain.model.PlaybackState
import com.clibeats.domain.model.RepeatMode
import com.clibeats.domain.model.Track
import com.clibeats.playback.service.PlaybackService
import com.clibeats.util.DiagnosticLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Singleton
class PlayerAdapter
    @Inject
    constructor(
        private val player: ExoPlayer,
        private val streamResolver: StreamResolver,
        @ApplicationContext private val context: Context,
        /** Offline downloads: queued songs that are downloaded play from the file, not the network. */
        private val downloadedTrackDao: dagger.Lazy<DownloadedTrackDao>? = null,
        /** Stream-error retries evict the track's cached spans so they refetch from byte 0. */
        private val mediaCaches: dagger.Lazy<MediaCaches>? = null,
    ) {
        private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        private val queueController = QueueController()
        private val sleepTimer =
            SleepTimerController(
                scope = scope,
                setPauseAtEndOfMediaItems = { enabled -> player.pauseAtEndOfMediaItems = enabled },
                onCountdownExpired = ::pause,
            )
        private val formatResolver =
            TrackFormatResolver(
                context = context,
                streamResolver = streamResolver,
                scope = scope,
                onBitrateResolved = ::updateState,
            )

        private val _playbackState =
            MutableStateFlow(
                PlaybackState(
                    currentTrack = null,
                    isPlaying = false,
                    positionMs = 0L,
                    bufferedPositionMs = 0L,
                    repeatMode = RepeatMode.OFF,
                    shuffleEnabled = false,
                ),
            )
        val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

        private val _volume = MutableStateFlow(player.volume)
        val volume: StateFlow<Float> = _volume.asStateFlow()

        fun setVolume(value: Float) {
            player.volume = value.coerceIn(0f, 1f)
        }

        val queueFlow: StateFlow<List<Track>> = queueController.queueFlow

        /** The radio songs, for the Queue screen's "from radio" divider. */
        val radioTrackIds: StateFlow<Set<String>> = queueController.radioTrackIds

        val queueGeneration: Int get() = queueController.queueGeneration

        /** One-off messages for the UI, e.g. a song that couldn't be played and was skipped. */
        private val _messages = MutableSharedFlow<String>(extraBufferCapacity = MESSAGE_BUFFER)
        val messages: SharedFlow<String> = _messages

        val pauseAtEndOfTrack: StateFlow<Boolean> = sleepTimer.pauseAtEndOfTrack
        val sleepTimerCountdown: StateFlow<Int?> = sleepTimer.sleepTimerCountdown

        private var consecutiveFailures = 0
        private var retriedMediaId: String? = null
        private var retryAttemptCount = 0
        private var tickerJob: Job? = null
        private var retryJob: Job? = null
        private var deferredRetryJob: Job? = null
        private var deferredRetryRounds = 0
        private var lastErrorRetryable = false

        /** Song id -> downloaded file path, kept in step with the downloads table. */
        private val downloadedFiles = ConcurrentHashMap<String, String>()
        private val queueExecutor =
            PlayerQueueExecutor(
                player = player,
                queueController = queueController,
                startPlaybackService = ::startPlaybackService,
                updateState = ::updateState,
                toMediaItem = { it.toMediaItem() },
            )

        private val powerManager: PowerManager? =
            context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        private var currentWakeMode: Int = C.WAKE_MODE_LOCAL

        init {
            registerScreenReceiver()
            watchDownloads()
            player.addListener(
                object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) {
                            DiagnosticLogger.logMediaPlaying("player")
                            DiagnosticLogger.logFirstAudio(player.currentMediaItem?.mediaId)
                            startPositionTicker()
                        } else {
                            stopPositionTicker()
                        }
                        updateState()
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            DiagnosticLogger.logMediaReady("player")
                            consecutiveFailures = 0
                            retryAttemptCount = 0
                            deferredRetryRounds = 0
                            deferredRetryJob?.cancel()
                            deferredRetryJob = null
                        }
                        if (playbackState == Player.STATE_ENDED) sleepTimer.setPauseAtEndOfTrack(false)
                        updateState()
                    }

                    override fun onPlayWhenReadyChanged(
                        playWhenReady: Boolean,
                        reason: Int,
                    ) {
                        updateState()
                        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                            sleepTimer.setPauseAtEndOfTrack(false)
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        lastErrorRetryable = PlayerMediaBridge.isRetryableError(error)
                        val cause =
                            "${error.cause?.javaClass?.simpleName}: ${error.cause?.message ?: error.message}"
                        DiagnosticLogger.logError(
                            "player",
                            "MEDIA_ERROR",
                            "code=${PlaybackException.getErrorCodeName(error.errorCode)}(${error.errorCode}) " +
                                "cause=$cause pos=${player.currentPosition} " +
                                "buf=${player.bufferedPosition} attempt=$retryAttemptCount " +
                                "track=${player.currentMediaItem?.mediaId}",
                        )
                        if (retryAfterStreamError(error)) return
                        skipAfterError()
                        updateState()
                    }

                    override fun onTracksChanged(tracks: Tracks) = updateState()

                    override fun onMediaItemTransition(
                        mediaItem: MediaItem?,
                        reason: Int,
                    ) {
                        if (mediaItem?.mediaId != retriedMediaId) {
                            retriedMediaId = null
                            retryAttemptCount = 0
                            deferredRetryRounds = 0
                            retryJob?.cancel()
                            retryJob = null
                            deferredRetryJob?.cancel()
                            deferredRetryJob = null
                        }
                        updateWakeMode()
                        updateState()
                    }

                    override fun onPositionDiscontinuity(
                        oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo,
                        reason: Int,
                    ) = updateState()

                    override fun onRepeatModeChanged(repeatMode: Int) = updateState()

                    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = updateState()

                    override fun onVolumeChanged(volume: Float) {
                        _volume.value = volume.coerceIn(0f, 1f)
                    }
                },
            )
        }

        private fun startPlaybackService() {
            runCatching { context.startService(Intent(context, PlaybackService::class.java)) }
        }

        /** Where [trackId] was played from, or null when that isn't known. */
        fun sourceOf(trackId: String): String? = queueController.sourceOf(trackId)

        private fun registerScreenReceiver() {
            val filter =
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                }
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    object : BroadcastReceiver() {
                        override fun onReceive(
                            ctx: Context?,
                            intent: Intent?,
                        ) {
                            when (intent?.action) {
                                Intent.ACTION_SCREEN_ON -> {
                                    updateState()
                                    if (player.isPlaying) startPositionTicker()
                                }
                                Intent.ACTION_SCREEN_OFF -> {
                                    stopPositionTicker()
                                    updateWakeMode()
                                }
                            }
                        }
                    },
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }
        }

        private fun isScreenInteractive(): Boolean = powerManager?.isInteractive != false

        private fun startPositionTicker() {
            tickerJob?.cancel()
            // With the screen off, Media3's MediaSession animates lock-screen progress natively from
            // playback speed + position; skip 500ms main-thread wakeups until ACTION_SCREEN_ON arrives.
            if (!isScreenInteractive()) {
                tickerJob = null
                return
            }
            tickerJob =
                scope.launch {
                    while (player.isPlaying && isScreenInteractive()) {
                        updateState()
                        updateWakeMode()
                        delay(POLL_INTERVAL_MS)
                    }
                }
        }

        private fun stopPositionTicker() {
            tickerJob?.cancel()
            tickerJob = null
        }

        private fun watchDownloads() {
            val dao = downloadedTrackDao ?: return
            scope.launch {
                val flow = withContext(Dispatchers.IO) { dao.get().getAllFlow() }
                flow.collect { list -> onDownloadsChanged(list.associate { it.songId to it.filePath }) }
            }
        }

        private fun onDownloadsChanged(files: Map<String, String>) =
            synchronized(queueController) {
                val changed =
                    (downloadedFiles.keys + files.keys).filter { downloadedFiles[it] != files[it] }.toSet()
                if (changed.isEmpty()) return@synchronized
                val removed = changed.filter { it !in files }.toSet()
                downloadedFiles.clear()
                downloadedFiles.putAll(files)
                val current = player.currentMediaItemIndex
                queueController.snapshot().forEachIndexed { index, track ->
                    if (track.id !in changed || index >= player.mediaItemCount) return@forEachIndexed
                    if (index != current) {
                        player.replaceMediaItem(index, track.toMediaItem())
                    } else if (track.id in removed && PlayerMediaBridge.isFileItem(player.getMediaItemAt(index))) {
                        val position = player.currentPosition.coerceAtLeast(0L)
                        val playWhenReady = player.playWhenReady
                        player.replaceMediaItem(index, track.toMediaItem())
                        player.seekTo(index, position)
                        player.prepare()
                        player.playWhenReady = playWhenReady
                    }
                }
            }

        fun playTrack(track: Track) = queueExecutor.playTrack(track)

        fun setQueue(
            tracks: List<Track>,
            startIndex: Int = 0,
            source: String? = null,
        ) = queueExecutor.setQueue(tracks, startIndex, source)

        fun addToQueue(track: Track) = queueExecutor.addToQueue(track)

        /** Autoplay's related songs: queued at the end and remembered as the radio. */
        fun addAutoplayTracks(tracks: List<Track>) = queueExecutor.addAutoplayTracks(tracks)

        /** Drops the radio songs still to come; autoplay then starts over from the current song. */
        fun removeUpcomingRadio() = queueExecutor.removeUpcomingRadio()

        fun addAllToQueue(tracks: List<Track>) = queueExecutor.addAllToQueue(tracks)

        fun playNext(track: Track) = queueExecutor.playNext(track)

        @Suppress("LongParameterList")
        fun restoreQueue(
            tracks: List<Track>,
            startIndex: Int = 0,
            positionMs: Long = 0L,
            repeatMode: RepeatMode = RepeatMode.OFF,
            shuffleEnabled: Boolean = false,
            radioIds: Set<String> = emptySet(),
        ) {
            queueExecutor.restoreQueue(tracks, startIndex, positionMs, repeatMode, shuffleEnabled, radioIds)
            warmCurrent()
        }

        /**
         * Fetches the restored song's stream link in the background, so the first tap on play only has to start
         * the audio (finding the link can take a few seconds when YouTube's quick method is refused).
         */
        private fun warmCurrent() {
            val track = queueController.getOrNull(player.currentMediaItemIndex) ?: return
            if (downloadedFiles.containsKey(track.id)) return
            val fresh = track.copy(streamUrl = null)
            scope.launch(Dispatchers.IO) { runCatching { streamResolver.warmTracks(listOf(fresh), 1) } }
        }

        fun play() {
            // A manual tap supersedes any scheduled automatic retry for this track.
            retryJob?.cancel()
            retryJob = null
            deferredRetryJob?.cancel()
            deferredRetryJob = null
            deferredRetryRounds = 0
            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
            if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
                player.prepare()
            }
            if (player.mediaItemCount > 0) startPlaybackService()
            player.play()
        }

        fun pause() {
            retryJob?.cancel()
            retryJob = null
            deferredRetryJob?.cancel()
            deferredRetryJob = null
            deferredRetryRounds = 0
            player.pause()
        }

        fun seekTo(positionMs: Long) = player.seekTo(positionMs)

        fun skipToIndex(index: Int) = queueExecutor.skipToIndex(index)

        fun skipToNext() {
            if (player.hasNextMediaItem()) player.seekToNextMediaItem()
        }

        fun nextTrack(): Track? = queueController.getOrNull(player.nextMediaItemIndex)

        fun previousTrack(): Track? = queueController.getOrNull(player.previousMediaItemIndex)

        fun playForward(track: Track) = queueExecutor.playForward(track)

        fun skipToPrevious() {
            if (player.hasPreviousMediaItem()) {
                player.seekToPreviousMediaItem()
            } else if (player.mediaItemCount > 0) {
                player.seekTo(0L)
            }
        }

        fun currentPositionMs(): Long = player.currentPosition.coerceAtLeast(0L)

        fun currentIndex(): Int = if (queueController.isEmpty()) -1 else player.currentMediaItemIndex

        fun playBeforeCurrent(track: Track) = queueExecutor.playBeforeCurrent(track)

        fun setRepeatMode(mode: RepeatMode) {
            player.repeatMode =
                when (mode) {
                    RepeatMode.OFF -> Player.REPEAT_MODE_OFF
                    RepeatMode.ONE -> Player.REPEAT_MODE_ONE
                    RepeatMode.ALL -> Player.REPEAT_MODE_ALL
                }
            updateState()
        }

        fun toggleShuffle() = queueExecutor.toggleShuffle()

        fun moveTrack(
            fromIndex: Int,
            toIndex: Int,
        ) = queueExecutor.moveTrack(fromIndex, toIndex)

        fun removeFromQueue(index: Int) = queueExecutor.removeFromQueue(index)

        fun refreshTracks(fresh: Map<String, Track>) = queueExecutor.refreshTracks(fresh)

        fun insertAt(
            index: Int,
            track: Track,
        ) = queueExecutor.insertAt(index, track)

        fun clearQueue() = queueExecutor.clearQueue()

        fun setPauseAtEndOfTrack(enabled: Boolean) = sleepTimer.setPauseAtEndOfTrack(enabled)

        fun startSleepTimer(minutes: Int) = sleepTimer.startSleepTimer(minutes)

        fun cancelSleepTimer() = sleepTimer.cancelSleepTimer()

        private fun updateWakeMode() {
            val local = PlayerMediaBridge.isLocalMediaItem(player.currentMediaItem)
            val fullyBuffered = player.duration > 0L && player.bufferedPercentage >= FULLY_BUFFERED_PCT
            val desired = if (local || fullyBuffered) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK
            if (desired != currentWakeMode) {
                currentWakeMode = desired
                player.setWakeMode(desired)
            }
        }

        private fun updateState() {
            _playbackState.value = PlayerMediaBridge.buildPlaybackState(player, queueController, formatResolver)
        }

        private fun skipAfterError() {
            val track = queueController.getOrNull(player.currentMediaItemIndex)
            val title = track?.title ?: "this song"
            consecutiveFailures++
            retryAttemptCount = 0
            // Stay on the current song instead of skipping away to a different track. For
            // network-class errors, keep re-preparing with backoff rather than freezing in the
            // error state until the user notices and taps play.
            if (track == null || !lastErrorRetryable || deferredRetryRounds >= MAX_DEFERRED_RETRY_ROUNDS) {
                _messages.tryEmit("Couldn't play \"$title\" — tap play to retry")
                return
            }
            _messages.tryEmit("Couldn't play \"$title\" — retrying automatically")
            scheduleDeferredRetry(track.id)
        }

        private fun scheduleDeferredRetry(trackId: String) {
            deferredRetryJob?.cancel()
            deferredRetryRounds++
            val round = deferredRetryRounds
            val delayMs = DEFERRED_RETRY_DELAYS_MS[(round - 1).coerceIn(0, DEFERRED_RETRY_DELAYS_MS.lastIndex)]
            deferredRetryJob =
                scope.launch {
                    delay(delayMs)
                    if (!player.playWhenReady || player.currentMediaItem?.mediaId != trackId) return@launch
                    if (player.playbackState == Player.STATE_IDLE) {
                        DiagnosticLogger.logError("player", "DEFERRED_RETRY", "round=$round track=$trackId")
                        player.prepare()
                    }
                }
        }

        private fun evictTrackCache(trackId: String) {
            runCatching { mediaCaches?.get()?.evictTrackStream(trackId) }
        }

        /** Replaces the item at [index] and resumes at [position], preserving play/pause intent. */
        private fun replaceAndResume(
            index: Int,
            fresh: Track,
            position: Long,
            playWhenReady: Boolean,
            directUrl: String? = null,
        ) {
            evictTrackCache(fresh.id)
            queueController.replaceTrackAt(index, fresh)
            val item =
                if (directUrl != null) {
                    PlayerMediaBridge.buildMediaItem(fresh, null, directUrl)
                } else {
                    fresh.toMediaItem()
                }
            player.replaceMediaItem(index, item)
            // Keep playing only if it was playing: an error while paused must not start the music.
            player.seekTo(index, position)
            player.prepare()
            player.playWhenReady = playWhenReady
        }

        private fun retryAfterStreamError(error: PlaybackException): Boolean =
            synchronized(queueController) {
                val retryable = PlayerMediaBridge.isRetryableError(error)
                val index = player.currentMediaItemIndex
                val track = queueController.getOrNull(index)
                if (!retryable || track == null) return@synchronized false
                if (retriedMediaId != track.id) {
                    retriedMediaId = track.id
                    retryAttemptCount = 0
                }
                if (retryAttemptCount >= MAX_TRACK_RETRIES) return@synchronized false
                retryAttemptCount++

                val isLocal = track.providerId == "local"
                val position = player.currentPosition.coerceAtLeast(0L)
                val playWhenReady = player.playWhenReady
                DiagnosticLogger.logError(
                    "player",
                    "STREAM_RETRY",
                    "attempt=$retryAttemptCount track=${track.id} provider=${track.providerId} " +
                        "code=${PlaybackException.getErrorCodeName(error.errorCode)} pos=$position " +
                        "playWhenReady=$playWhenReady",
                )

                // Final retry (or unreadable local file): rescue via alternate YouTube Music stream directly.
                if (isLocal || retryAttemptCount >= MAX_TRACK_RETRIES) {
                    rescueWithMetadataFallback(track, index, position, playWhenReady)
                    return@synchronized true
                }

                // Retry 1: try fresh PRIMARY MP4/AAC (~200ms) immediately;
                // Retry 2: drop PRIMARY and use NewPipe / PO-token fallback after a cooldown.
                if (retryAttemptCount == 1) {
                    streamResolver.preferAlternateFormat(track.providerId, track.id)
                    val fresh = track.copy(streamUrl = track.streamUrl?.takeUnless { it.startsWith("http") })
                    replaceAndResume(index, fresh, position, playWhenReady)
                } else {
                    streamResolver.invalidate(track.providerId, track.id)
                    if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
                        streamResolver.preferFallback(track.providerId, track.id)
                    }
                    val fresh = track.copy(streamUrl = track.streamUrl?.takeUnless { it.startsWith("http") })
                    retryJob?.cancel()
                    retryJob =
                        scope.launch {
                            delay(SECOND_RETRY_DELAY_MS)
                            synchronized(queueController) {
                                val stillCurrent =
                                    queueController.getOrNull(index)?.id == track.id &&
                                        player.currentMediaItem?.mediaId == track.id
                                if (stillCurrent) {
                                    replaceAndResume(index, fresh, position, playWhenReady)
                                }
                            }
                        }
                }
                true
            }

        private fun rescueWithMetadataFallback(
            track: Track,
            index: Int,
            position: Long,
            playWhenReady: Boolean,
        ) {
            scope.launch {
                delay(RESCUE_RETRY_DELAY_MS)
                val fallbackUrl = withContext(Dispatchers.IO) { streamResolver.resolveFallbackByMetadata(track) }
                DiagnosticLogger.logError(
                    "player",
                    if (fallbackUrl != null) "STREAM_RESCUED" else "STREAM_RESCUE_FAILED",
                    "track=${track.id} pos=$position hasFallback=${fallbackUrl != null}",
                )
                if (fallbackUrl != null && queueController.getOrNull(index)?.id == track.id) {
                    val rescued = track.copy(streamUrl = fallbackUrl)
                    // Pass fallbackUrl directly so PlayerMediaBridge doesn't discard expire= URLs.
                    replaceAndResume(index, rescued, position, playWhenReady, directUrl = fallbackUrl)
                } else {
                    skipAfterError()
                    updateState()
                }
            }
        }

        private fun Track.toMediaItem(): MediaItem = PlayerMediaBridge.buildMediaItem(this, downloadedFiles[id])

        companion object {
            private const val POLL_INTERVAL_MS = 500L
            private const val FULLY_BUFFERED_PCT = 99
            private const val MESSAGE_BUFFER = 4
            private const val MAX_TRACK_RETRIES = 3
            private const val SECOND_RETRY_DELAY_MS = 2_000L
            private const val RESCUE_RETRY_DELAY_MS = 4_000L
            private const val MAX_DEFERRED_RETRY_ROUNDS = 4
            private val DEFERRED_RETRY_DELAYS_MS = longArrayOf(10_000L, 20_000L, 40_000L, 60_000L)

            fun codecLabel(mime: String): String = TrackFormatResolver.codecLabel(mime)

            fun bitDepthOf(pcmEncoding: Int): Int? = TrackFormatResolver.bitDepthOf(pcmEncoding)
        }
    }

internal const val QUEUED_SOURCE = "Queue"
internal const val HISTORY_SOURCE = "Recently played"
