@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.os.Build
import android.util.Log
import com.clibeats.domain.model.WidgetStyle
import com.clibeats.presentation.theme.CliBeatsThemeMode
import kotlin.math.min
import kotlin.math.roundToInt

private const val WASH_WIDTH_PX = 192
private const val WASH_HEIGHT_PX = 96
internal const val ARTWORK_SIZE_PX = 144

private const val DARK_BASE = 0xFF0E0F12.toInt()
private const val AMOLED_BASE = 0xFF040406.toInt()
private const val LIGHT_BASE = 0xFFF4F4F0.toInt()

private const val ART_GLOW_ALPHA_DARK = 68
private const val ART_GLOW_ALPHA_LIGHT = 44
private const val WALLPAPER_TINT_ALPHA = 48
private const val DITHER_STRENGTH = 2
private const val WALLPAPER_TOP_MIX = 0.24f
private const val WALLPAPER_BOTTOM_MIX = 0.16f

data class WidgetVisualAssets(
    val backdrop: Bitmap,
    val framedArtwork: Bitmap?,
    val hasOpticalRim: Boolean = false,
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
        allowHardware: Boolean = false,
    ): WidgetVisualAssets {
        val glass = if (allowHardware) renderColoredGlassBackdrop(artwork, snapshot) else null
        return WidgetVisualAssets(
            backdrop = glass ?: renderBackdrop(artwork, snapshot),
            framedArtwork = artwork?.let(::renderFramedArtwork),
            hasOpticalRim = glass != null,
        )
    }

    private fun renderBackdrop(
        artwork: Bitmap?,
        snapshot: WidgetStateSnapshot,
    ): Bitmap {
        val out = Bitmap.createBitmap(WASH_WIDTH_PX, WASH_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val baseColor = baseColorFor(snapshot.themeMode)
        val alpha = (255 * snapshot.backdropOpacityPercent / 100f).roundToInt()

        when (snapshot.widgetStyle) {
            WidgetStyle.SOLID_TUI -> canvas.drawColor(withAlpha(baseColor, alpha))
            WidgetStyle.BORDERLESS -> {
                val color = if (alpha == 0) Color.TRANSPARENT else withAlpha(baseColor, alpha)
                canvas.drawColor(color)
            }
            WidgetStyle.TRANSLUCENT -> {
                val tint = blendRgb(baseColor, snapshot.wallpaperPrimaryArgb ?: baseColor, WALLPAPER_TOP_MIX)
                canvas.drawColor(withAlpha(tint, alpha))
            }
            WidgetStyle.LIQUID_GLASS -> {
                // Leave the wallpaper visible and borrow only a hint of colour from the cover.
                val artTone = artwork?.let(::sampleAverageColor) ?: baseColor
                canvas.drawColor(withAlpha(blendRgb(baseColor, artTone, 0.12f), alpha))
            }
            WidgetStyle.COLORED_GLASS -> {
                drawColoredGlass(canvas, baseColor, artwork, snapshot)
                applyTriangularDither(out, alpha)
            }
            WidgetStyle.FROSTED_GLASS -> {
                drawGlassWash(canvas, baseColor, snapshot)
                drawArtGlow(canvas, artwork, snapshot.accentArgb, snapshot.themeMode)
                applyTriangularDither(out, alpha)
            }
        }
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

    private fun renderFramedArtwork(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(ARTWORK_SIZE_PX, ARTWORK_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val crop = centerCropRect(source.width, source.height)
        val scale = ARTWORK_SIZE_PX.toFloat() / crop.width()
        val transform =
            Matrix().apply {
                setTranslate(-crop.left.toFloat(), -crop.top.toFloat())
                postScale(scale, scale)
            }
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader =
                    BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                        setLocalMatrix(transform)
                    }
            }
        val size = ARTWORK_SIZE_PX.toFloat()
        // At the typical 48dp cover size these scale to a 10dp radius and a one pixel hairline.
        val radius = 30f
        canvas.drawRoundRect(0f, 0f, size, size, radius, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = withAlpha(Color.WHITE, 60)
        canvas.drawRoundRect(0.5f, 0.5f, size - 0.5f, size - 0.5f, radius, radius, paint)
        return out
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

@Suppress("TooGenericExceptionCaught") // GPU and buffer failures vary by device and driver.
private fun renderColoredGlassBackdrop(
    artwork: Bitmap?,
    snapshot: WidgetStateSnapshot,
): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || snapshot.widgetStyle != WidgetStyle.COLORED_GLASS) {
        return null
    }
    val base = baseColorFor(snapshot.themeMode)
    val seed = liquidGlassSource(artwork, snapshot, base)
    return try {
        WidgetLiquidGlassRenderer.render(
            seed,
            snapshot.themeMode == CliBeatsThemeMode.LIGHT,
            snapshot.backdropOpacityPercent / 100f,
        )
    } catch (error: RuntimeException) {
        Log.w("WidgetBackdrop", "Coloured glass unavailable; using CPU fallback", error)
        null
    } finally {
        seed.recycle()
    }
}

private fun liquidGlassSource(
    artwork: Bitmap?,
    snapshot: WidgetStateSnapshot,
    base: Int,
): Bitmap {
    val source = Bitmap.createBitmap(LIQUID_WIDTH_PX, LIQUID_HEIGHT_PX, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(source)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    paint.shader =
        LinearGradient(
            0f,
            0f,
            source.width.toFloat(),
            source.height.toFloat(),
            snapshot.wallpaperPrimaryArgb ?: base,
            snapshot.wallpaperSecondaryArgb ?: snapshot.accentArgb,
            Shader.TileMode.CLAMP,
        )
    canvas.drawPaint(paint)
    if (artwork != null) {
        val side = artwork.height.coerceAtMost(artwork.width / 2).coerceAtLeast(1)
        val left = (artwork.width - side * 2).coerceAtLeast(0) / 2
        val top = (artwork.height - side) / 2
        val crop = Rect(left, top, (left + side * 2).coerceAtMost(artwork.width), top + side)
        paint.shader = null
        paint.alpha = 180
        canvas.drawBitmap(artwork, crop, Rect(0, 0, source.width, source.height), paint)
    }
    return source
}

private fun drawColoredGlass(
    canvas: Canvas,
    baseColor: Int,
    artwork: Bitmap?,
    snapshot: WidgetStateSnapshot,
) {
    val isLight = snapshot.themeMode == CliBeatsThemeMode.LIGHT
    val (topRaw, centerRaw, bottomRaw) =
        if (artwork != null && !artwork.isRecycled) {
            sampleVibrantRegions(artwork)
        } else {
            Triple(
                snapshot.wallpaperPrimaryArgb ?: snapshot.accentArgb,
                snapshot.accentArgb,
                snapshot.wallpaperSecondaryArgb ?: baseColor,
            )
        }
    val baseWeight = if (isLight) 0.48f else 0.34f
    val topTone = blendRgb(boostSaturation(topRaw, 1.38f, isLight), baseColor, baseWeight)
    val bottomTone = blendRgb(boostSaturation(bottomRaw, 1.32f, isLight), baseColor, baseWeight + 0.08f)
    val centerTone = boostSaturation(centerRaw, 1.45f, isLight)

    val w = WASH_WIDTH_PX.toFloat()
    val h = WASH_HEIGHT_PX.toFloat()
    val gradientPaint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(0f, 0f, w, h, topTone, bottomTone, Shader.TileMode.CLAMP)
        }
    canvas.drawRect(0f, 0f, w, h, gradientPaint)

    val glowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader =
                RadialGradient(
                    w * 0.25f,
                    h * 0.42f,
                    w * 0.72f,
                    intArrayOf(
                        withAlpha(centerTone, if (isLight) 96 else 128),
                        withAlpha(topTone, 36),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
        }
    canvas.drawRect(0f, 0f, w, h, glowPaint)

    val sheenPaint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader =
                LinearGradient(
                    0f,
                    0f,
                    w * 0.65f,
                    h * 0.65f,
                    withAlpha(Color.WHITE, if (isLight) 40 else 22),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
        }
    canvas.drawRect(0f, 0f, w, h, sheenPaint)
}

private fun sampleVibrantRegions(bitmap: Bitmap): Triple<Int, Int, Int> {
    val tiny = Bitmap.createScaledBitmap(bitmap, 4, 4, true)
    val top = tiny.getPixel(0, 0)
    val center = tiny.getPixel(2, 1)
    val bottom = tiny.getPixel(3, 3)
    if (tiny !== bitmap) tiny.recycle()
    return Triple(top, center, bottom)
}

private fun boostSaturation(
    color: Int,
    satFactor: Float,
    isLight: Boolean,
): Int {
    val hsv = FloatArray(3)
    Color.colorToHSV(color, hsv)
    hsv[1] = (hsv[1] * satFactor).coerceIn(0f, 1f)
    hsv[2] =
        if (isLight) {
            hsv[2].coerceIn(0.45f, 0.92f)
        } else {
            hsv[2].coerceIn(0.24f, 0.78f)
        }
    return Color.HSVToColor(hsv)
}

private fun drawGlassWash(
    canvas: Canvas,
    baseColor: Int,
    snapshot: WidgetStateSnapshot,
) {
    val topTint = blendRgb(baseColor, snapshot.wallpaperPrimaryArgb ?: baseColor, WALLPAPER_TOP_MIX)
    val bottomTint = blendRgb(baseColor, snapshot.wallpaperSecondaryArgb ?: baseColor, WALLPAPER_BOTTOM_MIX)
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader =
                LinearGradient(
                    0f,
                    0f,
                    WASH_WIDTH_PX.toFloat(),
                    WASH_HEIGHT_PX.toFloat(),
                    topTint,
                    bottomTint,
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

private fun applyTriangularDither(
    bitmap: Bitmap,
    alpha: Int,
) {
    val width = bitmap.width
    val height = bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

    var seed = 0x517CC1B7
    for (index in pixels.indices) {
        val pixel = pixels[index]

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

private fun baseColorFor(themeMode: CliBeatsThemeMode): Int =
    when (themeMode) {
        CliBeatsThemeMode.DARK, CliBeatsThemeMode.SYSTEM -> DARK_BASE
        CliBeatsThemeMode.AMOLED -> AMOLED_BASE
        CliBeatsThemeMode.LIGHT -> LIGHT_BASE
    }
