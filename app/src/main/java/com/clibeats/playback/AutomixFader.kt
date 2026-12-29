@file:Suppress("MagicNumber")

package com.clibeats.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Automix's gain stage, after the EQ: fades the end of a song out and the next one in, without touching the
 * player volume the user sets. It also measures how long the audio has been near-silent, so Automix can move
 * on when a song ends in a long quiet tail.
 *
 * Gain changes are ramped per sample (no clicks) and the level is kept across flushes (seeks, song changes).
 */
@OptIn(UnstableApi::class)
@Singleton
class AutomixFader
    @Inject
    constructor() : BaseAudioProcessor() {
        @Volatile private var targetGain = 1f

        @Volatile private var rampMs = 0L

        @Volatile private var requestId = 0
        private var appliedRequest = 0
        private var gain = 1f
        private var step = 1f
        private var quietFrames = 0L

        /** Whether silence-tail scanning is needed (off when Automix is disabled or far from track end). */
        @Volatile var monitorSilence: Boolean = true

        /** How long the latest stretch of near-silent audio has lasted, in ms (0 while there's sound). */
        @Volatile var quietMs: Long = 0L
            private set

        /** Moves the gain to [target] (0..1) over [durationMs]; 0 jumps there at once. */
        fun fadeTo(
            target: Float,
            durationMs: Long,
        ) {
            targetGain = target.coerceIn(0f, 1f)
            rampMs = durationMs.coerceAtLeast(0L)
            requestId++
        }

        override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
            when (inputAudioFormat.encoding) {
                C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
                else -> AudioFormat.NOT_SET
            }

        override fun queueInput(inputBuffer: ByteBuffer) {
            if (!inputBuffer.hasRemaining()) return
            val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
            val rate = inputAudioFormat.sampleRate.coerceAtLeast(1)
            if (appliedRequest != requestId) {
                appliedRequest = requestId
                val frames = rampMs * rate / 1000
                if (frames <= 0) gain = targetGain
                step = if (frames <= 0) 1f else (abs(targetGain - gain) / frames).coerceAtLeast(MIN_STEP)
            }
            val target = targetGain
            val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.LITTLE_ENDIAN)
            val passThrough = gain == 1f && target == 1f
            if (passThrough && !monitorSilence) {
                quietFrames = 0L
                quietMs = 0L
                output.put(inputBuffer)
                output.flip()
                return
            }
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
            val floating = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
            val bytes = if (floating) Float.SIZE_BYTES else Short.SIZE_BYTES
            while (inputBuffer.remaining() >= channels * bytes) {
                var peak = 0.0
                repeat(channels) {
                    peak = maxOf(peak, samplePeak(inputBuffer, output, floating))
                }
                quietFrames = if (peak < QUIET_LEVEL) quietFrames + 1 else 0
                if (gain != target) gain = if (gain < target) minOf(target, gain + step) else maxOf(target, gain - step)
            }
            // A stray odd byte (never in valid PCM) is passed through so the buffer stays consumed.
            while (inputBuffer.hasRemaining()) output.put(inputBuffer.get())
            quietMs = quietFrames * 1000 / rate
            output.flip()
        }

        private fun samplePeak(
            input: ByteBuffer,
            output: ByteBuffer,
            floating: Boolean,
        ): Double =
            if (floating) {
                val sample = input.float
                output.putFloat(sample * gain)
                abs(sample) * PCM_SCALE
            } else {
                val sample = input.short.toInt()
                output.putShort((sample * gain).roundToInt().toShort())
                abs(sample.toDouble())
            }

        private companion object {
            /** About -50 dBFS: room tone and fade tails, not quiet passages of music. */
            const val QUIET_LEVEL = 100
            const val MIN_STEP = 1e-6f
        }
    }
