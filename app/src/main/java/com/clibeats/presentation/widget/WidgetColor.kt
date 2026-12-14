package com.clibeats.presentation.widget

import android.graphics.Color
import kotlin.math.roundToInt

private const val ALPHA_MAX = 255
private const val CHANNEL_MAX = 255

/**
 * Colour maths shared by the widget renderers. One copy per package: `RemoteViews` bitmaps are
 * rebuilt often, and three slightly different blends were how the sung and unsung lyric tones drifted
 * apart.
 */
internal fun withAlpha(
    color: Int,
    alpha: Int,
): Int = Color.argb(alpha.coerceIn(0, ALPHA_MAX), Color.red(color), Color.green(color), Color.blue(color))

internal fun blendArgb(
    from: Int,
    to: Int,
    ratio: Float,
): Int {
    val t = ratio.coerceIn(0f, 1f)

    fun channel(
        a: Int,
        b: Int,
    ): Int = (a + (b - a) * t).roundToInt().coerceIn(0, CHANNEL_MAX)

    return Color.argb(
        channel(Color.alpha(from), Color.alpha(to)),
        channel(Color.red(from), Color.red(to)),
        channel(Color.green(from), Color.green(to)),
        channel(Color.blue(from), Color.blue(to)),
    )
}
