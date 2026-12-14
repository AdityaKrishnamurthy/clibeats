@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import kotlin.math.roundToInt

/** Where a cross-fade frame sits between the outgoing and the incoming backdrop. */
internal val BACKDROP_FADE_RATIOS = floatArrayOf(0.35f, 0.62f, 0.84f, 1.0f)

/** Gap between the fade frames. Spaced so launchers render each step as a smooth water-flow wave. */
internal const val BACKDROP_FADE_FRAME_MS = 65L

private const val FULL_ALPHA = 255

/**
 * [to] drawn over [from] as a directional water-flow wave from the album cover corner across the
 * card. Launchers that coalesce widget updates simply show the newest frame.
 */
internal fun blendBackdrops(
    from: Bitmap,
    to: Bitmap,
    ratio: Float,
): Bitmap? =
    runCatching {
        val w = to.width.toFloat()
        val h = to.height.toFloat()
        val bounds = Rect(0, 0, to.width, to.height)
        val out = Bitmap.createBitmap(to.width, to.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(from, null, bounds, Paint(Paint.FILTER_BITMAP_FLAG))

        val t = ratio.coerceIn(0f, 1f)
        val layer = canvas.saveLayer(0f, 0f, w, h, null)
        canvas.drawBitmap(to, null, bounds, Paint(Paint.FILTER_BITMAP_FLAG))

        val center = -0.25f + t * 1.50f
        val feather = 0.42f
        val startStop = (center - feather).coerceIn(0f, 1f)
        val midStop = center.coerceIn(startStop, 1f)
        val ambientAlpha = (t * 0.25f * FULL_ALPHA).roundToInt().coerceIn(0, FULL_ALPHA)
        val maskPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                shader =
                    LinearGradient(
                        0f,
                        0f,
                        w,
                        h,
                        intArrayOf(
                            Color.argb(FULL_ALPHA, 255, 255, 255),
                            Color.argb(FULL_ALPHA, 255, 255, 255),
                            Color.argb(ambientAlpha, 255, 255, 255),
                            Color.argb(ambientAlpha, 255, 255, 255),
                        ),
                        floatArrayOf(0f, startStop, midStop, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawRect(0f, 0f, w, h, maskPaint)
        canvas.restoreToCount(layer)
        out
    }.getOrNull()
