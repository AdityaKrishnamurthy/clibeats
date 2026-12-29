package com.clibeats.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import com.clibeats.domain.model.EQUALIZER_BANDS_HZ
import com.clibeats.domain.model.EqualizerState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(UnstableApi::class)
class PcmEqualizerTest {
    @Test
    fun floatPathRetainsSamplesBelow16BitResolutionThroughEqPreamp() {
        val eq = PcmEqualizer()
        eq.update(EqualizerState(enabled = true, preampDb = 3f))
        eq.configure(AudioFormat(SAMPLE_RATE, 2, C.ENCODING_PCM_FLOAT))
        eq.flush()
        val tiny = 1f / 8388608f
        val input = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
        input.putFloat(tiny).putFloat(-tiny).flip()
        eq.queueInput(input)
        val result = eq.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(tiny * 1.41254f, result.float, 1e-11f)
        assertEquals(-tiny * 1.41254f, result.float, 1e-11f)
    }

    @Test
    fun disabledAndFlatBothPreservePcm() {
        val input = tone(62)
        val processor = processor(EqualizerState())
        assertArrayEquals(input, processor.render(input))
        processor.update(EqualizerState(enabled = true))
        assertArrayEquals(input, processor.render(input))
    }

    @Test
    fun changesFrequencyResponseDuringPlaybackAndKeepsChannelsIndependent() {
        val processor = processor(EqualizerState())
        val bass = tone(62)
        val upper = tone(4_000)
        val stereo = ShortArray(bass.size * 2) { if (it % 2 == 0) bass[it / 2] else upper[it / 2] }
        assertArrayEquals(stereo, processor.render(stereo))
        val eq = EqualizerState(enabled = true).withBandGain(EQUALIZER_BANDS_HZ.indexOf(62), 12f)
        processor.update(eq)
        val boosted = processor.render(stereo)
        assertEquals(3.98, rmsRatio(boosted, stereo, 0), 0.03)
        assertEquals(1.0, rmsRatio(boosted, stereo, 1), 0.01)

        processor.update(eq.copy(enabled = false))
        val bypassed = processor.render(stereo)
        assertArrayEquals(stereo.takeLast(SAMPLE_RATE).toShortArray(), bypassed.takeLast(SAMPLE_RATE).toShortArray())
    }

    @Test
    fun drainingWithTheSharedEmptyBufferBeforeAnyAudioDoesNotThrow() {
        // Media3's pipeline calls queueInput(EMPTY_BUFFER) on getOutput(); this used to fail every song.
        val processor = processor(EqualizerState())
        processor.queueInput(androidx.media3.common.audio.AudioProcessor.EMPTY_BUFFER)
        assertEquals(0, processor.getOutput().remaining())
        val input = tone(62)
        assertArrayEquals(input, processor.render(input))
    }

    @Test
    fun appliesPreampAndLimitsHotSignalsWithoutWrapping() {
        val input = ShortArray(SAMPLE_RATE * 2) { if (it % 2 == 0) 30_000 else -15_000 }
        val result = processor(EqualizerState(enabled = true, preampDb = 12f)).render(input)
        assertEquals(32_767, result.last { it > 0 }.toInt())
        assertEquals(-16_383.5, result.last().toDouble(), 0.5)
    }

    @Test
    fun measuresBoostAndCutAtTheCenterOfEveryBand() {
        for (center in EQUALIZER_BANDS_HZ) {
            assertEquals("+9 dB at $center Hz", 9.0, measuredGainDb(center, center, 9f), 0.12)
            assertEquals("−9 dB at $center Hz", -9.0, measuredGainDb(center, center, -9f), 0.12)
        }
    }

    @Test
    fun bassAndTrebleBoostReachBetweenBandCenters() {
        assertEquals(6.08, measuredGainDb(62, 85, 9f), 0.15)
        assertEquals(5.75, measuredGainDb(8_000, 11_000, 9f), 0.15)
        assertEquals(7.49, measuredGainDb(16_000, 12_000, 9f), 0.15)
    }

    @Test
    fun spectrumTracksOutputGainWithoutConsumingPlaybackSamples() {
        val samples = tone(1_000)
        val stereo = ShortArray(samples.size * 2) { samples[it / 2] }
        val processor = processor(EqualizerState(enabled = true))
        val analyzer = OutputSpectrum(SAMPLE_RATE, 2)

        fun measure(): FloatArray {
            val pcm = ByteBuffer.allocate(stereo.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            processor.render(stereo).forEach { pcm.putShort(it) }
            pcm.flip()
            var result = FloatArray(0)
            analyzer.read(pcm) { result = it }
            assertEquals(0, pcm.position())
            return result
        }

        val flat = measure()
        assertEquals(15, flat.indices.maxBy { flat[it] })
        processor.update(EqualizerState(enabled = true).withBandGain(EQUALIZER_BANDS_HZ.indexOf(1_000), 9f))
        val boosted = measure()
        assertEquals(9f / 72, boosted[15] - flat[15], 0.02f)
    }

    private fun measuredGainDb(
        centerHz: Int,
        signalHz: Int,
        gainDb: Float,
    ): Double {
        val samples = tone(signalHz)
        val stereo = ShortArray(samples.size * 2) { samples[it / 2] }
        val processor = processor(EqualizerState(enabled = true))
        val index = EQUALIZER_BANDS_HZ.indexOf(centerHz)
        processor.update(EqualizerState(enabled = true).withBandGain(index, gainDb))
        return 20 * log10(rmsRatio(processor.render(stereo), stereo, 0))
    }

    private fun processor(state: EqualizerState): PcmEqualizer =
        PcmEqualizer().apply {
            update(state)
            configure(AudioFormat(SAMPLE_RATE, 2, C.ENCODING_PCM_16BIT))
            flush()
        }

    private fun PcmEqualizer.render(samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { input.putShort(it) }
        input.flip()
        queueInput(input)
        val result = getOutput().order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(result.remaining() / Short.SIZE_BYTES) { result.short }
    }

    private fun tone(hz: Int): ShortArray {
        return ShortArray(SAMPLE_RATE) { (1_000 * sin(2 * PI * hz * it / SAMPLE_RATE)).roundToInt().toShort() }
    }

    private fun rmsRatio(
        processed: ShortArray,
        original: ShortArray,
        channel: Int,
    ): Double {
        val indices = (SAMPLE_RATE + channel until original.size step 2)

        fun power(samples: ShortArray): Double =
            indices.sumOf {
                val sample = samples[it].toDouble()
                sample * sample
            }
        return sqrt(power(processed) / power(original))
    }

    companion object {
        private const val SAMPLE_RATE = 48_000
    }
}
