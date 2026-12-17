@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import com.clibeats.data.cache.MediaCaches
import com.clibeats.data.network.NetworkMonitor
import com.clibeats.data.provider.YouTubeMusicProvider
import com.clibeats.data.provider.youtube.PoTokenGenerator
import com.clibeats.domain.model.PlaybackException
import com.clibeats.domain.model.Track
import com.clibeats.domain.provider.ProviderRegistry
import com.clibeats.domain.provider.ProviderResult
import com.clibeats.util.DiagnosticLogger
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StreamResolver
    @Inject
    constructor(
        private val providerRegistry: ProviderRegistry,
        private val mediaCaches: dagger.Lazy<MediaCaches>,
        private val poTokenGenerator: PoTokenGenerator? = null,
        private val networkMonitor: NetworkMonitor? = null,
    ) {
        private val warmSemaphore = Semaphore(MAX_PARALLEL_WARMUPS)

        suspend fun resolve(
            track: Track,
            traceId: String = DiagnosticLogger.generateTraceId(),
            forceRefresh: Boolean = false,
        ): Track = resolveInternal(track, traceId, forceRefresh, forDownload = false)

        /** The stream for a download: always the best quality (Opus at the highest bitrate), even with Data saver. */
        suspend fun resolveForDownload(
            track: Track,
            traceId: String = DiagnosticLogger.generateTraceId(),
            forceRefresh: Boolean = false,
        ): Track = resolveInternal(track, traceId, forceRefresh, forDownload = true)

        @Suppress("ReturnCount")
        private suspend fun resolveInternal(
            track: Track,
            traceId: String,
            forceRefresh: Boolean,
            forDownload: Boolean,
        ): Track {
            val existing = track.streamUrl
            if (!forceRefresh && !existing.isNullOrBlank() && !isStreamExpired(existing)) {
                return track
            }

            val provider =
                providerRegistry.getProvider(track.providerId)
                    ?: providerRegistry.defaultProvider()
            if (forceRefresh) (provider as? YouTubeMusicProvider)?.invalidateCache(track.id)

            val result =
                if (forDownload) {
                    provider.streamForDownload(track.id)
                } else {
                    provider.stream(track.id)
                }
            return when (result) {
                is ProviderResult.Success -> {
                    track.copy(streamUrl = result.data)
                }
                is ProviderResult.Error -> {
                    DiagnosticLogger.logError(traceId, "STREAM_RESOLUTION_FAILED", result.message)
                    throw PlaybackException.StreamResolutionFailed(result.message, result.cause)
                }
                else -> {
                    val msg = "Provider result is loading or unhandled"
                    DiagnosticLogger.logError(traceId, "STREAM_RESOLUTION_FAILED", msg)
                    throw PlaybackException.StreamResolutionFailed(msg)
                }
            }
        }

        fun knownBitrateKbps(
            track: Track,
            durationMs: Long = 0L,
        ): Int? = mediaCaches.get().cachedBitrateKbps(TrackUriResolver.placeholderUri(track).toString(), durationMs)

        internal fun rememberPlaybackBitrate(
            track: Track,
            streamUrl: String,
        ) {
            val yt = providerRegistry.getProvider(track.providerId) as? YouTubeMusicProvider
            val bitrate = yt?.cachedBitrateKbps(track.id, streamUrl)
            mediaCaches.get().rememberBitrate(TrackUriResolver.placeholderUri(track).toString(), bitrate)
        }

        fun preferFallback(
            providerId: String,
            trackId: String,
        ) {
            (providerRegistry.getProvider(providerId) as? YouTubeMusicProvider)?.preferFallback(trackId)
        }

        /** Drops any cached URL so the next resolve hits the provider (used after HTTP 403). */
        fun invalidate(
            providerId: String,
            trackId: String,
        ) {
            (providerRegistry.getProvider(providerId) as? YouTubeMusicProvider)?.invalidateCache(trackId)
            // A 403 usually means the PO token went stale too; force a fresh one on the retry.
            if (providerId == YOUTUBE_PROVIDER_ID) poTokenGenerator?.invalidate()
        }

        /**
         * Pre-resolves up to [count] upcoming tracks in the background so the first tap on a visible
         * result already has a URL in RAM. Offline and local tracks are skipped; at most two run at once.
         */
        suspend fun warmTracks(
            tracks: List<Track>,
            count: Int = DEFAULT_WARM_COUNT,
        ) {
            if (networkMonitor?.isOnline?.value == false) return
            coroutineScope {
                tracks
                    .asSequence()
                    .filter { track ->
                        track.providerId != LOCAL_PROVIDER_ID &&
                            (track.streamUrl.isNullOrBlank() || isStreamExpired(track.streamUrl))
                    }.take(count)
                    .forEach { track ->
                        launch {
                            warmSemaphore.withPermit {
                                runCatching { resolve(track) }
                            }
                        }
                    }
            }
        }

        companion object {
            private const val EXPIRY_SAFETY_MS = 60_000L
            private const val DEFAULT_WARM_COUNT = 3
            private const val MAX_PARALLEL_WARMUPS = 2
            private const val LOCAL_PROVIDER_ID = "local"
            private const val YOUTUBE_PROVIDER_ID = "youtube_music"
            private val EXPIRE_PARAM = Regex("""[?&/]expire[=/](\d+)""")

            /** True when a signed URL's `expire=` epoch-seconds is past (or within 60s). */
            fun isStreamExpired(
                url: String,
                nowMs: Long = System.currentTimeMillis(),
            ): Boolean {
                val expireSec = EXPIRE_PARAM.find(url)?.groupValues?.get(1)?.toLongOrNull() ?: return false
                return expireSec * 1000L <= nowMs + EXPIRY_SAFETY_MS
            }
        }
    }
