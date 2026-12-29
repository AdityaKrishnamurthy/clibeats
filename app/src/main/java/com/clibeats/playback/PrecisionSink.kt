@file:Suppress("ForbiddenImport", "MagicNumber")

package com.clibeats.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Keeps playback in 32-bit floating-point PCM by default (lossless Hi-Res AND streaming Opus/AAC/MP3),
 * running EQ and Automix directly in float before AudioTrack/AudioFlinger instead of truncating to
 * 16-bit PCM. Falls back cleanly to 16-bit if the device's AudioTrack rejects float output.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PrecisionSink(
    sink: AudioSink,
    private val precision: PrecisionController,
    private val effects: Array<AudioProcessor> = emptyArray(),
) : ForwardingAudioSink(sink) {
    private val toInt16 = ToInt16PcmAudioProcessor()
    private var convertToInt16 = false
    private var convertToFloatEncoding = C.ENCODING_INVALID
    private var runEffectsInFloat = false
    private var floatScratch: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN)
    private var pending: ByteBuffer? = null
    var highResolutionSource = false

    override fun getFormatSupport(format: Format): Int =
        if (format.pcmEncoding == C.ENCODING_PCM_FLOAT && !precision.allowFloat) {
            AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING
        } else {
            super.getFormatSupport(format)
        }

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        if (precision.allowFloat && (highResolutionSource || format.highResolution())) {
            AudioOffloadSupport.DEFAULT_UNSUPPORTED
        } else {
            super.getFormatOffloadSupport(format)
        }

    override fun configure(
        inputFormat: Format,
        specifiedBufferSize: Int,
        outputChannels: IntArray?,
    ) {
        pending = null
        convertToInt16 = false
        convertToFloatEncoding = C.ENCODING_INVALID
        runEffectsInFloat = false

        val isRaw = inputFormat.sampleMimeType == MimeTypes.AUDIO_RAW
        val encoding = inputFormat.pcmEncoding
        val outputFormat =
            when {
                !isRaw -> inputFormat
                !precision.allowFloat && encoding != C.ENCODING_PCM_16BIT -> {
                    convertToInt16 = true
                    toInt16.configure(AudioProcessor.AudioFormat(inputFormat))
                    toInt16.flush()
                    inputFormat.buildUpon().setPcmEncoding(C.ENCODING_PCM_16BIT).build()
                }
                precision.allowFloat && encoding == C.ENCODING_PCM_FLOAT -> {
                    configureFloatEffects(inputFormat)
                    inputFormat
                }
                precision.allowFloat && !precision.preserveIntegerForUsb && isPromotableIntPcm(encoding) -> {
                    convertToFloatEncoding = encoding
                    val floatFormat = inputFormat.buildUpon().setPcmEncoding(C.ENCODING_PCM_FLOAT).build()
                    configureFloatEffects(floatFormat)
                    floatFormat
                }
                else -> inputFormat
            }
        super.configure(outputFormat, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        val intercept = convertToInt16 || convertToFloatEncoding != C.ENCODING_INVALID || runEffectsInFloat
        if (!intercept) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        // Leave the decoder buffer untouched until AudioTrack accepts all converted bytes.
        if (pending == null) {
            pending = processBuffer(buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN))
        }
        val consumed = super.handleBuffer(checkNotNull(pending), presentationTimeUs, encodedAccessUnitCount)
        if (consumed) {
            pending = null
            buffer.position(buffer.limit())
        }
        return consumed
    }

    private fun processBuffer(input: ByteBuffer): ByteBuffer {
        if (convertToInt16) {
            toInt16.queueInput(input)
            return toInt16.output
        }
        var samples =
            if (convertToFloatEncoding != C.ENCODING_INVALID) {
                promoteToFloat(input, convertToFloatEncoding)
            } else {
                input
            }
        if (runEffectsInFloat) {
            for (effect in effects) {
                effect.queueInput(samples)
                samples = effect.output
            }
        }
        return samples
    }

    override fun flush() {
        pending = null
        toInt16.flush()
        if (runEffectsInFloat) effects.forEach { it.flush() }
        super.flush()
    }

    override fun reset() {
        pending = null
        toInt16.reset()
        convertToInt16 = false
        convertToFloatEncoding = C.ENCODING_INVALID
        runEffectsInFloat = false
        super.reset()
    }

    private fun configureFloatEffects(floatFormat: Format) {
        if (effects.isEmpty()) return
        runEffectsInFloat = true
        val audioFormat = AudioProcessor.AudioFormat(floatFormat)
        effects.forEach {
            it.configure(audioFormat)
            it.flush()
        }
    }

    private fun promoteToFloat(
        input: ByteBuffer,
        encoding: Int,
    ): ByteBuffer {
        val bytesPerSample = bytesPerIntPcmSample(encoding)
        val sampleCount = input.remaining() / bytesPerSample
        val outBytes = sampleCount * Float.SIZE_BYTES
        if (floatScratch.capacity() < outBytes) {
            floatScratch = ByteBuffer.allocateDirect(outBytes).order(ByteOrder.LITTLE_ENDIAN)
        }
        val out = floatScratch
        out.clear()
        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                repeat(sampleCount) {
                    out.putFloat((input.short / PCM_SCALE).toFloat())
                }
            }
            C.ENCODING_PCM_24BIT -> {
                repeat(sampleCount) {
                    val b0 = input.get().toInt() and 0xFF
                    val b1 = input.get().toInt() and 0xFF
                    val b2 = input.get().toInt()
                    val sample = (b2 shl 16) or (b1 shl 8) or b0
                    out.putFloat((sample / PCM_24_SCALE).toFloat())
                }
            }
            C.ENCODING_PCM_24BIT_BIG_ENDIAN -> {
                repeat(sampleCount) {
                    val b0 = input.get().toInt()
                    val b1 = input.get().toInt() and 0xFF
                    val b2 = input.get().toInt() and 0xFF
                    val sample = (b0 shl 16) or (b1 shl 8) or b2
                    out.putFloat((sample / PCM_24_SCALE).toFloat())
                }
            }
            C.ENCODING_PCM_32BIT -> {
                repeat(sampleCount) {
                    out.putFloat((input.int / PCM_32_SCALE).toFloat())
                }
            }
            C.ENCODING_PCM_32BIT_BIG_ENDIAN -> {
                input.order(ByteOrder.BIG_ENDIAN)
                repeat(sampleCount) {
                    out.putFloat((input.int / PCM_32_SCALE).toFloat())
                }
                input.order(ByteOrder.LITTLE_ENDIAN)
            }
        }
        out.flip()
        return out
    }

    private companion object {
        const val PCM_24_SCALE = 8_388_608.0
        const val PCM_32_SCALE = 2_147_483_648.0

        fun isPromotableIntPcm(encoding: Int): Boolean =
            encoding == C.ENCODING_PCM_16BIT ||
                encoding == C.ENCODING_PCM_24BIT ||
                encoding == C.ENCODING_PCM_24BIT_BIG_ENDIAN ||
                encoding == C.ENCODING_PCM_32BIT ||
                encoding == C.ENCODING_PCM_32BIT_BIG_ENDIAN

        fun bytesPerIntPcmSample(encoding: Int): Int =
            when (encoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 3
                else -> 4
            }
    }
}
