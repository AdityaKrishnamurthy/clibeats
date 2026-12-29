@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.nio.ByteBuffer
import java.nio.ByteOrder

@androidx.annotation.OptIn(UnstableApi::class)
class PrecisionSinkTest {
    private val delegate = mock<AudioSink>()
    private val policy = mock<PrecisionController>()
    private val sink = PrecisionSink(delegate, policy)
    private val wide24 =
        Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(96000).setChannelCount(2).setPcmEncoding(C.ENCODING_PCM_24BIT).build()
    private val pcm16 =
        Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(48000).setChannelCount(2).setPcmEncoding(C.ENCODING_PCM_16BIT).build()

    @Test
    fun promotes16BitStreamOutputTo32BitFloatByDefault() {
        whenever(policy.allowFloat).thenReturn(true)
        whenever(policy.preserveIntegerForUsb).thenReturn(false)
        sink.configure(pcm16, 0, null)
        val format = argumentCaptor<Format>()
        verify(delegate).configure(format.capture(), eq(0), isNull())
        assertThat(format.firstValue.pcmEncoding).isEqualTo(C.ENCODING_PCM_FLOAT)

        val input = ByteBuffer.allocateDirect(4).order(ByteOrder.LITTLE_ENDIAN)
        input.putShort(16384).putShort(-16384).flip()
        val forwarded = argumentCaptor<ByteBuffer>()
        whenever(delegate.handleBuffer(forwarded.capture(), eq(100L), eq(1))).thenReturn(true)
        assertThat(sink.handleBuffer(input, 100L, 1)).isTrue()
        assertThat(input.remaining()).isEqualTo(0)
        assertThat(forwarded.firstValue.remaining()).isEqualTo(8)
        assertThat(forwarded.firstValue.float).isWithin(1e-6f).of(0.5f)
        assertThat(forwarded.firstValue.float).isWithin(1e-6f).of(-0.5f)
    }

    @Test
    fun preservesIntegerFormatWhenUsbBitPerfectRequested() {
        whenever(policy.allowFloat).thenReturn(true)
        whenever(policy.preserveIntegerForUsb).thenReturn(true)
        sink.configure(pcm16, 0, null)
        verify(delegate).configure(pcm16, 0, null)
    }

    @Test
    fun fallbackTo16BitConvertsWideSamplesAndPreservesBackPressure() {
        sink.highResolutionSource = true
        whenever(policy.allowFloat).thenReturn(false)
        sink.configure(wide24, 0, null)
        val format = argumentCaptor<Format>()
        verify(delegate).configure(format.capture(), eq(0), isNull())
        assertThat(format.firstValue.pcmEncoding).isEqualTo(C.ENCODING_PCM_16BIT)
        val bytes = ByteBuffer.allocateDirect(6).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put(byteArrayOf(1, 2, 3, 4, 5, 6)).flip()
        whenever(delegate.handleBuffer(any(), eq(0L), eq(1))).thenReturn(false, true)
        assertThat(sink.handleBuffer(bytes, 0L, 1)).isFalse()
        assertThat(bytes.position()).isEqualTo(0)
        assertThat(sink.handleBuffer(bytes, 0L, 1)).isTrue()
        assertThat(bytes.remaining()).isEqualTo(0)
    }

    @Test
    fun allStreamsRequestFloatDirectlyWhenFloatAllowed() {
        whenever(policy.allowFloat).thenReturn(true)
        val pcmFloat = pcm16.buildUpon().setPcmEncoding(C.ENCODING_PCM_FLOAT).build()
        whenever(delegate.getFormatSupport(pcmFloat)).thenReturn(AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY)
        assertThat(sink.getFormatSupport(pcmFloat)).isEqualTo(AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY)
        whenever(policy.allowFloat).thenReturn(false)
        assertThat(sink.getFormatSupport(pcmFloat)).isEqualTo(AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING)
    }
}
