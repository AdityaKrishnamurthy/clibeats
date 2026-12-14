@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.roundToInt

/** Where a cross-fade frame sits between the outgoing and the incoming backdrop. */
internal val BACKDROP_FADE_RATIOS = floatArrayOf(0.70f, 1.0f)

/** Gap between the fade frames. Quick enough for low latency while still reading as a smooth dissolve. */
internal const val BACKDROP_FADE_FRAME_MS = 45L

private const val FULL_ALPHA = 255

/**
 * [to] drawn over [from] at [ratio]. Used when the track changes: the launcher swaps the backdrop in
 * one step, and blending the two palettes over a few frames is the only transition RemoteViews can
 * carry. A launcher that coalesces widget updates just shows the newest frame.
 */
internal fun blendBackdrops(
    from: Bitmap,
    to: Bitmap,
    ratio: Float,
): Bitmap? =
    runCatching {
        val bounds = Rect(0, 0, to.width, to.height)
        val out = Bitmap.createBitmap(to.width, to.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(from, null, bounds, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.drawBitmap(
            to,
            null,
            bounds,
            Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (FULL_ALPHA * ratio).roundToInt() },
        )
        out
    }.getOrNull()
