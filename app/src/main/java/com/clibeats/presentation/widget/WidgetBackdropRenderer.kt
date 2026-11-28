@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.clibeats.domain.model.WidgetStyle
import com.clibeats.presentation.player.waveformFor
import com.clibeats.presentation.theme.CliBeatsThemeMode
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val BACKDROP_WIDTH = 320
private const val BACKDROP_HEIGHT = 160
private const val BLUR_SAMPLE_WIDTH = 64
private const val BLUR_SAMPLE_HEIGHT = 32
private const val BLUR_RADIUS = 6
private const val ARTWORK_SIZE_PX = 144
private const val WAVEFORM_WIDTH_PX = 240
private const val WAVEFORM_HEIGHT_PX = 20
private const val WAVEFORM_BARS = 44
private const val WAVEFORM_BAR_FILL = 0.62f
private const val WAVEFORM_MAX_HEIGHT = 0.88f
private const val BORDER_STROKE_PX = 2f
private const val BORDER_RADIUS_PX = 24f
private const val DARK_BG = 0xFF0D0D0D.toInt()
private const val AMOLED_BG = 0xFF000000.toInt()
private const val LIGHT_BG = 0xFFF4F4F0.toInt()
private const val DARK_SCRIM_ALPHA = 188
private const val AMOLED_SCRIM_ALPHA = 224
private const val LIGHT_SCRIM_ALPHA = 200
private const val ACTIVE_BORDER_ALPHA = 128
private const val IDLE_BORDER_ALPHA = 54

data class WidgetVisualAssets(
    val backdrop: Bitmap,
    val framedArtwork: Bitmap?,
    val waveformBar: Bitmap? = null,
)

/** Pure-Kotlin frosted-glass backdrop, framed cover art, and deterministic waveform progress bar renderer. */
object WidgetBackdropRenderer {
    fun render(
        artwork: Bitmap?,
        snapshot: WidgetStateSnapshot,
    ): WidgetVisualAssets {
        val backdrop =
            renderBackdrop(
                artwork = artwork,
                themeMode = snapshot.themeMode,
                accentArgb = snapshot.accentArgb,
                style = snapshot.widgetStyle,
                isPlaying = snapshot.isPlaying,
            )
        val framedArtwork =
            artwork?.let {
                renderFramedArtwork(
                    source = it,
                    themeMode = snapshot.themeMode,
                    accentArgb = snapshot.accentArgb,
                    isPlaying = snapshot.isPlaying,
                )
            }
        val waveform =
            snapshot.trackId?.takeIf { it.isNotBlank() }?.let {
                renderWaveformBar(
                    trackKey = it,
                    progressFraction = snapshot.progressFraction,
                    accentArgb = snapshot.accentArgb,
                    themeMode = snapshot.themeMode,
                    isPlaying = snapshot.isPlaying,
                )
            }
        return WidgetVisualAssets(backdrop = backdrop, framedArtwork = framedArtwork, waveformBar = waveform)
    }

    internal fun renderBackdrop(
        artwork: Bitmap?,
        themeMode: CliBeatsThemeMode,
        accentArgb: Int,
        style: WidgetStyle,
        isPlaying: Boolean,
    ): Bitmap {
        // RGB_565 keeps Binder parcel size at ~102 KB (320x160x2) well below launcher limits.
        val out = Bitmap.createBitmap(BACKDROP_WIDTH, BACKDROP_HEIGHT, Bitmap.Config.RGB_565)
        val canvas = Canvas(out)
        val baseBg = baseColorFor(themeMode)
        canvas.drawColor(baseBg)

        if (style == WidgetStyle.FROSTED_GLASS && artwork != null && !artwork.isRecycled) {
            val blurred = createFrostedLayer(artwork)
            val dst = Rect(0, 0, BACKDROP_WIDTH, BACKDROP_HEIGHT)
            canvas.drawBitmap(blurred, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            blurred.recycle()

            val scrimAlpha =
                when (themeMode) {
                    CliBeatsThemeMode.DARK, CliBeatsThemeMode.SYSTEM -> DARK_SCRIM_ALPHA
                    CliBeatsThemeMode.AMOLED -> AMOLED_SCRIM_ALPHA
                    CliBeatsThemeMode.LIGHT -> LIGHT_SCRIM_ALPHA
                }
            val scrimColor =
                Color.argb(scrimAlpha, Color.red(baseBg), Color.green(baseBg), Color.blue(baseBg))
            canvas.drawColor(scrimColor)
        }

        drawBorderAndStatusLine(canvas, themeMode, accentArgb, isPlaying)
        return out
    }

    /**
     * Renders the same `waveformFor` song pattern used in Now Playing as an ultra-lightweight
     * (`240x20` ARGB_8888, ~19 KB) horizontal duration bar for home-screen widgets.
     */
    internal fun renderWaveformBar(
        trackKey: String,
        progressFraction: Float,
        accentArgb: Int,
        themeMode: CliBeatsThemeMode,
        isPlaying: Boolean,
    ): Bitmap {
        val out = Bitmap.createBitmap(WAVEFORM_WIDTH_PX, WAVEFORM_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val bars = waveformFor(trackKey, WAVEFORM_BARS)
        if (bars.isEmpty()) return out

        val isLight = themeMode == CliBeatsThemeMode.LIGHT
        val playedBase = if (isPlaying) ensureReadableAccent(accentArgb, isLight) else primaryTextColor(isLight)
        val playedColor = Color.argb(235, Color.red(playedBase), Color.green(playedBase), Color.blue(playedBase))
        val unplayedNeutral = if (isLight) Color.BLACK else Color.WHITE
        val idleColor =
            Color.argb(72, Color.red(unplayedNeutral), Color.green(unplayedNeutral), Color.blue(unplayedNeutral))

        val step = WAVEFORM_WIDTH_PX.toFloat() / bars.size
        val barWidth = step * WAVEFORM_BAR_FILL
        val maxHeight = WAVEFORM_HEIGHT_PX * WAVEFORM_MAX_HEIGHT
        val live = progressFraction.coerceIn(0f, 1f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = barWidth / 2f

        bars.forEachIndexed { index, amplitude ->
            val center = (index + 0.5f) / bars.size
            paint.color = if (center <= live) playedColor else idleColor
            val barHeight = (maxHeight * amplitude).coerceAtLeast(3f)
            val left = index * step + (step - barWidth) / 2f
            val top = (WAVEFORM_HEIGHT_PX - barHeight) / 2f
            canvas.drawRoundRect(
                RectF(left, top, left + barWidth, top + barHeight),
                radius,
                radius,
                paint,
            )
        }

        if (live > 0f && live < 1f) {
            paint.color = ensureReadableAccent(accentArgb, isLight)
            val markerX = (live * WAVEFORM_WIDTH_PX).coerceIn(1f, WAVEFORM_WIDTH_PX - 2f)
            canvas.drawRect(markerX - 1f, 0f, markerX + 1f, WAVEFORM_HEIGHT_PX.toFloat(), paint)
        }
        return out
    }

    internal fun boxBlur(
        bitmap: Bitmap,
        radius: Int,
    ) {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 1 || h <= 1 || radius <= 0) return

        val pixels = IntArray(w * h)
        val temp = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        horizontalPass(pixels, temp, w, h, radius)
        verticalPass(temp, pixels, w, h, radius)
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    internal fun ensureReadableAccent(
        accentArgb: Int,
        isLight: Boolean,
    ): Int {
        val r = Color.red(accentArgb)
        val g = Color.green(accentArgb)
        val b = Color.blue(accentArgb)
        val luma = 0.299 * r + 0.587 * g + 0.114 * b
        return when {
            isLight && luma > 150 -> Color.rgb((r * 0.55).toInt(), (g * 0.55).toInt(), (b * 0.55).toInt())
            !isLight && luma < 90 -> Color.rgb(minOf(255, r + 90), minOf(255, g + 90), minOf(255, b + 90))
            else -> accentArgb
        }
    }
}

private fun drawBorderAndStatusLine(
    canvas: Canvas,
    themeMode: CliBeatsThemeMode,
    accentArgb: Int,
    isPlaying: Boolean,
) {
    val borderColor =
        if (isPlaying) {
            Color.argb(ACTIVE_BORDER_ALPHA, Color.red(accentArgb), Color.green(accentArgb), Color.blue(accentArgb))
        } else {
            val neutral = if (themeMode == CliBeatsThemeMode.LIGHT) Color.BLACK else Color.WHITE
            Color.argb(IDLE_BORDER_ALPHA, Color.red(neutral), Color.green(neutral), Color.blue(neutral))
        }

    val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = BORDER_STROKE_PX
            color = borderColor
        }
    val inset = BORDER_STROKE_PX / 2f
    val rect = RectF(inset, inset, BACKDROP_WIDTH - inset, BACKDROP_HEIGHT - inset)
    canvas.drawRoundRect(rect, BORDER_RADIUS_PX, BORDER_RADIUS_PX, strokePaint)

    val barPaint = Paint().apply { color = if (isPlaying) accentArgb else borderColor }
    canvas.drawRect(0f, BACKDROP_HEIGHT - 3f, BACKDROP_WIDTH.toFloat(), BACKDROP_HEIGHT.toFloat(), barPaint)
}

private fun renderFramedArtwork(
    source: Bitmap,
    themeMode: CliBeatsThemeMode,
    accentArgb: Int,
    isPlaying: Boolean,
): Bitmap {
    val out = Bitmap.createBitmap(ARTWORK_SIZE_PX, ARTWORK_SIZE_PX, Bitmap.Config.RGB_565)
    val canvas = Canvas(out)
    val srcRect = centerCropRect(source.width, source.height)
    val dstRect = Rect(0, 0, ARTWORK_SIZE_PX, ARTWORK_SIZE_PX)
    canvas.drawBitmap(source, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))

    val framePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color =
                if (isPlaying) {
                    Color.argb(180, Color.red(accentArgb), Color.green(accentArgb), Color.blue(accentArgb))
                } else {
                    val neutral = if (themeMode == CliBeatsThemeMode.LIGHT) Color.BLACK else Color.WHITE
                    Color.argb(72, Color.red(neutral), Color.green(neutral), Color.blue(neutral))
                }
        }
    canvas.drawRect(1f, 1f, ARTWORK_SIZE_PX - 1f, ARTWORK_SIZE_PX - 1f, framePaint)
    return out
}

private fun createFrostedLayer(source: Bitmap): Bitmap {
    val tiny = Bitmap.createScaledBitmap(source, BLUR_SAMPLE_WIDTH, BLUR_SAMPLE_HEIGHT, true)
    val soft = tiny.copy(Bitmap.Config.ARGB_8888, true)
    if (tiny != source) tiny.recycle()
    WidgetBackdropRenderer.boxBlur(soft, BLUR_RADIUS)
    WidgetBackdropRenderer.boxBlur(soft, BLUR_RADIUS)
    return soft
}

private fun horizontalPass(
    src: IntArray,
    dst: IntArray,
    w: Int,
    h: Int,
    radius: Int,
) {
    val window = radius * 2 + 1
    for (y in 0 until h) {
        val rowOffset = y * w
        for (x in 0 until w) {
            var r = 0
            var g = 0
            var b = 0
            for (dx in -radius..radius) {
                val sx = min(w - 1, max(0, x + dx))
                val c = src[rowOffset + sx]
                r += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            dst[rowOffset + x] = Color.rgb(r / window, g / window, b / window)
        }
    }
}

private fun verticalPass(
    src: IntArray,
    dst: IntArray,
    w: Int,
    h: Int,
    radius: Int,
) {
    val window = radius * 2 + 1
    for (x in 0 until w) {
        for (y in 0 until h) {
            var r = 0
            var g = 0
            var b = 0
            for (dy in -radius..radius) {
                val sy = min(h - 1, max(0, y + dy))
                val c = src[sy * w + x]
                r += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            dst[y * w + x] = Color.rgb(r / window, g / window, b / window)
        }
    }
}

private fun centerCropRect(
    width: Int,
    height: Int,
): Rect {
    val side = min(width, height).coerceAtLeast(1)
    val left = ((width - side) / 2f).roundToInt()
    val top = ((height - side) / 2f).roundToInt()
    return Rect(left, top, left + side, top + side)
}

private fun baseColorFor(themeMode: CliBeatsThemeMode): Int =
    when (themeMode) {
        CliBeatsThemeMode.DARK, CliBeatsThemeMode.SYSTEM -> DARK_BG
        CliBeatsThemeMode.AMOLED -> AMOLED_BG
        CliBeatsThemeMode.LIGHT -> LIGHT_BG
    }

private fun primaryTextColor(isLight: Boolean): Int = if (isLight) 0xFF111111.toInt() else 0xFFF2F2F2.toInt()
