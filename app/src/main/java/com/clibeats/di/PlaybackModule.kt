@file:Suppress("ForbiddenImport", "LongParameterList")

package com.clibeats.di

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioOffloadSupportProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.clibeats.data.cache.MediaCaches
import com.clibeats.data.local.dao.DownloadedTrackDao
import com.clibeats.data.network.StreamQualityPolicy
import com.clibeats.data.provider.youtube.VisionOsStreamResolver
import com.clibeats.playback.AutomixFader
import com.clibeats.playback.DeferredDataSourceFactory
import com.clibeats.playback.LocalOrRemoteMediaSourceFactory
import com.clibeats.playback.PcmEqualizer
import com.clibeats.playback.StreamResolver
import com.clibeats.playback.TrackUriResolver
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PlaybackModule {
    // Generous buffers ride out googlevideo's slow-trickle throttling: with only ~15 s of
    // headroom a single throttled burst drains the buffer and stalls playback mid-song.
    private const val MIN_BUFFER_MS = 30_000
    private const val MAX_BUFFER_MS = 120_000
    private const val BUFFER_FOR_PLAYBACK_MS = 500

    // After a stall, wait for 2.5 s of audio before resuming so a weak network does not stutter on and off.
    private const val BUFFER_AFTER_REBUFFER_MS = 2_500

    @Provides
    @Singleton
    fun provideAudioAttributes(): AudioAttributes =
        AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

    @OptIn(UnstableApi::class)
    @Provides
    @Singleton
    fun provideExoPlayer(
        @ApplicationContext context: Context,
        audioAttributes: AudioAttributes,
        @Named(NetworkModule.MEDIA_STREAMING_QUALIFIER) okHttpClient: OkHttpClient,
        streamResolver: dagger.Lazy<StreamResolver>,
        mediaCaches: dagger.Lazy<MediaCaches>,
        downloadedTrackDao: dagger.Lazy<DownloadedTrackDao>,
        streamQualityPolicy: StreamQualityPolicy,
        equalizer: PcmEqualizer,
        automix: AutomixFader,
    ): ExoPlayer {
        // Start playback after 0.5s of audio instead of Media3's 2.5s default.
        val loadControl =
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    MIN_BUFFER_MS,
                    MAX_BUFFER_MS,
                    BUFFER_FOR_PLAYBACK_MS,
                    BUFFER_AFTER_REBUFFER_MS,
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        // Reuse the app's OkHttp pool with the VisionOS client User-Agent so YouTube CDN nodes
        // accept full-song streams with HTTP 200 (zero 403s) and keep warm TLS/HTTP2 sessions.
        val httpFactory =
            OkHttpDataSource.Factory(okHttpClient)
                .setUserAgent(VisionOsStreamResolver.currentUserAgent())
        // The resolver can also answer with a downloaded or cached file (file://), which plain HTTP can't
        // open; DefaultDataSource opens files itself and hands http(s) to the OkHttp factory.
        val resolvingFactory =
            ResolvingDataSource.Factory(
                DefaultDataSource.Factory(context, httpFactory),
                TrackUriResolver(streamResolver, downloadedTrackDao),
            )
        // Remote audio goes through the song cache. The cache key is the stable placeholder/track URI,
        // so a cached song replays without re-resolving (or any network). Local files skip the cache.
        // The cache is opened on first use, not while the player is being built at app start.
        val cachedFactory =
            DeferredDataSourceFactory {
                CacheDataSource.Factory()
                    .setCache(mediaCaches.get().songCache)
                    .setCacheKeyFactory { dataSpec ->
                        dataSpec.key ?: streamQualityPolicy.cacheKey(dataSpec.uri)
                    }
                    .setUpstreamDataSourceFactory(resolvingFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            }
        val mediaSourceFactory =
            LocalOrRemoteMediaSourceFactory(
                local = DefaultMediaSourceFactory(DefaultDataSource.Factory(context)),
                remote = DefaultMediaSourceFactory(cachedFactory),
            )
        val renderersFactory =
            object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ): AudioSink =
                    DefaultAudioSink.Builder(context)
                        .setAudioProcessors(arrayOf(equalizer, automix))
                        .setAudioOffloadSupportProvider(DefaultAudioOffloadSupportProvider(context))
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .build()
            }
        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
    }
}
