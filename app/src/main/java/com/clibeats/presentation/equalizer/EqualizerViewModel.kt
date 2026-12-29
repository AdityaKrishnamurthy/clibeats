package com.clibeats.presentation.equalizer

import android.content.Context
import androidx.lifecycle.ViewModel
import com.clibeats.domain.model.EqualizerPreset
import com.clibeats.domain.model.EqualizerState
import com.clibeats.playback.EqualizerController
import com.clibeats.presentation.component.Notices
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class EqualizerViewModel
    @Inject
    constructor(
        private val controller: EqualizerController,
        private val notices: Notices = Notices(),
    ) : ViewModel() {
        val spectrum = controller.spectrum
        val state: StateFlow<EqualizerState> = controller.state

        fun setEnabled(enabled: Boolean) = controller.setEnabled(enabled)

        fun setPreset(preset: EqualizerPreset) = controller.setPreset(preset)

        fun setBand(
            index: Int,
            gainDb: Float,
        ) = controller.setBand(index, gainDb)

        fun previewGains(gainsDb: List<Float>) = controller.previewGains(gainsDb)

        fun discardPreview() = controller.discardPreview()

        fun stepBand(
            index: Int,
            deltaDb: Float,
        ) {
            controller.setBand(index, state.value.gainsDb.getOrNull(index)?.plus(deltaDb) ?: deltaDb)
        }

        fun stepPreamp(deltaDb: Float) {
            controller.setPreamp(state.value.preampDb + deltaDb)
        }

        fun reset() {
            controller.setPreset(EqualizerPreset.FLAT)
            controller.setPreamp(0f)
            notices.show("Equalizer reset")
        }

        fun openSystemPanel(context: Context): Boolean {
            val intent = controller.systemPanelIntent() ?: return false
            return runCatching { context.startActivity(intent) }.isSuccess
        }
    }
