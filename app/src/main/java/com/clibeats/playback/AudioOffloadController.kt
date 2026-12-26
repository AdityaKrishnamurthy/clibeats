@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import androidx.annotation.OptIn
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.clibeats.data.preferences.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Enables Android hardware DSP audio offload whenever neither the PCM equalizer nor Automix needs
 * software PCM access, allowing the application processor to sleep during screen-off playback.
 */
@OptIn(UnstableApi::class)
@Singleton
class AudioOffloadController
    @Inject
    constructor(
        private val player: ExoPlayer,
        preferences: AppPreferences,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        init {
            scope.launch {
                combine(
                    preferences.equalizerEnabled,
                    preferences.automix,
                    preferences.batterySaver,
                ) { eqOn, automixOn, batterySaverOn -> batterySaverOn || (!eqOn && !automixOn) }
                    .distinctUntilChanged()
                    .collect(::applyOffloadMode)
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
