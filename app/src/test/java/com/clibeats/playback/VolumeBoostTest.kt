@file:Suppress("MagicNumber")

package com.clibeats.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.clibeats.domain.model.EqualizerState
import com.clibeats.presentation.player.effectiveVolumePercent
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(UnstableApi::class)
class VolumeBoostTest {
    @Test
    fun pcmVolumeBoostAmplifiesWhenEqualizerIsDisabledAndReturnsToBitExactOnReset() {
        val eq = PcmEqualizer()
        eq.update(EqualizerState(enabled = false))
        eq.configure(AudioFormat(SAMPLE_RATE, 2, C.ENCODING_PCM_16BIT))
        eq.flush()

        val mono = ShortArray(SAMPLE_RATE) { (1_000 * sin(2 * PI * 1_000 * it / SAMPLE_RATE)).roundToInt().toShort() }
        val stereo = ShortArray(mono.size * 2) { mono[it / 2] }

        assertThat(eq.boostActive.value).isFalse()
        assertArrayEquals(stereo, eq.render(stereo))

        // +6 dB boost (~2x amplitude) while EQ stays OFF
        eq.setVolumeBoostDb(6f)
        assertThat(eq.boostActive.value).isTrue()
        val boosted = eq.render(stereo)
        val measuredDb = 20.0 * log10(rmsRatio(boosted, stereo))
        assertEquals(6.0, measuredDb, 0.15)

        // Reset back to 0 dB -> passthrough after fade completes
        eq.setVolumeBoostDb(0f)
        assertThat(eq.boostActive.value).isFalse()
        val reset = eq.render(stereo)
        assertArrayEquals(stereo.takeLast(SAMPLE_RATE).toShortArray(), reset.takeLast(SAMPLE_RATE).toShortArray())
    }

    @Test
    fun pcmVolumeBoostLimitsHotSignalsAtMax12DbWithoutWrapping() {
        val eq = PcmEqualizer()
        eq.update(EqualizerState(enabled = false))
        eq.setVolumeBoostDb(PcmEqualizer.MAX_VOLUME_BOOST_DB)
        eq.configure(AudioFormat(SAMPLE_RATE, 2, C.ENCODING_PCM_16BIT))
        eq.flush()

        val hot = ShortArray(SAMPLE_RATE * 2) { if (it % 2 == 0) 30_000 else -15_000 }
        val result = eq.render(hot)
        assertEquals(32_767, result.last { it > 0 }.toInt())
        assertEquals(-16_383.5, result.last().toDouble(), 0.5)
    }

    @Test
    fun pcmVolumeBoostWorksIn32BitFloatModeAndClampsInvalidValues() {
        val eq = PcmEqualizer()
        eq.setVolumeBoostDb(99f)
        assertThat(eq.boostActive.value).isTrue()
        eq.setVolumeBoostDb(Float.NaN)
        assertThat(eq.boostActive.value).isFalse()

        eq.setVolumeBoostDb(6f)
        eq.configure(AudioFormat(SAMPLE_RATE, 2, C.ENCODING_PCM_FLOAT))
        eq.flush()

        val input = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
        input.putFloat(0.1f).putFloat(-0.1f).flip()
        eq.queueInput(input)
        val out = eq.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0.199526f, out.float, 0.001f)
        assertEquals(-0.199526f, out.float, 0.001f)
    }

    @Test
    fun playerAdapterVolumeBoostCoordinatesPlayerVolumeEqualizerAndReset() {
        val exoPlayer: ExoPlayer = mock()
        whenever(exoPlayer.volume).thenReturn(0.7f)
        val eq = PcmEqualizer()
        val adapter = PlayerAdapter(exoPlayer, mock(), mock<Context>(), pcmEqualizer = eq)

        adapter.setVolumeBoost(0.5f)
        verify(exoPlayer).volume = 1f
        assertThat(adapter.volumeBoost.value).isEqualTo(0.5f)
        assertThat(eq.boostActive.value).isTrue()

        // Lowering base volume below 100% automatically clears boost
        adapter.setVolume(0.8f)
        assertThat(adapter.volumeBoost.value).isEqualTo(0f)
        assertThat(eq.boostActive.value).isFalse()
        verify(exoPlayer).volume = 0.8f

        // Boosting again then resetting returns to 100% with 0 boost
        adapter.setVolumeBoost(1f)
        assertThat(eq.boostActive.value).isTrue()
        adapter.resetVolumeBoost()
        assertThat(adapter.volumeBoost.value).isEqualTo(0f)
        assertThat(eq.boostActive.value).isFalse()
    }

    @Test
    fun effectiveVolumePercentCoversNormalAndBoostedRanges() {
        assertThat(effectiveVolumePercent(0f, 0f)).isEqualTo(0)
        assertThat(effectiveVolumePercent(0.65f, 0f)).isEqualTo(65)
        assertThat(effectiveVolumePercent(1f, 0f)).isEqualTo(100)
        assertThat(effectiveVolumePercent(1f, 0.5f)).isEqualTo(150)
        assertThat(effectiveVolumePercent(1f, 1f)).isEqualTo(200)
    }

    private fun PcmEqualizer.render(samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { input.putShort(it) }
        input.flip()
        queueInput(input)
        val result = getOutput().order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(result.remaining() / Short.SIZE_BYTES) { result.short }
    }

    private fun rmsRatio(
        processed: ShortArray,
        original: ShortArray,
    ): Double {
        val indices = SAMPLE_RATE until original.size step 2

        fun power(samples: ShortArray): Double =
            indices.sumOf {
                val s = samples[it].toDouble()
                s * s
            }
        return sqrt(power(processed) / power(original))
    }

    companion object {
        private const val SAMPLE_RATE = 48_000
    }
}
