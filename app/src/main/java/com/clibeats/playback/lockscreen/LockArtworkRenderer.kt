@file:Suppress("MagicNumber")

package com.clibeats.playback.lockscreen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.roundToInt

/** Output of full-bleed lock-screen or notification artwork composition. */
internal data class RenderedLockArtwork(
    val bitmap: Bitmap,
    val plan: FullBleedFramePlan,
)

/**
 * Full-bleed edge-to-edge artwork renderer shared by static lock-screen wallpaper, live wallpaper,
 * and native landscape media notification cards. Never draws inset squares, borders, or blurred
 * extension backgrounds.
 */
internal object LockArtworkRenderer {
    private const val TOP_SCRIM_STOP = 0.28f
    private const val BOTTOM_SCRIM_START = 0.68f

    /** Pre-renders a full-bleed portrait bitmap for [android.app.WallpaperManager.FLAG_LOCK]. */
    @Suppress("LongParameterList")
    fun renderArtwork(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        autoSubject: Boolean,
        manualFocus: LockFocusPoint,
        subjectHint: LockSubjectHint? = null,
    ): RenderedLockArtwork {
        val hint =
            subjectHint ?: if (autoSubject) {
                LockCoverAnalyzer.analyzeCover(source)
            } else {
                LockSubjectHint()
            }
        val plan =
            LockFramingGeometry.planLockScreenFrame(
                sourceWidth = source.width,
                sourceHeight = source.height,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                autoSubject = autoSubject,
                manualFocus = manualFocus,
                subjectHint = hint,
            )
        val out =
            Bitmap.createBitmap(
                targetWidth.coerceAtLeast(1),
                targetHeight.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
        paintCover(Canvas(out), source, plan, addLegibilityScrim = true)
        return RenderedLockArtwork(out, plan)
    }

    /** Renders a full-bleed landscape bitmap for Android's native media notification card. */
    fun renderNotificationArtwork(
        source: Bitmap,
        subjectHint: LockSubjectHint,
        targetWidth: Int = LockFramingGeometry.DEFAULT_NOTIFICATION_WIDTH,
        targetHeight: Int = LockFramingGeometry.DEFAULT_NOTIFICATION_HEIGHT,
    ): RenderedLockArtwork {
        val plan =
            LockFramingGeometry.planNotificationFrame(
                sourceWidth = source.width,
                sourceHeight = source.height,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                subjectHint = subjectHint,
            )
        val out =
            Bitmap.createBitmap(
                targetWidth.coerceAtLeast(1),
                targetHeight.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
        // SystemUI applies its own native text-legibility scrim on the media card; keep artwork vivid.
        paintCover(Canvas(out), source, plan, addLegibilityScrim = false)
        return RenderedLockArtwork(out, plan)
    }

    /** Renders the user's private restore wallpaper into an exact full-bleed portrait bitmap. */
    fun renderRestore(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        focus: LockFocusPoint,
    ): Bitmap {
        val tw = targetWidth.coerceAtLeast(1)
        val th = targetHeight.coerceAtLeast(1)
        val crop = LockFramingGeometry.computeRestoreCrop(source.width, source.height, tw, th, focus)
        val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        Canvas(out).drawBitmap(source, crop.toIntRect(source.width, source.height), Rect(0, 0, tw, th), paint)
        return out
    }

    /** Shared full-bleed edge-to-edge canvas painter for static lock wallpaper, live wallpaper, and notifications. */
    fun paintCover(
        canvas: Canvas,
        source: Bitmap,
        plan: FullBleedFramePlan,
        addLegibilityScrim: Boolean = true,
    ) {
        val width = canvas.width.coerceAtLeast(1)
        val height = canvas.height.coerceAtLeast(1)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(
            source,
            plan.sourceCrop.toIntRect(source.width, source.height),
            RectF(0f, 0f, width.toFloat(), height.toFloat()),
            paint,
        )
        if (addLegibilityScrim) {
            drawLockLegibilityScrim(canvas, width.toFloat(), height.toFloat())
        }
    }

    private fun drawLockLegibilityScrim(
        canvas: Canvas,
        width: Float,
        height: Float,
    ) {
        // Subtle edge gradient solely so the native lock clock and bottom icons remain readable on bright covers.
        val scrimPaint =
            Paint().apply {
                shader =
                    LinearGradient(
                        0f,
                        0f,
                        0f,
                        height,
                        intArrayOf(
                            Color.argb(90, 0, 0, 0),
                            Color.TRANSPARENT,
                            Color.TRANSPARENT,
                            Color.argb(105, 0, 0, 0),
                        ),
                        floatArrayOf(0f, TOP_SCRIM_STOP, BOTTOM_SCRIM_START, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawRect(0f, 0f, width, height, scrimPaint)
    }

    private fun RectBox.toIntRect(
        maxW: Int,
        maxH: Int,
    ): Rect =
        Rect(
            left.roundToInt().coerceIn(0, maxW - 1),
            top.roundToInt().coerceIn(0, maxH - 1),
            right.roundToInt().coerceIn(1, maxW),
            bottom.roundToInt().coerceIn(1, maxH),
        )
}
