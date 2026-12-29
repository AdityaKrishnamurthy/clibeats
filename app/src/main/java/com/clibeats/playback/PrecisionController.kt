@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import androidx.media3.common.AudioAttributes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig
import com.clibeats.data.preferences.AppPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class OutputDetails(
    val app: String = "Unknown",
    val usb: String? = null,
)

@androidx.annotation.OptIn(UnstableApi::class)
@Singleton
class PrecisionController
    @Inject
    constructor(
        @ApplicationContext context: Context,
        attributes: AudioAttributes,
        preferences: AppPreferences,
        private val routes: AudioOutputMonitor,
        pcmEqualizer: PcmEqualizer,
    ) : AnalyticsListener {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val details = MutableStateFlow(OutputDetails())
        val output = details.asStateFlow()
        private val mixer =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.getSystemService(AudioManager::class.java)?.let {
                    UsbMixer(it, attributes.audioAttributesV21.audioAttributes)
                }
            } else {
                null
            }

        // Releases arrive asynchronously with a new config instance, sometimes after the next init.
        private val tracks = mutableListOf<AudioTrackConfig>()
        private val active get() = tracks.lastOrNull()
        private var policy = PrecisionPolicy()

        @Volatile internal var allowFloat = true
            private set

        @Volatile internal var preserveIntegerForUsb = false
            private set

        private val preferencesFlow =
            combine(
                preferences.equalizerEnabled,
                preferences.automix,
                pcmEqualizer.boostActive,
            ) { eq, mix, boost -> PrecisionPolicy(usb = false, effects = eq || mix || boost) }
                .distinctUntilChanged()

        private var attached: ExoPlayer? = null

        internal fun attach(player: ExoPlayer) {
            attached = player
            player.addAnalyticsListener(this)
            player.addListener(
                object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) = refresh(player)

                    override fun onVolumeChanged(volume: Float) = refresh(player)

                    override fun onPlaybackStateChanged(playbackState: Int) = refresh(player)
                },
            )
            scope.launch { routes.current.collect { refresh(player) } }
            scope.launch {
                preferencesFlow.collect { next ->
                    val usbChanged = policy.requestUsb != next.requestUsb
                    policy = next
                    preserveIntegerForUsb = next.requestUsb
                    if (usbChanged && player.playbackState == Player.STATE_READY) {
                        // Rebuild AudioTrack cleanly when switching USB bit-perfect mode.
                        player.stop()
                        player.prepare()
                    }
                    refresh(player)
                }
            }
        }

        internal fun fallback(error: PlaybackException): Boolean {
            val retry = allowFloat && error.errorCode in outputErrors
            if (retry) allowFloat = false
            return retry
        }

        override fun onAudioTrackInitialized(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioTrackConfig,
        ) {
            tracks.add(audioTrackConfig)
            attached?.let(::refresh)
        }

        override fun onAudioTrackReleased(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioTrackConfig,
        ) {
            val index =
                tracks.indexOfFirst {
                    it.encoding == audioTrackConfig.encoding && it.sampleRate == audioTrackConfig.sampleRate &&
                        it.channelConfig == audioTrackConfig.channelConfig
                }
            if (index >= 0) tracks.removeAt(index)
            attached?.let(::refresh)
        }

        private fun refresh(player: ExoPlayer) {
            val config = active
            val request =
                policy.requestUsb && player.isPlaying && player.volume == 1f &&
                    player.playbackParameters.speed == 1f && player.playbackParameters.pitch == 1f
            val usb =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    mixer?.apply(config?.takeIf { request && !it.offload })
                } else {
                    null
                }
            details.value = OutputDetails(config?.description() ?: "Unknown", usb)
        }
    }

private val outputErrors =
    setOf(
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
    )

@androidx.annotation.OptIn(UnstableApi::class)
private fun AudioTrackConfig.description(): String {
    val pcm =
        when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> "32-bit float"
            AudioFormat.ENCODING_PCM_16BIT -> "16-bit PCM"
            AudioFormat.ENCODING_PCM_8BIT -> "8-bit PCM"
            else -> if (offload) "Hardware offload" else "Unknown"
        }
    return "$pcm · $sampleRate Hz"
}
