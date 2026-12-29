@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import androidx.media3.exoplayer.ExoPlayer
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.model.EqualizerPreset
import com.clibeats.domain.model.EqualizerState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Persists the in-app EQ and sends its settings to the player's PCM processor. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Singleton
class EqualizerController
    @Inject
    constructor(
        private val player: ExoPlayer,
        private val preferences: AppPreferences,
        private val processor: PcmEqualizer,
        @ApplicationContext private val context: Context,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val _state = MutableStateFlow(EqualizerState())
        val spectrum = processor.spectrum
        val state: StateFlow<EqualizerState> = _state.asStateFlow()

        init {
            scope.launch {
                combine(
                    preferences.equalizerEnabled,
                    preferences.equalizerPreset,
                    preferences.equalizerGainsDb,
                    preferences.equalizerPreampDb,
                ) { enabled, preset, gains, preamp ->
                    EqualizerState(
                        enabled = enabled,
                        preset = preset,
                        gainsDb = gains,
                        preampDb = preamp,
                    )
                }.distinctUntilChanged()
                    .collect { next ->
                        _state.value = next
                        processor.update(next)
                    }
            }
        }

        fun setEnabled(enabled: Boolean) {
            scope.launch { preferences.setEqualizerEnabled(enabled) }
        }

        fun setPreset(preset: EqualizerPreset) {
            scope.launch { preferences.setEqualizerPreset(preset) }
        }

        fun setBand(
            index: Int,
            gainDb: Float,
        ) {
            scope.launch { preferences.setEqualizerBand(index, gainDb) }
        }

        /** Audition the curve during a drag. The final position is saved once when the finger lifts. */
        fun previewGains(gainsDb: List<Float>) {
            processor.update(state.value.copy(gainsDb = gainsDb))
        }

        fun discardPreview() {
            processor.update(state.value)
        }

        fun setPreamp(gainDb: Float) {
            scope.launch { preferences.setEqualizerPreamp(gainDb) }
        }

        /** Opens the phone's own audio-effects panel (Wavelet, OEM EQ, …) for the current session. */
        fun systemPanelIntent(): Intent? {
            val sessionId = player.audioSessionId
            if (sessionId <= 0) return null
            return Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            }
        }
    }
