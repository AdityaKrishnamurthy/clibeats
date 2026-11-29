@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import com.clibeats.presentation.player.waveformFor
import com.clibeats.presentation.theme.CliBeatsThemeMode
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

private const val MIN_WIDTH_PX = 320
private const val MAX_WIDTH_PX = 1400
private const val MIN_HEIGHT_PX = 24
private const val MAX_HEIGHT_PX = 200
private const val BAR_SLOT_FILL = 0.56f
private const val MIN_BAR_HEIGHT_FRACTION = 0.14f
private const val INACTIVE_ALPHA = 78
private const val PLAYED_ALPHA = 238
private const val WAVEFORM_CHROME_DP = 84
private const val DEFAULT_WIDGET_WIDTH_DP = 250

/**
 * Draws the deterministic Now Playing waveform directly at the widget's physical pixel size.
 *
 * Rendering at device resolution (instead of stretching a 240px bitmap across a 1000px widget)
 * keeps every vertical bar on an integer pixel boundary, which removes the bilinear smearing
 * launchers apply when they upscale a low-resolution RemoteViews bitmap.
 */
object WidgetWaveformRenderer {
    fun render(
        snapshot: WidgetStateSnapshot,
        widthPx: Int,
        heightPx: Int,
        barCount: Int,
    ): Bitmap {
        val safeWidth = widthPx.coerceIn(MIN_WIDTH_PX, MAX_WIDTH_PX)
        val safeHeight = heightPx.coerceIn(MIN_HEIGHT_PX, MAX_HEIGHT_PX)
        val safeBarCount = barCount.coerceAtLeast(8)

        val out = Bitmap.createBitmap(safeWidth, safeHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val amplitudes = waveformFor(snapshot.trackId.orEmpty(), safeBarCount)
        if (amplitudes.isEmpty()) return out

        val isLight = snapshot.themeMode == CliBeatsThemeMode.LIGHT
        val activeBase =
            if (snapshot.isPlaying) {
                WidgetBackdropRenderer.ensureReadableAccent(snapshot.accentArgb, isLight)
            } else {
                primaryText(isLight)
            }
        val activeColor = withAlpha(activeBase, PLAYED_ALPHA)
        val neutral = if (isLight) Color.BLACK else Color.WHITE
        val inactiveColor = withAlpha(neutral, INACTIVE_ALPHA)

        val activePaint = Paint().apply { color = activeColor }
        val inactivePaint = Paint().apply { color = inactiveColor }
        val slotWidth = safeWidth.toFloat() / safeBarCount
        // Snap the bar width to whole pixels so adjacent bars never bleed into each other.
        val barWidth = max(2f, floor(slotWidth * BAR_SLOT_FILL))
        val centerY = safeHeight / 2f
        val minBarHeight = max(3f, safeHeight * MIN_BAR_HEIGHT_FRACTION)
        val maxBarHeight = safeHeight - 2f
        val activeCutoff = (safeBarCount * snapshot.progressFraction.coerceIn(0f, 1f)).roundToInt()

        for (index in 0 until safeBarCount) {
            val amplitude = amplitudes.getOrElse(index) { 0.35f }.coerceIn(0.08f, 1f)
            val barHeight = (minBarHeight + (maxBarHeight - minBarHeight) * amplitude).roundToInt().toFloat()
            val left = floor(index * slotWidth + (slotWidth - barWidth) / 2f)
            val top = floor(centerY - barHeight / 2f)
            val paint = if (index < activeCutoff) activePaint else inactivePaint
            canvas.drawRect(left, top, left + barWidth, top + barHeight, paint)
        }
        return out
    }

    fun contentWidthPx(
        context: Context,
        options: Bundle?,
    ): Int {
        val density = context.resources.displayMetrics.density
        val widgetWidthDp =
            options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, DEFAULT_WIDGET_WIDTH_DP)
                ?: DEFAULT_WIDGET_WIDTH_DP
        return ((widgetWidthDp - WAVEFORM_CHROME_DP).coerceAtLeast(160) * density).roundToInt()
    }

    fun mediumBarCount(widthPx: Int): Int = (widthPx / 14).coerceIn(40, 72)

    fun largeBarCount(widthPx: Int): Int = (widthPx / 12).coerceIn(56, 96)

    private fun withAlpha(
        color: Int,
        alpha: Int,
    ): Int = Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun primaryText(isLight: Boolean): Int = if (isLight) 0xFF111111.toInt() else 0xFFF2F2F2.toInt()
}
