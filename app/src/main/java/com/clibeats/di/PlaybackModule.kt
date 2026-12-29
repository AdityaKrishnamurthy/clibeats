@file:Suppress("ForbiddenImport", "LongParameterList")

package com.clibeats.di

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioOffloadSupportProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultAllocator
import com.clibeats.data.cache.MediaCaches
import com.clibeats.data.local.dao.DownloadedTrackDao
import com.clibeats.data.network.StreamQualityPolicy
import com.clibeats.data.provider.youtube.VisionOsStreamResolver
import com.clibeats.playback.AutomixFader
import com.clibeats.playback.ChunkedHttpDataSource
import com.clibeats.playback.DeferredDataSourceFactory
import com.clibeats.playback.LocalOrRemoteMediaSourceFactory
import com.clibeats.playback.PcmEqualizer
import com.clibeats.playback.PrecisionController
import com.clibeats.playback.PrecisionSink
import com.clibeats.playback.StreamResolver
import com.clibeats.playback.TrackUriResolver
import com.clibeats.playback.highResolution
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
        precision: PrecisionController,
    ): ExoPlayer {
        // Start audio in ~100 ms and continuously buffer up to 5 minutes (capped at 16 MB) so
        // typical 3-5 min songs cache 100% in the first second instead of stalling mid-song on idle sockets.
        val loadControl =
            DefaultLoadControl.Builder()
                .setAllocator(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
                .setBufferDurationsMs(
                    MIN_BUFFER_MS,
                    MAX_BUFFER_MS,
                    START_BUFFER_MS,
                    REBUFFER_MS,
                )
                .setTargetBufferBytes(TARGET_BUFFER_BYTES)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build()
        // Reuse the app's OkHttp pool with the VisionOS client User-Agent and 512 KB range chunks so
        // YouTube CDN nodes burst at full speed (~5 MB/s) instead of throttling unbounded GETs.
        val httpFactory =
            ChunkedHttpDataSource.Factory(
                OkHttpDataSource.Factory(okHttpClient)
                    .setUserAgent(VisionOsStreamResolver.currentUserAgent()),
            )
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
                recovery = DefaultMediaSourceFactory(resolvingFactory),
            )
        val renderersFactory =
            object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ): AudioSink =
                    DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(true)
                        .setAudioProcessors(arrayOf(equalizer, automix))
                        .setAudioOffloadSupportProvider(DefaultAudioOffloadSupportProvider(context))
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .build()

                override fun buildAudioRenderers(
                    context: Context,
                    extensionRendererMode: Int,
                    mediaCodecSelector: MediaCodecSelector,
                    enableDecoderFallback: Boolean,
                    audioSink: AudioSink,
                    eventHandler: Handler,
                    eventListener: AudioRendererEventListener,
                    out: ArrayList<Renderer>,
                ) {
                    val sink = PrecisionSink(audioSink, precision, arrayOf(equalizer, automix))
                    out.add(
                        object : MediaCodecAudioRenderer(
                            context,
                            mediaCodecSelector,
                            enableDecoderFallback,
                            eventHandler,
                            eventListener,
                            sink,
                        ) {
                            override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
                                sink.highResolutionSource = formatHolder.format?.highResolution() == true
                                return super.onInputFormatChanged(formatHolder)
                            }
                        },
                    )
                }
            }
        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build().also(precision::attach)
    }

    private const val MIN_BUFFER_MS = 180_000
    private const val MAX_BUFFER_MS = 300_000
    private const val START_BUFFER_MS = 100
    private const val REBUFFER_MS = 500
    private const val TARGET_BUFFER_BYTES = 16 * 1024 * 1024
}
