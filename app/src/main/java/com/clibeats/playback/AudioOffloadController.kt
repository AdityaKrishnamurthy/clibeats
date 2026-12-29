@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.clibeats.data.preferences.AppPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Enables Android hardware DSP audio offload during screen-off playback or Battery Saver mode
 * (when EQ, volume boost and Automix are off), while keeping screen-on
 * playback on fast single-shot PCM so song starts never incur DSP offload probe overhead.
 */
@OptIn(UnstableApi::class)
@Singleton
class AudioOffloadController
    @Inject
    constructor(
        private val player: ExoPlayer,
        preferences: AppPreferences,
        pcmEqualizer: PcmEqualizer,
        @ApplicationContext private val context: Context,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val powerManager: PowerManager? =
            context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        private val screenOff = MutableStateFlow(powerManager?.isInteractive == false)

        init {
            registerScreenReceiver()
            scope.launch {
                combine(
                    preferences.equalizerEnabled,
                    preferences.automix,
                    preferences.batterySaver,
                    screenOff,
                    pcmEqualizer.boostActive,
                ) { eqOn, automixOn, batterySaverOn, isScreenOff, boostOn ->
                    (batterySaverOn || isScreenOff) && !eqOn && !automixOn && !boostOn
                }
                    .distinctUntilChanged()
                    .collect(::applyOffloadMode)
            }
        }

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
                                Intent.ACTION_SCREEN_OFF -> screenOff.value = true
                                Intent.ACTION_SCREEN_ON -> screenOff.value = false
                            }
                        }
                    },
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }
        }

        private fun applyOffloadMode(allowOffload: Boolean) {
            val offloadPrefs =
                if (allowOffload) {
                    AudioOffloadPreferences.Builder()
                        .setAudioOffloadMode(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                        .setIsGaplessSupportRequired(false)
                        .setIsSpeedChangeSupportRequired(false)
                        .build()
                } else {
                    AudioOffloadPreferences.Builder()
                        .setAudioOffloadMode(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED)
                        .build()
                }
            player.trackSelectionParameters =
                player.trackSelectionParameters
                    .buildUpon()
                    .setAudioOffloadPreferences(offloadPrefs)
                    .build()
        }
    }
