package com.clibeats.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(UnstableApi::class)
class AutomixFaderTest {
    private val fader = AutomixFader()

    @Before
    fun setUp() {
        // 1 kHz mono keeps the numbers easy: one frame per millisecond.
        fader.configure(AudioFormat(1_000, 1, C.ENCODING_PCM_16BIT))
        fader.flush()
    }

    private fun run(vararg samples: Short): List<Short> {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { input.putShort(it) }
        input.flip()
        fader.queueInput(input)
        val output = fader.output.order(ByteOrder.LITTLE_ENDIAN)
        return List(output.remaining() / 2) { output.short }
    }

    @Test
    fun `passes audio through untouched at full level`() {
        assertThat(run(1000, -2000, 3000)).containsExactly(1000.toShort(), (-2000).toShort(), 3000.toShort()).inOrder()
    }

    @Test
    fun `a fade with no duration silences at once`() {
        fader.fadeTo(0f, 0L)
        assertThat(run(1000, 1000)).containsExactly(0.toShort(), 0.toShort())
    }

    @Test
    fun `a timed fade ramps down sample by sample`() {
        fader.fadeTo(0f, 4L)
        val out = run(1000, 1000, 1000, 1000, 1000, 1000)
        assertThat(out.first()).isEqualTo(1000.toShort())
        assertThat(out.zipWithNext().all { (a, b) -> b <= a }).isTrue()
        assertThat(out.last()).isEqualTo(0.toShort())
    }

    @Test
    fun `measures how long the audio has been quiet`() {
        run(*ShortArray(1_500) { 10 })
        assertThat(fader.quietMs).isEqualTo(1_500)
        run(5_000)
        assertThat(fader.quietMs).isEqualTo(0)
    }
}
