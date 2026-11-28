package com.clibeats.presentation.player

import kotlin.random.Random

/** Deterministic, smooth music-like bar amplitudes (`0.12f..1f`) for a song key. */
internal fun waveformFor(
    key: String?,
    count: Int = DEFAULT_BAR_COUNT,
): List<Float> {
    if (count <= 0) return emptyList()
    val random = Random(key?.hashCode() ?: 0)
    var values = List(count) { MIN_AMPLITUDE + random.nextFloat() * (1f - MIN_AMPLITUDE) }
    repeat(SMOOTHING_PASSES) {
        values =
            values.indices.map { i ->
                (values[maxOf(0, i - 1)] + values[i] * 2 + values[minOf(count - 1, i + 1)]) / SMOOTHING_WEIGHT
            }
    }
    val peak = values.max()
    return values.mapIndexed { i, v ->
        // Quieter intro and outro, like most tracks.
        val edge = minOf(i, count - 1 - i).toFloat() / (count * FADE_FRACTION)
        (v / peak * minOf(1f, MIN_EDGE_LEVEL + edge)).coerceIn(MIN_AMPLITUDE, 1f)
    }
}

internal fun formatTime(ms: Long): String {
    val totalSec = ms.coerceAtLeast(0L) / MS_PER_SECOND
    return "%d:%02d".format(totalSec / SECONDS_PER_MINUTE, totalSec % SECONDS_PER_MINUTE)
}

internal const val DEFAULT_BAR_COUNT = 64
private const val MIN_AMPLITUDE = 0.12f
private const val SMOOTHING_PASSES = 2
private const val SMOOTHING_WEIGHT = 4f
private const val FADE_FRACTION = 0.08f
private const val MIN_EDGE_LEVEL = 0.35f
private const val MS_PER_SECOND = 1000
private const val SECONDS_PER_MINUTE = 60
