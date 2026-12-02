package com.clibeats.domain.model

/** The stream picked for a song: best, a middle bitrate (about 128 kbps), or the smallest. */
enum class StreamTier { HIGH, MEDIUM, LOW }

/** Settings → Streaming quality, chosen separately for Wi-Fi and mobile data (High by default for both). */
enum class StreamQualityChoice(
    val label: String,
) {
    /** Follows the connection: high on a fast one, medium or low as it slows or with Data Saver on. */
    AUTO("Auto"),
    HIGH("High"),
    LOW("Low"),
    ;

    companion object {
        fun fromStored(name: String?): StreamQualityChoice? = entries.firstOrNull { it.name == name }
    }
}

/**
 * The tier to stream at: the Wi-Fi choice on Wi-Fi (or any unmetered network), the mobile one otherwise. High and
 * Low are followed whatever the speed; Auto goes by the speed Android reports (and, on mobile data, Data Saver).
 */
fun streamTierFor(
    unmetered: Boolean,
    wifi: StreamQualityChoice,
    mobile: StreamQualityChoice,
    dataSaver: Boolean,
    downstreamKbps: Int?,
): StreamTier {
    val setting = if (unmetered) wifi else mobile
    return when {
        setting == StreamQualityChoice.HIGH -> StreamTier.HIGH
        setting == StreamQualityChoice.LOW -> StreamTier.LOW
        dataSaver && !unmetered -> StreamTier.LOW
        downstreamKbps == null || downstreamKbps <= 0 -> StreamTier.MEDIUM
        downstreamKbps >= AUTO_HIGH_KBPS -> StreamTier.HIGH
        downstreamKbps >= AUTO_MEDIUM_KBPS -> StreamTier.MEDIUM
        else -> StreamTier.LOW
    }
}

/** Auto streams high from this connection speed (kbps) up... */
const val AUTO_HIGH_KBPS = 5_000

/** ...medium from this one, and low below it. */
const val AUTO_MEDIUM_KBPS = 1_000

/** The most a medium stream may be (bits per second): YouTube's 128k AAC and 70k Opus fit, 160k Opus doesn't. */
const val MEDIUM_MAX_BPS = 140_000
