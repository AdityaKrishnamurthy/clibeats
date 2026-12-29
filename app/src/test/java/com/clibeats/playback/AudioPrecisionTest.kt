package com.clibeats.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AudioPrecisionTest {
    @Test
    fun readsFlacStreamInfoWithoutConfusingSourceAndOutput() {
        val header = ByteArray(42)
        "fLaC".toByteArray().copyInto(header)
        header[7] = 34
        for (bits in listOf(16, 20, 24, 32)) {
            header[20] = ((bits - 1) shr 4).toByte()
            header[21] = ((bits - 1) shl 4).toByte()
            assertThat(flacDepth(header)).isEqualTo(bits)
        }
        assertThat(flacDepth(header.copyOf(21))).isNull()
        header[4] = 1
        assertThat(flacDepth(header)).isNull()
    }

    @Test
    fun highResIsAutomaticAndUsbRequiresOptIn() {
        val policy = PrecisionPolicy()
        assertThat(policy.useFloat).isTrue()
        assertThat(policy.requestUsb).isFalse()
        assertThat(policy.copy(usb = true).requestUsb).isTrue()
    }

    @Test
    fun processingKeepsTheEffectsPathAndDisablesDirectUsb() {
        val policy = PrecisionPolicy(usb = true, effects = true)
        assertThat(policy.useFloat).isTrue()
        assertThat(policy.requestUsb).isFalse()
    }
}
