@file:Suppress("MagicNumber")

package com.clibeats.playback.lockscreen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.media.FaceDetector
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lightweight on-device cover analyzer (no cloud uploads, runs once per unique album cover).
 * Uses Android's built-in [FaceDetector] plus gradient saliency to find faces and visually
 * prominent artwork/text regions, producing normalized coordinates shared by portrait lock-screen
 * wallpaper and landscape notification full-bleed crops.
 */
internal object LockCoverAnalyzer {
    private const val ANALYZE_MAX_PX = 320
    private const val MAX_FACES = 6
    private const val MIN_RAW_FACE_CONFIDENCE = 0.2f

    fun analyzeCover(source: Bitmap): LockSubjectHint {
        val sw = source.width.coerceAtLeast(1)
        val sh = source.height.coerceAtLeast(1)
        val scale = min(1f, ANALYZE_MAX_PX.toFloat() / maxOf(sw, sh))
        // FaceDetector requires an even width and RGB_565 config.
        val sampleW = ((sw * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
        val sampleH = (sh * scale).roundToInt().coerceAtLeast(2)

        val rgb565 = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.RGB_565)
        try {
            val canvas = Canvas(rgb565)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(source, null, Rect(0, 0, sampleW, sampleH), paint)

            val rawFaces = arrayOfNulls<FaceDetector.Face>(MAX_FACES)
            val detected =
                runCatching { FaceDetector(sampleW, sampleH, MAX_FACES).findFaces(rgb565, rawFaces) }
                    .getOrDefault(0)
            val validFaces =
                rawFaces.take(detected)
                    .filterNotNull()
                    .filter { it.confidence() >= MIN_RAW_FACE_CONFIDENCE }
            val faceHints = toFaceHints(validFaces, sampleW, sampleH)
            val primary = faceHints.maxByOrNull { it.confidence * it.radiusFraction.coerceAtLeast(0.05f) }
            val bounds = computeNormalizedFacesBounds(faceHints)

            val pixels = IntArray(sampleW * sampleH)
            rgb565.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)
            val (salX, salY, salConf) = estimateSaliencyCenter(pixels, sampleW, sampleH)

            return LockSubjectHint(
                faceCount = faceHints.size,
                primaryFaceX = primary?.x ?: LockFocusPoint.DEFAULT_FOCUS,
                primaryFaceY = primary?.y ?: LockFocusPoint.DEFAULT_FOCUS,
                primaryFaceRadiusFraction = primary?.radiusFraction ?: 0f,
                primaryFaceConfidence = primary?.confidence ?: 0f,
                faces = faceHints,
                facesBounds = bounds,
                salientX = salX,
                salientY = salY,
                salientConfidence = salConf,
            )
        } finally {
            rgb565.recycle()
        }
    }

    private fun toFaceHints(
        faces: List<FaceDetector.Face>,
        w: Int,
        h: Int,
    ): List<LockFaceHint> {
        val pt = PointF()
        val minDim = min(w, h).coerceAtLeast(1).toFloat()
        return faces.map { face ->
            face.getMidPoint(pt)
            LockFaceHint(
                x = (pt.x / w).coerceIn(0f, 1f),
                y = (pt.y / h).coerceIn(0f, 1f),
                radiusFraction = (face.eyesDistance() / minDim).coerceIn(0.02f, 0.5f),
                confidence = face.confidence().coerceIn(0f, 1f),
            )
        }
    }

    private fun computeNormalizedFacesBounds(faces: List<LockFaceHint>): RectBox? {
        if (faces.isEmpty()) return null
        var minL = 1f
        var minT = 1f
        var maxR = 0f
        var maxB = 0f
        for (face in faces) {
            val r = face.radiusFraction
            minL = minOf(minL, (face.x - r * 1.1f).coerceIn(0f, 1f))
            minT = minOf(minT, (face.y - r * 1.35f).coerceIn(0f, 1f))
            maxR = maxOf(maxR, (face.x + r * 1.1f).coerceIn(0f, 1f))
            maxB = maxOf(maxB, (face.y + r * 1.55f).coerceIn(0f, 1f))
        }
        return RectBox(minL, minT, maxR, maxB)
    }

    /** Computes a gradient-weighted saliency center + concentration confidence (0..1). */
    private fun estimateSaliencyCenter(
        pixels: IntArray,
        w: Int,
        h: Int,
    ): Triple<Float, Float, Float> {
        var sumW = 0.0
        var sumX = 0.0
        var sumY = 0.0
        for (y in 2 until h - 2 step 3) {
            val row = y * w
            for (x in 2 until w - 2 step 3) {
                val energy = gradientEnergy(pixels, row, x, w)
                if (energy > 16) {
                    val weight = energy.toDouble()
                    sumW += weight
                    sumX += weight * (x.toDouble() / w)
                    sumY += weight * (y.toDouble() / h)
                }
            }
        }
        if (sumW <= 1.0) {
            return Triple(LockFocusPoint.DEFAULT_FOCUS, LockFocusPoint.DEFAULT_FOCUS, 0f)
        }
        val cx = (sumX / sumW).toFloat().coerceIn(0f, 1f)
        val cy = (sumY / sumW).toFloat().coerceIn(0f, 1f)
        val nearW = energyNearCenter(pixels, w, h, cx, cy)
        val concentration = (nearW / sumW).toFloat().coerceIn(0f, 1f)
        return Triple(cx, cy, concentration)
    }

    private fun energyNearCenter(
        pixels: IntArray,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
    ): Double {
        var nearW = 0.0
        for (y in 2 until h - 2 step 3) {
            val row = y * w
            val ny = y.toFloat() / h
            for (x in 2 until w - 2 step 3) {
                val energy = gradientEnergy(pixels, row, x, w)
                val nx = x.toFloat() / w
                if (energy > 16 && abs(nx - cx) <= 0.25f && abs(ny - cy) <= 0.25f) {
                    nearW += energy
                }
            }
        }
        return nearW
    }

    private fun gradientEnergy(
        pixels: IntArray,
        row: Int,
        x: Int,
        w: Int,
    ): Int {
        val c = luma(pixels[row + x])
        return abs(c - luma(pixels[row + x + 2])) + abs(c - luma(pixels[row + 2 * w + x]))
    }

    private fun luma(pixel: Int): Int {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return (r * 77 + g * 150 + b * 29) shr 8
    }
}
