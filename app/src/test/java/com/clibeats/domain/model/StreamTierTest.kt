package com.clibeats.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamTierTest {
    private val high = StreamQualityChoice.HIGH
    private val auto = StreamQualityChoice.AUTO
    private val low = StreamQualityChoice.LOW

    @Test
    fun `wifi follows the wifi choice`() {
        assertThat(streamTierFor(true, high, low, dataSaver = true, downstreamKbps = 100)).isEqualTo(StreamTier.HIGH)
        assertThat(streamTierFor(true, low, high, false, 50_000)).isEqualTo(StreamTier.LOW)
        assertThat(streamTierFor(true, auto, high, true, 20_000)).isEqualTo(StreamTier.HIGH)
        assertThat(streamTierFor(true, auto, high, false, 2_000)).isEqualTo(StreamTier.MEDIUM)
    }

    @Test
    fun `fixed mobile choices ignore speed`() {
        assertThat(streamTierFor(false, low, high, true, 100)).isEqualTo(StreamTier.HIGH)
        assertThat(streamTierFor(false, high, low, false, 50_000)).isEqualTo(StreamTier.LOW)
    }

    @Test
    fun `mobile auto follows speed and data saver`() {
        assertThat(streamTierFor(false, high, auto, false, 20_000)).isEqualTo(StreamTier.HIGH)
        assertThat(streamTierFor(false, high, auto, false, 2_000)).isEqualTo(StreamTier.MEDIUM)
        assertThat(streamTierFor(false, high, auto, false, 400)).isEqualTo(StreamTier.LOW)
        assertThat(streamTierFor(false, high, auto, false, null)).isEqualTo(StreamTier.MEDIUM)
        assertThat(streamTierFor(false, high, auto, true, 20_000)).isEqualTo(StreamTier.LOW)
    }
}
