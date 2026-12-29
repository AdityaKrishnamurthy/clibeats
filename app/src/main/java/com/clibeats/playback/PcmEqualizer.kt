@file:Suppress("MagicNumber", "TooManyFunctions")

package com.clibeats.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.clibeats.domain.model.EQUALIZER_BANDS_HZ
import com.clibeats.domain.model.EqualizerState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh

/** Applies the app's EQ to decoded PCM before AudioTrack and system effects. */
@OptIn(UnstableApi::class)
@Singleton
class PcmEqualizer
    @Inject
    constructor() : BaseAudioProcessor() {
        @Volatile private var requested = EqualizerState()

        @Volatile private var requestedBoostDb = 0f
        private val _boostActive = MutableStateFlow(false)
        val boostActive = _boostActive.asStateFlow()
        private val levels = MutableStateFlow(FloatArray(28))
        val spectrum = levels.asStateFlow()
        private var analyzer: OutputSpectrum? = null
        private var applied = EqualizerState()
        private var appliedBoostDb = 0f
        private var current: Curve? = null
        private var previous: Curve? = null
        private var fadeFrames = 0
        private var fadeLength = 1
        private var limiter = 1.0
        private var release = 0.0
        private var frame = DoubleArray(0)

        fun update(state: EqualizerState) {
            requested = state
        }

        /** Sets extra post-100% volume boost in dB (0..[MAX_VOLUME_BOOST_DB]), independent of EQ on/off. */
        fun setVolumeBoostDb(gainDb: Float) {
            val clamped = gainDb.takeIf(Float::isFinite)?.coerceIn(0f, MAX_VOLUME_BOOST_DB) ?: 0f
            requestedBoostDb = clamped
            _boostActive.value = clamped > 0f
        }

        override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
            when (inputAudioFormat.encoding) {
                C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
                else -> AudioFormat.NOT_SET
            }

        override fun onFlush() {
            analyzer = null
            levels.value = FloatArray(28)
            applied = requested
            appliedBoostDb = requestedBoostDb
            current = buildCurve(applied, appliedBoostDb)
            previous = null
            fadeFrames = 0
            fadeLength = (inputAudioFormat.sampleRate / 50).coerceAtLeast(1)
            release = exp(-1.0 / (inputAudioFormat.sampleRate * 0.060))
            limiter = 1.0
            frame = DoubleArray(inputAudioFormat.channelCount.coerceAtLeast(0))
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            // Media3 drains the pipeline with the shared empty buffer, which is also this processor's output
            // buffer until real audio arrives: copying it into itself throws and fails playback.
            if (!inputBuffer.hasRemaining()) return
            val next = requested
            val nextBoost = requestedBoostDb
            if ((next != applied || nextBoost != appliedBoostDb) && fadeFrames == 0) {
                applied = next
                appliedBoostDb = nextBoost
                previous = current
                current = buildCurve(next, nextBoost)
                if (previous != null || current != null) fadeFrames = fadeLength
            }
            val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.LITTLE_ENDIAN)
            if (current == null && fadeFrames == 0) {
                output.put(inputBuffer)
            } else {
                inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                while (inputBuffer.hasRemaining()) processFrame(inputBuffer, output)
            }
            output.flip()
            if (levels.subscriptionCount.value > 0 && frame.isNotEmpty()) {
                val meter = analyzer ?: OutputSpectrum(inputAudioFormat.sampleRate, frame.size).also { analyzer = it }
                meter.read(output, floating) { levels.value = it }
            } else {
                analyzer = null
            }
        }

        private val floating get() = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT

        private fun processFrame(
            input: ByteBuffer,
            output: ByteBuffer,
        ) {
            val oldMix = fadeFrames.toDouble() / fadeLength
            var peak = 0.0
            for (channel in frame.indices) {
                val dry = if (floating) input.float * PCM_SCALE else input.short.toDouble()
                val wet = current?.sample(dry, channel) ?: dry
                val sample =
                    if (fadeFrames == 0) {
                        wet
                    } else {
                        val old = previous?.sample(dry, channel) ?: dry
                        wet + (old - wet) * oldMix
                    }
                frame[channel] = sample
                peak = maxOf(peak, abs(sample))
            }
            // Limit all channels together to preserve their balance when boosts would exceed PCM range.
            val ceiling = if (floating) PCM_SCALE else Short.MAX_VALUE.toDouble()
            limiter = minOf(1 - (1 - limiter) * release, ceiling / maxOf(peak, 1.0))
            for (sample in frame) {
                val value = sample * limiter
                if (floating) {
                    output.putFloat((value / PCM_SCALE).toFloat())
                } else {
                    output.putShort(value.roundToInt().toShort())
                }
            }
            if (fadeFrames > 0 && --fadeFrames == 0) {
                previous = null
                if (current == null) limiter = 1.0
            }
        }

        private fun buildCurve(
            state: EqualizerState,
            boostDb: Float,
        ): Curve? {
            val safeBoost = boostDb.takeIf(Float::isFinite)?.coerceIn(0f, MAX_VOLUME_BOOST_DB) ?: 0f
            return if (inputAudioFormat == AudioFormat.NOT_SET || (!state.enabled && safeBoost == 0f)) {
                null
            } else {
                equalizedCurve(state, safeBoost)
            }
        }

        private fun equalizedCurve(
            state: EqualizerState,
            boostDb: Float,
        ): Curve? {
            val sampleRate = inputAudioFormat.sampleRate
            val filters =
                if (!state.enabled) {
                    emptyArray()
                } else {
                    EQUALIZER_BANDS_HZ.mapIndexedNotNull { index, hz ->
                        val gain = state.gainsDb.getOrNull(index)?.takeIf(Float::isFinite) ?: 0f
                        if (gain == 0f || hz >= sampleRate / 2.0) {
                            null
                        } else {
                            PeakFilter(hz, gain, sampleRate, inputAudioFormat.channelCount)
                        }
                    }.toTypedArray()
                }
            val eqPreamp = if (state.enabled) state.preampDb.takeIf(Float::isFinite) ?: 0f else 0f
            return curve(filters, eqPreamp + boostDb)
        }

        private fun curve(
            filters: Array<PeakFilter>,
            gainDb: Float,
        ): Curve? = if (filters.isEmpty() && gainDb == 0f) null else Curve(filters, 10.0.pow(gainDb / 20.0))

        companion object {
            const val MAX_VOLUME_BOOST_DB = 12f
        }
    }

private class Curve(
    private val filters: Array<PeakFilter>,
    private val preamp: Double,
) {
    fun sample(
        input: Double,
        channel: Int,
    ): Double {
        var output = input * preamp
        for (filter in filters) output = filter.sample(output, channel)
        return output
    }
}

/** Peaking biquad from the Audio EQ Cookbook, with separate sample history for each channel. */
private class PeakFilter(
    hz: Int,
    gainDb: Float,
    sampleRate: Int,
    channels: Int,
) {
    private val omega = 2 * PI * hz / sampleRate
    private val amplitude = 10.0.pow(gainDb / 40.0)
    private val sinOmega = sin(omega)

    // Overlap adjacent bands and compensate for narrowing at the top of the digital frequency range.
    private val bandwidth = 1.33
    private val warp = (omega / sinOmega).coerceAtMost(4.0)
    private val alpha = sinOmega * sinh(ln(2.0) / 2.0 * bandwidth * warp)
    private val a0 = 1 + alpha / amplitude
    private val b0 = (1 + alpha * amplitude) / a0
    private val b1 = -2 * cos(omega) / a0
    private val b2 = (1 - alpha * amplitude) / a0
    private val a2 = (1 - alpha / amplitude) / a0
    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)

    fun sample(
        input: Double,
        channel: Int,
    ): Double {
        val output = b0 * input + z1[channel]
        z1[channel] = b1 * (input - output) + z2[channel]
        z2[channel] = b2 * input - a2 * output
        return output
    }
}
