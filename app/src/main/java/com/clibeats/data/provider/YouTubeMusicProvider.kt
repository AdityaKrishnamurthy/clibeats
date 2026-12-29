@file:Suppress(
    "ForbiddenImport",
    "ReturnCount",
    "LoopWithTooManyJumpStatements",
    "LongMethod",
    "MaxLineLength",
    "CyclomaticComplexMethod",
    "TooManyFunctions",
    "LongParameterList",
    "LargeClass",
)

package com.clibeats.data.provider

import com.clibeats.data.provider.api.InnerTubeApi
import com.clibeats.data.provider.dto.BrowseRequest
import com.clibeats.data.provider.dto.InnerTubeContext
import com.clibeats.data.provider.dto.NextRequest
import com.clibeats.data.provider.dto.PlayerRequest
import com.clibeats.data.provider.dto.SearchRequest
import com.clibeats.data.provider.mapper.AlbumHit
import com.clibeats.data.provider.mapper.artistSongsPlaylistId
import com.clibeats.data.provider.mapper.chartPlaylistBrowseId
import com.clibeats.data.provider.mapper.pageArtist
import com.clibeats.data.provider.mapper.pageCover
import com.clibeats.data.provider.mapper.pageTitle
import com.clibeats.data.provider.mapper.playlistTracks
import com.clibeats.data.provider.mapper.radioContinuation
import com.clibeats.data.provider.mapper.toAlbumHits
import com.clibeats.data.provider.mapper.toArtistHits
import com.clibeats.data.provider.mapper.toPlaylistHits
import com.clibeats.data.provider.mapper.toRadioTrackList
import com.clibeats.data.provider.mapper.toTrack
import com.clibeats.data.provider.mapper.toTrackList
import com.clibeats.data.provider.youtube.ExtractedStreamInfo
import com.clibeats.data.provider.youtube.NewPipeExtractorResolver
import com.clibeats.data.provider.youtube.PoTokenGenerator
import com.clibeats.data.provider.youtube.PoTokenResult
import com.clibeats.data.provider.youtube.StreamCacheManager
import com.clibeats.data.provider.youtube.StreamUrlDeobfuscator
import com.clibeats.data.provider.youtube.VisionOsStreamResolver
import com.clibeats.data.provider.youtube.YouTubeClientConfig
import com.clibeats.data.provider.youtube.YouTubeClientStrategy
import com.clibeats.domain.model.HomeItem
import com.clibeats.domain.model.PlaybackException
import com.clibeats.domain.model.Playlist
import com.clibeats.domain.model.StreamTier
import com.clibeats.domain.model.Track
import com.clibeats.domain.provider.MusicProvider
import com.clibeats.domain.provider.ProviderId
import com.clibeats.domain.provider.ProviderResult
import com.clibeats.util.DiagnosticLogger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

private const val ALBUM_PREFIX = "MPREb_"

@Singleton
class YouTubeMusicProvider
    @Inject
    constructor(
        private val api: InnerTubeApi,
        private val poTokenGenerator: PoTokenGenerator,
        private val streamCacheManager: StreamCacheManager,
        private val newPipeExtractorResolver: NewPipeExtractorResolver,
        /** Settings → Streaming quality with the network in use; null in tests means high. */
        private val qualityPolicy: com.clibeats.data.network.StreamQualityPolicy? = null,
        /** Fast direct VISIONOS stream resolver (single ~180 ms POST, full-song HTTP 200); null in tests. */
        private val visionOsStreamResolver: VisionOsStreamResolver? = null,
    ) : MusicProvider {
        override val providerId: String = "youtube_music"
        override val displayName: String = "YouTube Music"

        /** Tracks whose fast-path stream just returned HTTP 403, so the immediate retry tries secondary resolvers. */
        private val bypassFastPathOnce = ConcurrentHashMap.newKeySet<String>()

        /** Tracks retrying with MP4/AAC alternate container on PRIMARY before invoking slow NewPipe. */
        private val preferMp4Once = ConcurrentHashMap.newKeySet<String>()

        override suspend fun search(
            query: String,
            limit: Int,
        ): ProviderResult<List<Track>> = search(query, limit, songsOnly = true)

        /**
         * Music videos for [query] (the Videos filter, which includes each video's length). The playlist import
         * uses it for songs that only exist on YouTube as a video (no audio-only release in this region).
         */
        suspend fun searchIncludingVideos(
            query: String,
            limit: Int,
        ): ProviderResult<List<Track>> = search(query, limit, songsOnly = false)

        /** Albums, singles and EPs for [query]; null when YouTube Music can't be reached. */
        suspend fun searchAlbums(query: String): List<AlbumHit>? =
            runCatching { api.search(SearchRequest.forAlbums(query)).toAlbumHits() }.getOrNull()

        /** Playlists for [query] (YouTube Music's own and community ones); null when it can't be reached. */
        suspend fun searchPlaylists(query: String): List<HomeItem.Collection>? =
            runCatching { api.search(SearchRequest.forPlaylists(query)).toPlaylistHits() }.getOrNull()

        /**
         * Every track on [album] (album pages leave the artist out of each row, so it's filled from the album).
         * Some official tracks are only reachable this way: YouTube Music leaves them out of song search.
         */
        suspend fun albumTracks(album: AlbumHit): List<Track>? =
            runCatching {
                api.browse(com.clibeats.data.provider.dto.BrowseRequest.page(album.browseId)).playlistTracks().map {
                    it.copy(
                        artist = it.artist.ifBlank { album.artist },
                        album = it.album.ifBlank { album.title },
                        artworkUrl = it.artworkUrl ?: album.artworkUrl,
                    )
                }
            }.getOrNull()

        /**
         * Every song by [artistName] (YouTube Music's own "Songs" list for the artist, about 100, most played
         * first), found through the artist's page; null when the artist or its list can't be found.
         */
        suspend fun artistSongs(
            artistName: String,
            channelId: String? = null,
        ): List<Track>? =
            runCatching {
                val id =
                    channelId?.takeIf { it.startsWith("UC") } ?: run {
                        val hits = api.search(SearchRequest.forArtists(artistName)).toArtistHits()
                        (hits.firstOrNull { it.second.equals(artistName, ignoreCase = true) } ?: hits.firstOrNull())
                            ?.first
                    } ?: return@runCatching null
                val artistPage = api.browse(BrowseRequest.page(id))
                val songsId = artistPage.artistSongsPlaylistId()
                val songs = songsId?.let { page(it)?.second }.orEmpty()
                songs.ifEmpty { artistPage.playlistTracks() }.ifEmpty { null }
            }.getOrNull()

        /** The song behind a shared link's video id; null when YouTube Music can't be reached. */
        suspend fun songById(videoId: String): Track? =
            runCatching { api.player(PlayerRequest(InnerTubeContext.default(), videoId)).videoDetails?.toTrack() }
                .getOrNull()

        /**
         * A playlist ("VL…") or album ("MPREb_…") page: its name and songs (the first page, about 100).
         * Null when YouTube Music can't be reached.
         */
        suspend fun page(browseId: String): Pair<String, List<Track>>? =
            runCatching {
                val response = api.browse(BrowseRequest.page(browseId))
                val title = response.pageTitle().orEmpty()
                // Album rows leave the artist and cover out; they're in the page header.
                val tracks = response.playlistTracks()
                val artist = response.pageArtist().orEmpty()
                val cover = response.pageCover()
                title to
                    tracks.map {
                        it.copy(
                            artist = it.artist.ifBlank { artist },
                            album = it.album.ifBlank { if (browseId.startsWith(ALBUM_PREFIX)) title else "" },
                            artworkUrl = it.artworkUrl ?: cover,
                        )
                    }
            }.getOrNull()

        private suspend fun search(
            query: String,
            limit: Int,
            songsOnly: Boolean,
        ): ProviderResult<List<Track>> {
            val traceId = DiagnosticLogger.generateTraceId()
            DiagnosticLogger.logSearchRequest(traceId, query)

            return runCatching {
                val response = api.search(SearchRequest.forQuery(query, filterSongs = songsOnly))
                val tracks = response.toTrackList().take(limit)
                DiagnosticLogger.logSearchResponse(traceId, tracks.size)
                ProviderResult.Success(tracks)
            }.getOrElse { e ->
                DiagnosticLogger.logError(traceId, "SEARCH_FAILED", e.message ?: "Search request failed")
                ProviderResult.Error(
                    message = e.message ?: "Search failed",
                    cause = e,
                )
            }
        }

        /**
         * The country's chart from YouTube Music's Charts page (daily top music videos, where the phone is),
         * falling back to a "top songs <country>" search when charts aren't available there.
         */
        override suspend fun trending(limit: Int): ProviderResult<List<Track>> {
            val country = com.clibeats.data.provider.dto.UserLocale.gl
            val chart =
                runCatching {
                    val playlistId =
                        api.browse(com.clibeats.data.provider.dto.BrowseRequest.charts(country))
                            .chartPlaylistBrowseId()
                    playlistId?.let {
                        api.browse(com.clibeats.data.provider.dto.BrowseRequest.page(it)).playlistTracks()
                    }
                }.getOrNull()
            if (!chart.isNullOrEmpty()) return ProviderResult.Success(chart.take(limit))
            val name = com.clibeats.data.provider.dto.UserLocale.countryName
            return search(if (name.isBlank()) "trending music" else "top songs $name", limit)
        }

        override suspend fun getTrack(trackId: String): ProviderResult<Track> {
            val rawId = ProviderId.rawSourceId(providerId, trackId)
            val searchRes = search(rawId, 1)
            if (searchRes is ProviderResult.Success && searchRes.data.isNotEmpty()) {
                return ProviderResult.Success(searchRes.data.first())
            }
            return ProviderResult.Error("Track not found: $trackId")
        }

        // A URL can resolve successfully and still be rejected when Media3 opens it.
        private val rejectedStream = java.util.concurrent.atomic.AtomicReference<String?>()

        internal fun preferFallback(trackId: String) {
            rejectedStream.set(ProviderId.rawSourceId(providerId, trackId))
        }

        override suspend fun stream(trackId: String): ProviderResult<String> {
            return resolveStream(trackId, forDownload = false)
        }

        /** Downloads always get the best stream (Opus at the highest bitrate), whatever the Data saver setting. */
        override suspend fun streamForDownload(trackId: String): ProviderResult<String> =
            resolveStream(trackId = trackId, forDownload = true)

        @Suppress("ReturnCount")
        private suspend fun resolveStream(
            trackId: String,
            forDownload: Boolean,
        ): ProviderResult<String> {
            val rawId = ProviderId.rawSourceId(providerId, trackId)
            val traceId = DiagnosticLogger.generateTraceId()
            DiagnosticLogger.logStreamResolutionStarted(traceId, rawId)

            // Every path follows the Audio Quality setting (the fast path used to always pick the best stream,
            // so Data saver was ignored); downloads always want the best.
            val streamingTier = qualityPolicy?.tierNow() ?: StreamTier.HIGH
            val tier = if (forDownload) StreamTier.HIGH else streamingTier
            // One cached URL per quality: downloads share the best one with High streaming (no second lookup),
            // and a quality change never reuses a URL picked for another quality.
            val variant = if (tier == StreamTier.HIGH) "" else tier.name.lowercase()

            // 1. Check cache
            val retry = !forDownload && rejectedStream.getAndUpdate { it?.takeUnless { id -> id == rawId } } == rawId
            val cached = if (retry) null else streamCacheManager.get(providerId, rawId, variant)
            if (cached != null) {
                DiagnosticLogger.logStreamUrlResolved(
                    traceId = traceId,
                    host = cached.host,
                    itag = cached.itag,
                    mimeType = cached.mimeType,
                    expiresAtMs = cached.expiresAtMs,
                )
                return ProviderResult.Success(cached.url)
            }

            // 2. Fast path: direct VISIONOS InnerTube POST (~180 ms, full-song HTTP 200, zero 403s).
            // Falls back to legacy InnerTube clients only when VisionOS resolver isn't injected (tests) or fails.
            val skipFastPath = retry || bypassFastPathOnce.remove(rawId)
            val useMp4 = preferMp4Once.remove(rawId)
            val visionOs =
                if (skipFastPath || visionOsStreamResolver == null) {
                    null
                } else {
                    withTimeoutOrNull(FAST_PATH_TIMEOUT_MS) {
                        visionOsStreamResolver.resolveStream(
                            rawId = rawId,
                            traceId = traceId,
                            tier = tier,
                            preferMp4Container = useMp4,
                        )
                    }
                }
            if (visionOs != null) {
                recordStreamSuccess(streamCacheManager, providerId, traceId, rawId, visionOs, variant)
                return ProviderResult.Success(visionOs.url)
            }

            // When VisionOS is unavailable (tests) or failed/skipped in production, try direct fast
            // InnerTube clients (~200 ms, un-ciphered ANDROID_VR) before falling back to slow NewPipe.
            val fastClients =
                when {
                    visionOsStreamResolver != null -> listOf(YouTubeClientStrategy.SECONDARY)
                    !skipFastPath -> listOf(YouTubeClientStrategy.PRIMARY)
                    else -> emptyList()
                }
            val fast =
                if (fastClients.isEmpty()) {
                    null
                } else {
                    resolveWithInnerTube(
                        rawId = rawId,
                        traceId = traceId,
                        options = StreamExtractOptions(tier = tier, preferMp4Container = useMp4),
                        clients = fastClients,
                        timeoutMs = FAST_PATH_TIMEOUT_MS,
                        poTokenResult = null,
                    )
                }
            if (fast?.info != null) {
                recordStreamSuccess(streamCacheManager, providerId, traceId, rawId, fast.info, variant)
                return ProviderResult.Success(fast.info.url)
            }

            // 3. Secondary: NewPipeExtractor v0.27.1 maintained extraction
            val newPipeExtracted =
                newPipeExtractorResolver.resolveStream(rawId, traceId, tier = tier)
            if (newPipeExtracted != null) {
                recordStreamSuccess(streamCacheManager, providerId, traceId, rawId, newPipeExtracted, variant)
                return ProviderResult.Success(newPipeExtracted.url)
            }

            // 4. Fallback: InnerTube player API with PO-token
            val poTokenResult = poTokenGenerator.getPoToken(traceId, rawId)
            val full =
                resolveWithInnerTube(
                    rawId = rawId,
                    traceId = traceId,
                    options = StreamExtractOptions(tier = tier),
                    clients = YouTubeClientStrategy.FALLBACK_CHAIN,
                    timeoutMs = FULL_PATH_TIMEOUT_MS,
                    poTokenResult = poTokenResult,
                )
            if (full.info != null) {
                recordStreamSuccess(streamCacheManager, providerId, traceId, rawId, full.info, variant)
                return ProviderResult.Success(full.info.url)
            }

            val lastErrorMessage = full.lastError.ifBlank { "Unknown player error" }
            DiagnosticLogger.logError(traceId, "STREAM_RESOLUTION_FAILED", lastErrorMessage)
            return ProviderResult.Error(
                message = "Failed to resolve stream for $rawId: $lastErrorMessage",
                cause = PlaybackException.StreamResolutionFailed(lastErrorMessage),
            )
        }

        override suspend fun relatedTracks(
            trackId: String,
            limit: Int,
        ): ProviderResult<List<Track>> {
            val rawId = ProviderId.rawSourceId(providerId, trackId)
            return runCatching {
                // The song's radio, page after page (about 25 songs each) until [limit], like the YouTube Music
                // app keeps playing one radio instead of starting a new one from each song.
                val tracks = LinkedHashMap<String, Track>()
                var json = api.next(NextRequest.radio(rawId))
                var pages = 1
                while (true) {
                    json.toRadioTrackList()
                        .filter { ProviderId.rawSourceId(providerId, it.id) != rawId }
                        .forEach { tracks.putIfAbsent(it.id, it) }
                    val more = json.radioContinuation()
                    if (tracks.size >= limit || more == null || pages >= MAX_RADIO_PAGES) break
                    json = runCatching { api.next(NextRequest.radioPage(more)) }.getOrNull() ?: break
                    pages++
                }
                ProviderResult.Success(tracks.values.take(limit))
            }.getOrElse { e ->
                ProviderResult.Error(
                    message = "Radio failed for $rawId: ${e.message}",
                    cause = e,
                )
            }
        }

        /** Tries [clients] in order; returns the first playable audio format and the last error seen. */
        private suspend fun resolveWithInnerTube(
            rawId: String,
            traceId: String,
            options: StreamExtractOptions,
            clients: List<YouTubeClientConfig>,
            timeoutMs: Long,
            poTokenResult: PoTokenResult?,
        ): InnerTubeAttempt {
            var lastErrorMessage = ""
            val info =
                withTimeoutOrNull(timeoutMs) {
                    for (clientConfig in clients) {
                        DiagnosticLogger.logPlayerRequest(traceId, clientConfig.name, rawId)
                        val requestResult =
                            runCatching {
                                api.player(
                                    body =
                                        PlayerRequest.forClient(
                                            videoId = rawId,
                                            config = clientConfig,
                                            poToken = poTokenResult?.poToken,
                                            visitorData = poTokenResult?.visitorData,
                                        ),
                                    userAgent = clientConfig.userAgent,
                                )
                            }
                        val playerResp = requestResult.getOrNull()
                        if (playerResp == null) {
                            lastErrorMessage =
                                requestResult.exceptionOrNull()?.message ?: "HTTP failure"
                            DiagnosticLogger.logPlayerResponse(
                                traceId,
                                clientConfig.name,
                                "HTTP_ERROR: $lastErrorMessage",
                            )
                            continue
                        }

                        val status = playerResp.playabilityStatus?.status ?: "OK"
                        DiagnosticLogger.logPlayerResponse(traceId, clientConfig.name, status)
                        if (status == "LOGIN_REQUIRED" || status == "UNPLAYABLE" || status == "ERROR") {
                            lastErrorMessage = playerResp.playabilityStatus?.reason ?: status
                            if (status == "LOGIN_REQUIRED") {
                                DiagnosticLogger.logError(traceId, "BOT_CHECK_FAILED", lastErrorMessage)
                            }
                            continue
                        }

                        val streamingData = playerResp.streamingData
                        if (streamingData == null) {
                            lastErrorMessage = "No streamingData in player response"
                            continue
                        }

                        val extracted =
                            StreamUrlDeobfuscator.extractAudioStream(
                                streamingData = streamingData,
                                traceId = traceId,
                                tier = options.tier,
                                preferMp4Container = options.preferMp4Container,
                            )
                        if (extracted != null) {
                            return@withTimeoutOrNull extracted.copy(userAgent = clientConfig.userAgent)
                        }
                        lastErrorMessage = "No playable audio format in player response"
                    }
                    null
                }
            return InnerTubeAttempt(info, lastErrorMessage)
        }

        /** Bitrate (kbps) of the stream extracted for [trackId], if it's still cached. */
        fun cachedBitrateKbps(
            trackId: String,
            streamUrl: String,
        ): Int? =
            streamCacheManager.findByUrl(providerId, ProviderId.rawSourceId(providerId, trackId), streamUrl)
                ?.bitrate
                ?.takeIf { it > 0 }
                ?.div(BITS_PER_KBIT)

        /** Matching HTTP User-Agent for the client that produced [streamUrl], preventing CDN 403s. */
        fun cachedUserAgent(
            trackId: String,
            streamUrl: String,
        ): String? =
            streamCacheManager.findByUrl(providerId, ProviderId.rawSourceId(providerId, trackId), streamUrl)
                ?.userAgent

        /** Next resolve for [trackId] will drop cached URL and ask PRIMARY for the alternate MP4/AAC stream. */
        fun preferAlternateFormat(trackId: String) {
            val rawId = ProviderId.rawSourceId(providerId, trackId)
            preferMp4Once.add(rawId)
            streamCacheManager.invalidate(providerId, rawId)
        }

        fun invalidateCache(trackId: String) {
            val rawId = ProviderId.rawSourceId(providerId, trackId)
            bypassFastPathOnce.add(rawId)
            visionOsStreamResolver?.invalidateVisitorData()
            streamCacheManager.invalidate(providerId, rawId)
        }

        override suspend fun playlists(): ProviderResult<List<Playlist>> {
            return ProviderResult.Success(emptyList())
        }

        override suspend fun queue(): ProviderResult<List<Track>> {
            return ProviderResult.Success(emptyList())
        }
    }

private data class StreamExtractOptions(
    val tier: StreamTier,
    val preferMp4Container: Boolean = false,
)

private data class InnerTubeAttempt(
    val info: ExtractedStreamInfo?,
    val lastError: String,
)

@Suppress("LongParameterList")
private fun recordStreamSuccess(
    streamCacheManager: StreamCacheManager,
    providerId: String,
    traceId: String,
    rawId: String,
    extracted: ExtractedStreamInfo,
    variant: String,
) {
    DiagnosticLogger.logStreamFormatSelected(
        traceId = traceId,
        itag = extracted.itag,
        mimeType = extracted.mimeType,
        bitrate = extracted.bitrate,
    )
    DiagnosticLogger.logStreamUrlResolved(
        traceId = traceId,
        host = extracted.host,
        itag = extracted.itag,
        mimeType = extracted.mimeType,
        expiresAtMs = extracted.expiresAtMs,
    )
    streamCacheManager.put(providerId, rawId, extracted, variant)
}

private const val BITS_PER_KBIT = 1000
private const val FAST_PATH_TIMEOUT_MS = 5_000L
private const val MAX_RADIO_PAGES = 4
private const val FULL_PATH_TIMEOUT_MS = 20_000L
