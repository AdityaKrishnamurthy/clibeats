@file:Suppress("ForbiddenImport", "TooManyFunctions")

package com.clibeats.playback

import com.clibeats.data.cache.MediaCaches
import com.clibeats.data.network.NetworkMonitor
import com.clibeats.data.network.StreamQualityPolicy
import com.clibeats.data.provider.YouTubeMusicProvider
import com.clibeats.data.provider.youtube.PoTokenGenerator
import com.clibeats.data.provider.youtube.VisionOsStreamResolver
import com.clibeats.domain.model.PlaybackException
import com.clibeats.domain.model.Track
import com.clibeats.domain.provider.ProviderRegistry
import com.clibeats.domain.provider.ProviderResult
import com.clibeats.util.DiagnosticLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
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
        private val streamQualityPolicy: StreamQualityPolicy? = null,
        private val streamPrebufferer: StreamPrebufferer? = null,
    ) {
        private val warmSemaphore = Semaphore(MAX_PARALLEL_WARMUPS)
        private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Track>>()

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

        @Suppress("ReturnCount", "TooGenericExceptionCaught")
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

            // Coalesce concurrent requests for the same track (e.g. user taps while warmTracks is mid-flight)
            // so ExoPlayer awaits the already-running InnerTube request instead of starting a duplicate POST.
            val dedupeKey = if (!forceRefresh && !forDownload) "${track.providerId}:${track.id}" else null
            if (dedupeKey != null) {
                val created = CompletableDeferred<Track>()
                val active = inFlight.putIfAbsent(dedupeKey, created)
                if (active != null) return awaitShared(active, dedupeKey, track, traceId)
                return try {
                    val resolved = resolveUncoalesced(track, traceId, forceRefresh = false, forDownload = false)
                    created.complete(resolved)
                    resolved
                } catch (t: Throwable) {
                    created.completeExceptionally(t)
                    throw t
                } finally {
                    inFlight.remove(dedupeKey, created)
                }
            }
            return resolveUncoalesced(track, traceId, forceRefresh, forDownload)
        }

        private suspend fun awaitShared(
            active: CompletableDeferred<Track>,
            key: String,
            track: Track,
            traceId: String,
        ): Track =
            try {
                track.copy(streamUrl = active.await().streamUrl)
            } catch (cancelled: CancellationException) {
                // The screen that started warming may have closed while playback was waiting.
                currentCoroutineContext().ensureActive()
                if (!active.isCancelled) throw cancelled
                inFlight.remove(key, active)
                resolve(track, traceId)
            }

        @Suppress("ReturnCount")
        private suspend fun resolveUncoalesced(
            track: Track,
            traceId: String,
            forceRefresh: Boolean,
            forDownload: Boolean,
        ): Track {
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
                    if (!forDownload && track.title.isNotBlank()) {
                        resolveFallbackByMetadata(track)?.let { fallbackUrl ->
                            return track.copy(streamUrl = fallbackUrl)
                        }
                    }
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

        /**
         * Ultimate fallback when a track's original ID or local file fails to open: searches
         * YouTube Music by `"<title> <artist>"` and resolves an alternate playable stream so
         * previously played or saved songs don't get skipped.
         */
        @Suppress("ReturnCount")
        suspend fun resolveFallbackByMetadata(track: Track): String? {
            if (track.title.isBlank() || networkMonitor?.isOnline?.value == false) return null
            val yt = providerRegistry.getProvider(YOUTUBE_PROVIDER_ID) ?: return null
            val query = listOf(track.title, track.artist).filter { it.isNotBlank() }.joinToString(" ")
            val candidates =
                (runCatching { yt.search(query, FALLBACK_SEARCH_LIMIT) }.getOrNull() as? ProviderResult.Success)
                    ?.data
                    .orEmpty()
                    .filter { it.id != track.id }
            for (candidate in candidates.take(MAX_FALLBACK_CANDIDATES)) {
                val stream = runCatching { yt.stream(candidate.id) }.getOrNull()
                if (stream is ProviderResult.Success && stream.data.isNotBlank()) {
                    return stream.data
                }
            }
            return null
        }

        fun knownBitrateKbps(
            track: Track,
            durationMs: Long = 0L,
        ): Int? {
            val uri = TrackUriResolver.placeholderUri(track)
            val key = streamQualityPolicy?.cacheKey(uri) ?: uri.toString()
            return mediaCaches.get().cachedBitrateKbps(key, durationMs)
        }

        internal fun rememberPlaybackBitrate(
            track: Track,
            streamUrl: String,
        ) {
            val yt = providerRegistry.getProvider(track.providerId) as? YouTubeMusicProvider
            val bitrate = yt?.cachedBitrateKbps(track.id, streamUrl)
            val uri = TrackUriResolver.placeholderUri(track)
            val key = streamQualityPolicy?.cacheKey(uri) ?: uri.toString()
            mediaCaches.get().rememberBitrate(key, bitrate)
        }

        internal fun userAgentFor(
            track: Track,
            streamUrl: String,
        ): String {
            val yt = providerRegistry.getProvider(track.providerId) as? YouTubeMusicProvider
            return yt?.cachedUserAgent(track.id, streamUrl) ?: VisionOsStreamResolver.currentUserAgent()
        }

        internal fun cancelPrebuffer(trackId: String) {
            streamPrebufferer?.cancelFor(trackId)
        }

        internal suspend fun evictFailedStream(id: String) {
            withContext(Dispatchers.IO) { runCatching { mediaCaches.get().evictTrackStream(id) } }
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

        /** Drops cached URL and tries PRIMARY's alternate MP4/AAC container (~200ms) before slow NewPipe. */
        fun preferAlternateFormat(
            providerId: String,
            trackId: String,
        ) {
            (providerRegistry.getProvider(providerId) as? YouTubeMusicProvider)?.preferAlternateFormat(trackId)
        }

        /**
         * Pre-resolves up to [count] upcoming tracks in the background so tapping a visible result
         * skips the InnerTube round trip, and pre-buffers the first ~96 KB of the top [prebufferCount]
         * tracks directly into [MediaCaches.songCache] for sub-200 ms start and warm CDN TLS/HTTP2.
         */
        suspend fun warmTracks(
            tracks: List<Track>,
            count: Int = DEFAULT_WARM_COUNT,
            prebufferCount: Int = DEFAULT_PREBUFFER_COUNT,
        ) {
            if (networkMonitor?.isOnline?.value == false) return
            coroutineScope {
                tracks
                    .asSequence()
                    .filter { track ->
                        track.providerId != LOCAL_PROVIDER_ID &&
                            (track.streamUrl.isNullOrBlank() || isStreamExpired(track.streamUrl))
                    }.distinctBy { it.id }
                    .take(count)
                    .forEachIndexed { index, track ->
                        launch {
                            warmSemaphore.withPermit {
                                val resolved = runCatching { resolve(track) }.getOrNull() ?: return@withPermit
                                val url = resolved.streamUrl ?: return@withPermit
                                if (index < prebufferCount) {
                                    rememberPlaybackBitrate(track, url)
                                    val ua = userAgentFor(track, url)
                                    runCatching { streamPrebufferer?.prebufferHead(track, url, ua) }
                                }
                            }
                        }
                    }
            }
        }

        companion object {
            private const val EXPIRY_SAFETY_MS = 60_000L
            private const val DEFAULT_WARM_COUNT = 5
            private const val DEFAULT_PREBUFFER_COUNT = 2
            private const val MAX_PARALLEL_WARMUPS = 4
            private const val FALLBACK_SEARCH_LIMIT = 5
            private const val MAX_FALLBACK_CANDIDATES = 3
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
