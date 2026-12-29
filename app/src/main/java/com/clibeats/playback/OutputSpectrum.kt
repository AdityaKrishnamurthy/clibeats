@file:Suppress("MagicNumber")

package com.clibeats.playback

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow

/** Goertzel analysis at third-octave intervals. Reads interleaved PCM without advancing the player buffer. */
internal class OutputSpectrum(
    sampleRate: Int,
    private val channels: Int,
) {
    private val window = (sampleRate / 25).coerceAtLeast(1)
    private val coefficients =
        DoubleArray(28) {
            val hz = 31.25 * 2.0.pow(it / 3.0)
            if (hz < sampleRate / 2.0) 2 * cos(2 * PI * hz / sampleRate) else Double.NaN
        }
    private val last = DoubleArray(coefficients.size)
    private val prior = DoubleArray(coefficients.size)
    private var count = 0

    fun read(
        pcm: ByteBuffer,
        floating: Boolean = false,
        publish: (FloatArray) -> Unit,
    ) {
        val bytes = if (floating) Float.SIZE_BYTES else Short.SIZE_BYTES
        val stride = channels * bytes
        var offset = pcm.position()
        while (offset + stride <= pcm.limit()) {
            var sum = 0.0
            for (channel in 0 until channels) {
                val at = offset + channel * bytes
                sum += if (floating) pcm.getFloat(at) * PCM_SCALE else pcm.getShort(at).toDouble()
            }
            val sample = sum / (channels * 32768.0)
            for (i in coefficients.indices) {
                val next = sample + coefficients[i] * last[i] - prior[i]
                prior[i] = last[i]
                last[i] = next
            }
            offset += stride
            if (++count == window) {
                publish(FloatArray(coefficients.size, ::level))
                last.fill(0.0)
                prior.fill(0.0)
                count = 0
            }
        }
    }

    private fun level(i: Int): Float {
        if (coefficients[i].isNaN()) return 0f
        val power = last[i] * last[i] + prior[i] * prior[i] - coefficients[i] * last[i] * prior[i]
        val db = 10 * log10((4 * power / window / window).coerceAtLeast(1e-8))
        return (1 + db / 72).toFloat().coerceIn(0f, 1f)
    }
}
