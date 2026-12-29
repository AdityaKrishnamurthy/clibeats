@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.clibeats.data.cache.MediaCaches
import com.clibeats.data.network.StreamQualityPolicy
import com.clibeats.di.NetworkModule
import com.clibeats.domain.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Pre-fetches the first ~96 KB (~5 seconds of audio + container header) of top visible/upcoming
 * tracks directly into Media3's [MediaCaches.songCache] under the quality-scoped cache key.
 *
 * This yields two latency wins:
 * 1. Tapping a pre-buffered track starts audio from flash in ~100-200 ms with zero network wait.
 * 2. Warming the head bytes also keeps a live HTTP/2 + TLS 1.3 connection to the regional
 *    `googlevideo.com` CDN node in [okHttpClient]'s connection pool, shaving 150-300 ms off cold taps.
 */
@OptIn(UnstableApi::class)
@Singleton
class StreamPrebufferer
    @Inject
    constructor(
        @Named(NetworkModule.MEDIA_STREAMING_QUALIFIER) private val okHttpClient: OkHttpClient,
        private val mediaCaches: dagger.Lazy<MediaCaches>,
        private val streamQualityPolicy: StreamQualityPolicy,
    ) {
        private val activeKeys = ConcurrentHashMap.newKeySet<String>()

        private val cacheDataSourceFactory: CacheDataSource.Factory by lazy {
            CacheDataSource.Factory()
                .setCache(mediaCaches.get().songCache)
                .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(okHttpClient))
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        }

        suspend fun prebufferHead(
            track: Track,
            streamUrl: String,
            userAgent: String,
        ) {
            if (streamQualityPolicy.isBatterySaver || streamUrl.isBlank()) return
            val placeholderUri = TrackUriResolver.placeholderUri(track)
            val cacheKey = streamQualityPolicy.cacheKey(placeholderUri)
            if (!activeKeys.add(cacheKey)) return
            try {
                withContext(Dispatchers.IO) {
                    val cache = mediaCaches.get().songCache
                    val alreadyCached =
                        runCatching { cache.getCachedBytes(cacheKey, 0L, PREBUFFER_BYTES) }.getOrDefault(0L)
                    if (alreadyCached >= PREBUFFER_BYTES) return@withContext
                    val dataSpec =
                        DataSpec.Builder()
                            .setUri(Uri.parse(streamUrl))
                            .setKey(cacheKey)
                            .setPosition(0L)
                            .setLength(PREBUFFER_BYTES)
                            .setHttpRequestHeaders(mapOf("User-Agent" to userAgent))
                            .build()
                    val dataSource = cacheDataSourceFactory.createDataSource()
                    runCatching {
                        CacheWriter(dataSource, dataSpec, ByteArray(COPY_BUFFER_BYTES), null).cache()
                    }
                }
            } finally {
                activeKeys.remove(cacheKey)
            }
        }

        companion object {
            /** ~96 KB covers WebM/MP4 headers + Cues/sidx + ~5 seconds of 128 kbps audio. */
            const val PREBUFFER_BYTES = 98_304L
            private const val COPY_BUFFER_BYTES = 16_384
        }
    }
