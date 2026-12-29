@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig

/** Only request an exact format advertised by the currently selected USB output. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@androidx.annotation.OptIn(UnstableApi::class)
internal class UsbMixer(
    private val manager: AudioManager,
    private val attributes: AudioAttributes,
) {
    private var selected: AudioDeviceInfo? = null

    fun apply(config: AudioTrackConfig?): String? =
        runCatching {
            val device =
                if (config == null) {
                    null
                } else {
                    manager.getAudioDevicesForAttributes(attributes)
                        .singleOrNull()?.takeIf { it.type in usbTypes }
                }
            if (device?.id != selected?.id) clear()
            if (device == null || config == null) return@runCatching null
            val match =
                manager.getSupportedMixerAttributes(device).firstOrNull {
                    it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                        it.format.matches(config)
                }
            if (match == null) {
                clear()
                return@runCatching null
            }
            if (manager.getPreferredMixerAttributes(attributes, device) != match &&
                !manager.setPreferredMixerAttributes(attributes, device, match)
            ) {
                clear()
                return@runCatching null
            }
            selected = device
            if (manager.getPreferredMixerAttributes(attributes, device) == match) "Bit-perfect requested" else null
        }.getOrElse {
            clear()
            null
        }

    private fun clear() {
        selected?.let { runCatching { manager.clearPreferredMixerAttributes(attributes, it) } }
        selected = null
    }

    private fun AudioFormat.matches(config: AudioTrackConfig): Boolean =
        encoding == config.encoding && sampleRate == config.sampleRate && channelMask == config.channelConfig
}

private val usbTypes =
    setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)
