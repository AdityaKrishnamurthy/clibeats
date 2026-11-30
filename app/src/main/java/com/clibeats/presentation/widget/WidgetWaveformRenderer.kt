@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.clibeats.presentation.player.waveformFor
import com.clibeats.presentation.theme.CliBeatsThemeMode
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

private const val MAX_WIDTH_PX = 1400
private const val MAX_HEIGHT_PX = 200
private const val BAR_SLOT_FILL = 0.64f
private const val MIN_BAR_HEIGHT_FRACTION = 0.14f
private const val INACTIVE_ALPHA = 106
private const val PLAYED_ALPHA = 238
private const val WAVEFORM_CHROME_DP = 112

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
        val safeWidth = widthPx.coerceIn(8, MAX_WIDTH_PX)
        val safeHeight = heightPx.coerceIn(8, MAX_HEIGHT_PX)
        val safeBarCount = barCount.coerceIn(4, (safeWidth / 3).coerceAtLeast(4))

        val out = Bitmap.createBitmap(safeWidth, safeHeight, Bitmap.Config.ARGB_8888)
        out.density = Bitmap.DENSITY_NONE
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
        val barWidth = max(1f, floor(slotWidth * BAR_SLOT_FILL))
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

    // Both cards use 14dp outer padding, 6dp waveform margins and two 36dp time labels.
    fun contentWidthDp(widgetWidthDp: Int): Int = (widgetWidthDp - WAVEFORM_CHROME_DP).coerceAtLeast(1)

    fun barCount(
        widthDp: Int,
        large: Boolean,
    ): Int = (widthDp / if (large) 3 else 4).coerceIn(12, if (large) 96 else 72)

    private fun withAlpha(
        color: Int,
        alpha: Int,
    ): Int = Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun primaryText(isLight: Boolean): Int = if (isLight) 0xFF111111.toInt() else 0xFFF2F2F2.toInt()
}
