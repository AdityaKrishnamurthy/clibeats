@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import com.clibeats.domain.model.WidgetStyle
import com.clibeats.presentation.theme.CliBeatsThemeMode
import kotlin.math.min
import kotlin.math.roundToInt

private const val WASH_WIDTH_PX = 192
private const val WASH_HEIGHT_PX = 96
private const val ARTWORK_SIZE_PX = 144

private const val DARK_BASE = 0xFF0E0F12.toInt()
private const val AMOLED_BASE = 0xFF040406.toInt()
private const val LIGHT_BASE = 0xFFF4F4F0.toInt()

// Real translucency lets the launcher wallpaper show through the glass.
private const val FROSTED_DARK_ALPHA = 156
private const val FROSTED_AMOLED_ALPHA = 204
private const val FROSTED_LIGHT_ALPHA = 166
private const val SOLID_OPAQUE_ALPHA = 255

private const val ART_GLOW_ALPHA_DARK = 68
private const val ART_GLOW_ALPHA_LIGHT = 44
private const val WALLPAPER_TINT_ALPHA = 48
private const val DITHER_STRENGTH = 2
private const val WALLPAPER_TOP_MIX = 0.24f
private const val WALLPAPER_BOTTOM_MIX = 0.16f

data class WidgetVisualAssets(
    val backdrop: Bitmap,
    val framedArtwork: Bitmap?,
)

/**
 * Pure-Kotlin frosted-glass backdrop and framed cover art renderer.
 *
 * The wash is ARGB_8888 (not RGB_565) so gradients keep full 8-bit channels and alpha, then
 * receives deterministic triangular dithering to remove visible banding on dark wallpapers.
 */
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
                wallpaperPrimaryArgb = snapshot.wallpaperPrimaryArgb,
                wallpaperSecondaryArgb = snapshot.wallpaperSecondaryArgb,
                style = snapshot.widgetStyle,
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
        return WidgetVisualAssets(backdrop = backdrop, framedArtwork = framedArtwork)
    }

    internal fun renderBackdrop(
        artwork: Bitmap?,
        themeMode: CliBeatsThemeMode,
        accentArgb: Int,
        wallpaperPrimaryArgb: Int?,
        wallpaperSecondaryArgb: Int?,
        style: WidgetStyle,
    ): Bitmap {
        val out = Bitmap.createBitmap(WASH_WIDTH_PX, WASH_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val baseColor = baseColorFor(themeMode)

        if (style == WidgetStyle.SOLID_TUI) {
            canvas.drawColor(withAlpha(baseColor, SOLID_OPAQUE_ALPHA))
            return out
        }

        drawGlassWash(
            canvas = canvas,
            baseColor = baseColor,
            themeMode = themeMode,
            wallpaperPrimaryArgb = wallpaperPrimaryArgb,
            wallpaperSecondaryArgb = wallpaperSecondaryArgb,
        )
        drawArtGlow(canvas, artwork, accentArgb, themeMode)
        applyTriangularDither(out)
        return out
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

    private fun drawGlassWash(
        canvas: Canvas,
        baseColor: Int,
        themeMode: CliBeatsThemeMode,
        wallpaperPrimaryArgb: Int?,
        wallpaperSecondaryArgb: Int?,
    ) {
        val glassAlpha = frostedAlphaFor(themeMode)
        val topTint = blendRgb(baseColor, wallpaperPrimaryArgb ?: baseColor, WALLPAPER_TOP_MIX)
        val bottomTint = blendRgb(baseColor, wallpaperSecondaryArgb ?: baseColor, WALLPAPER_BOTTOM_MIX)
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                shader =
                    LinearGradient(
                        0f,
                        0f,
                        WASH_WIDTH_PX.toFloat(),
                        WASH_HEIGHT_PX.toFloat(),
                        withAlpha(topTint, glassAlpha),
                        withAlpha(bottomTint, (glassAlpha + 16).coerceAtMost(240)),
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawRect(0f, 0f, WASH_WIDTH_PX.toFloat(), WASH_HEIGHT_PX.toFloat(), paint)
    }

    private fun drawArtGlow(
        canvas: Canvas,
        artwork: Bitmap?,
        accentArgb: Int,
        themeMode: CliBeatsThemeMode,
    ) {
        val artTone = artwork?.takeUnless { it.isRecycled }?.let { sampleAverageColor(it) } ?: accentArgb
        val glowAlpha = if (themeMode == CliBeatsThemeMode.LIGHT) ART_GLOW_ALPHA_LIGHT else ART_GLOW_ALPHA_DARK
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                shader =
                    RadialGradient(
                        WASH_WIDTH_PX * 0.24f,
                        WASH_HEIGHT_PX * 0.45f,
                        WASH_WIDTH_PX * 0.65f,
                        intArrayOf(
                            withAlpha(artTone, glowAlpha),
                            withAlpha(accentArgb, WALLPAPER_TINT_ALPHA / 2),
                            Color.TRANSPARENT,
                        ),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawRect(0f, 0f, WASH_WIDTH_PX.toFloat(), WASH_HEIGHT_PX.toFloat(), paint)
    }

    private fun applyTriangularDither(bitmap: Bitmap) {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        var seed = 0x517CC1B7
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = (pixel ushr 24) and 0xFF
            if (alpha == 0) continue

            seed = seed * 1664525 + 1013904223
            val first = (seed ushr 24) and 0xFF
            seed = seed * 1664525 + 1013904223
            val second = (seed ushr 24) and 0xFF
            val noise = (first - second) * DITHER_STRENGTH / 255f

            val red = (((pixel ushr 16) and 0xFF) + noise).roundToInt().coerceIn(0, 255)
            val green = (((pixel ushr 8) and 0xFF) + noise).roundToInt().coerceIn(0, 255)
            val blue = ((pixel and 0xFF) + noise).roundToInt().coerceIn(0, 255)
            pixels[index] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    private fun renderFramedArtwork(
        source: Bitmap,
        themeMode: CliBeatsThemeMode,
        accentArgb: Int,
        isPlaying: Boolean,
    ): Bitmap {
        val out = Bitmap.createBitmap(ARTWORK_SIZE_PX, ARTWORK_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val srcRect = centerCropRect(source.width, source.height)
        val dstRect = Rect(0, 0, ARTWORK_SIZE_PX, ARTWORK_SIZE_PX)
        canvas.drawBitmap(source, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))

        val neutral = if (themeMode == CliBeatsThemeMode.LIGHT) Color.BLACK else Color.WHITE
        val framePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = if (isPlaying) withAlpha(accentArgb, 180) else withAlpha(neutral, 72)
            }
        canvas.drawRect(1f, 1f, ARTWORK_SIZE_PX - 1f, ARTWORK_SIZE_PX - 1f, framePaint)
        return out
    }

    private fun sampleAverageColor(bitmap: Bitmap): Int {
        val tiny = Bitmap.createScaledBitmap(bitmap, 4, 4, true)
        var red = 0
        var green = 0
        var blue = 0
        for (y in 0 until 4) {
            for (x in 0 until 4) {
                val color = tiny.getPixel(x, y)
                red += Color.red(color)
                green += Color.green(color)
                blue += Color.blue(color)
            }
        }
        if (tiny !== bitmap) tiny.recycle()
        return Color.rgb(red / 16, green / 16, blue / 16)
    }

    private fun blendRgb(
        first: Int,
        second: Int,
        ratio: Float,
    ): Int {
        val inverse = 1f - ratio
        val red = (Color.red(first) * inverse + Color.red(second) * ratio).roundToInt().coerceIn(0, 255)
        val green = (Color.green(first) * inverse + Color.green(second) * ratio).roundToInt().coerceIn(0, 255)
        val blue = (Color.blue(first) * inverse + Color.blue(second) * ratio).roundToInt().coerceIn(0, 255)
        return Color.rgb(red, green, blue)
    }

    private fun withAlpha(
        color: Int,
        alpha: Int,
    ): Int = Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun baseColorFor(themeMode: CliBeatsThemeMode): Int =
        when (themeMode) {
            CliBeatsThemeMode.DARK, CliBeatsThemeMode.SYSTEM -> DARK_BASE
            CliBeatsThemeMode.AMOLED -> AMOLED_BASE
            CliBeatsThemeMode.LIGHT -> LIGHT_BASE
        }

    private fun frostedAlphaFor(themeMode: CliBeatsThemeMode): Int =
        when (themeMode) {
            CliBeatsThemeMode.DARK, CliBeatsThemeMode.SYSTEM -> FROSTED_DARK_ALPHA
            CliBeatsThemeMode.AMOLED -> FROSTED_AMOLED_ALPHA
            CliBeatsThemeMode.LIGHT -> FROSTED_LIGHT_ALPHA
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
}
