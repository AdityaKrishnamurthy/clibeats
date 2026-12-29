@file:Suppress("MagicNumber", "ReturnCount", "TooManyFunctions")

package com.clibeats.playback.lockscreen

import kotlin.math.abs

/** Platform-independent rectangle in pixel coordinates for testable framing math. */
data class RectBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/** Deterministic edge-to-edge full-bleed crop plan for lock screen or notification artwork. */
data class FullBleedFramePlan(
    val sourceCrop: RectBox,
    val targetWidth: Float,
    val targetHeight: Float,
    val focusUsed: LockFocusPoint,
)

/**
 * Pure full-bleed framing geometry shared by static lock wallpaper, live wallpaper,
 * and native landscape media notification cards.
 *
 * Always fills 100% of the destination surface edge-to-edge while preserving source aspect ratio
 * without stretching, inset squares, borders, or blurred backgrounds.
 */
object LockFramingGeometry {
    private const val MIN_FACE_CONFIDENCE = 0.40f
    private const val MIN_SALIENT_CONFIDENCE = 0.35f
    private const val LOCK_IDEAL_FACE_Y = 0.40f
    private const val LOCK_CLOCK_SAFE_TOP = 0.22f
    private const val NOTIF_IDEAL_FACE_Y = 0.36f
    private const val NOTIF_CONTROLS_BOTTOM = 0.74f
    private const val NOTIF_TITLE_MAX_X = 0.38f
    private const val NOTIF_PLAY_MIN_X = 0.80f

    const val DEFAULT_NOTIFICATION_WIDTH = 960
    const val DEFAULT_NOTIFICATION_HEIGHT = 480

    /**
     * Computes a source crop matching [targetWidth]:[targetHeight] centered as closely as possible on [focus]
     * with zero stretching and zero out-of-bounds areas.
     */
    fun computeRestoreCrop(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
        focus: LockFocusPoint = LockFocusPoint.CENTER,
    ): RectBox {
        val sw = sourceWidth.coerceAtLeast(1).toFloat()
        val sh = sourceHeight.coerceAtLeast(1).toFloat()
        val tw = targetWidth.coerceAtLeast(1).toFloat()
        val th = targetHeight.coerceAtLeast(1).toFloat()
        val clamped = focus.clamped()
        val sourceAspect = sw / sh
        val targetAspect = tw / th

        val cropW: Float
        val cropH: Float
        if (sourceAspect > targetAspect) {
            cropH = sh
            cropW = (sh * targetAspect).coerceAtMost(sw)
        } else {
            cropW = sw
            cropH = (sw / targetAspect).coerceAtMost(sh)
        }
        val left = (clamped.x * sw - cropW / 2f).coerceIn(0f, (sw - cropW).coerceAtLeast(0f))
        val top = (clamped.y * sh - cropH / 2f).coerceIn(0f, (sh - cropH).coerceAtLeast(0f))
        return RectBox(left, top, left + cropW, top + cropH)
    }

    /**
     * Plans an edge-to-edge full-bleed portrait crop for the lock-screen wallpaper.
     * Shifts toward left/right/centered faces, maximizes retained faces for groups, follows
     * visual saliency when no faces are found, and uses a clean center crop on low confidence.
     */
    @Suppress("LongParameterList")
    fun planLockScreenFrame(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
        autoSubject: Boolean = true,
        manualFocus: LockFocusPoint = LockFocusPoint.CENTER,
        subjectHint: LockSubjectHint = LockSubjectHint(),
    ): FullBleedFramePlan {
        val tw = targetWidth.coerceAtLeast(1).toFloat()
        val th = targetHeight.coerceAtLeast(1).toFloat()
        val focus =
            if (!autoSubject) {
                manualFocus.clamped()
            } else {
                resolveLockFocus(sourceWidth, sourceHeight, targetWidth, targetHeight, subjectHint)
            }
        val crop = computeRestoreCrop(sourceWidth, sourceHeight, targetWidth, targetHeight, focus)
        return FullBleedFramePlan(crop, tw, th, focus)
    }

    /**
     * Plans an edge-to-edge full-bleed landscape crop for Android's native MediaSession notification card
     * (typically ~2:1, observed 994x483 on Android 15 / Nothing OS).
     * Keeps detected faces/subjects above the bottom progress/control strip and shifts horizontally
     * away from left title text and right Play button when horizontal slack allows.
     */
    fun planNotificationFrame(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int = DEFAULT_NOTIFICATION_WIDTH,
        targetHeight: Int = DEFAULT_NOTIFICATION_HEIGHT,
        subjectHint: LockSubjectHint = LockSubjectHint(),
    ): FullBleedFramePlan {
        val tw = targetWidth.coerceAtLeast(1).toFloat()
        val th = targetHeight.coerceAtLeast(1).toFloat()
        val focus = resolveNotificationFocus(sourceWidth, sourceHeight, targetWidth, targetHeight, subjectHint)
        val crop = computeRestoreCrop(sourceWidth, sourceHeight, targetWidth, targetHeight, focus)
        return FullBleedFramePlan(crop, tw, th, focus)
    }

    private fun resolveLockFocus(
        sw: Int,
        sh: Int,
        tw: Int,
        th: Int,
        hint: LockSubjectHint,
    ): LockFocusPoint {
        val faces = effectiveFaces(hint)
        if (faces.size > 1) {
            return bestGroupFocus(sw, sh, tw, th, faces, idealY = LOCK_IDEAL_FACE_Y, forNotification = false)
        }
        val solo = faces.firstOrNull()
        if (solo != null) {
            val targetAspect = tw.coerceAtLeast(1).toFloat() / th.coerceAtLeast(1).toFloat()
            val focusY = shiftedFocusY(solo.y, sw, sh, targetAspect, LOCK_IDEAL_FACE_Y)
            return LockFocusPoint(solo.x, focusY).clamped()
        }
        return if (hint.salientConfidence >= MIN_SALIENT_CONFIDENCE) {
            LockFocusPoint(hint.salientX, hint.salientY).clamped()
        } else {
            LockFocusPoint.CENTER
        }
    }

    private fun resolveNotificationFocus(
        sw: Int,
        sh: Int,
        tw: Int,
        th: Int,
        hint: LockSubjectHint,
    ): LockFocusPoint {
        val faces = effectiveFaces(hint)
        if (faces.size > 1) {
            return bestGroupFocus(sw, sh, tw, th, faces, idealY = NOTIF_IDEAL_FACE_Y, forNotification = true)
        }
        val targetAspect = tw.coerceAtLeast(1).toFloat() / th.coerceAtLeast(1).toFloat()
        val solo = faces.firstOrNull()
        if (solo != null) {
            val focusY = shiftedFocusY(solo.y, sw, sh, targetAspect, NOTIF_IDEAL_FACE_Y)
            return LockFocusPoint(solo.x, focusY).clamped()
        }
        return if (hint.salientConfidence >= MIN_SALIENT_CONFIDENCE) {
            // Gently lift salient subject above the bottom notification progress bar/controls.
            val focusY = shiftedFocusY(hint.salientY, sw, sh, targetAspect, 0.42f)
            LockFocusPoint(hint.salientX, focusY).clamped()
        } else {
            LockFocusPoint.CENTER
        }
    }

    private fun effectiveFaces(hint: LockSubjectHint): List<LockFaceHint> {
        val explicit = hint.faces.filter { it.confidence >= MIN_FACE_CONFIDENCE }
        if (explicit.isNotEmpty()) return explicit
        if (hint.faceCount > 0 && hint.primaryFaceConfidence >= MIN_FACE_CONFIDENCE) {
            val bounds = hint.facesBounds
            if (hint.faceCount > 1 && bounds != null) {
                return listOf(
                    LockFaceHint(
                        x = bounds.centerX,
                        y = bounds.centerY,
                        radiusFraction = hint.primaryFaceRadiusFraction,
                        confidence = hint.primaryFaceConfidence,
                    ),
                )
            }
            return listOf(
                LockFaceHint(
                    x = hint.primaryFaceX,
                    y = hint.primaryFaceY,
                    radiusFraction = hint.primaryFaceRadiusFraction.coerceAtLeast(0.06f),
                    confidence = hint.primaryFaceConfidence,
                ),
            )
        }
        return emptyList()
    }

    /**
     * Evaluates candidate full-bleed crop positions across every detected face, pair midpoints,
     * and the weighted centroid to retain as many important faces as possible.
     */
    @Suppress("LongParameterList")
    private fun bestGroupFocus(
        sw: Int,
        sh: Int,
        tw: Int,
        th: Int,
        faces: List<LockFaceHint>,
        idealY: Float,
        forNotification: Boolean,
    ): LockFocusPoint {
        val candidates = buildGroupCandidates(faces, sw, sh, tw, th, idealY)
        var best = LockFocusPoint.CENTER
        var bestScore = Float.NEGATIVE_INFINITY
        for (candidate in candidates) {
            val crop = computeRestoreCrop(sw, sh, tw, th, candidate)
            val score = scoreGroupCrop(crop, sw.toFloat(), sh.toFloat(), faces, forNotification)
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
    }

    @Suppress("LongParameterList")
    private fun buildGroupCandidates(
        faces: List<LockFaceHint>,
        sw: Int,
        sh: Int,
        tw: Int,
        th: Int,
        idealY: Float,
    ): List<LockFocusPoint> {
        val targetAspect = tw.coerceAtLeast(1).toFloat() / th.coerceAtLeast(1).toFloat()
        val list = ArrayList<LockFocusPoint>(faces.size * faces.size + 2)
        var sumW = 0f
        var sumX = 0f
        var sumY = 0f
        for (f in faces) {
            val w = f.confidence * f.radiusFraction.coerceAtLeast(0.05f)
            sumW += w
            sumX += f.x * w
            sumY += f.y * w
            list.add(LockFocusPoint(f.x, shiftedFocusY(f.y, sw, sh, targetAspect, idealY)).clamped())
        }
        if (sumW > 0f) {
            val cx = sumX / sumW
            val cy = sumY / sumW
            list.add(LockFocusPoint(cx, shiftedFocusY(cy, sw, sh, targetAspect, idealY)).clamped())
        }
        for (i in faces.indices) {
            for (j in i + 1 until faces.size) {
                val mx = (faces[i].x + faces[j].x) / 2f
                val my = (faces[i].y + faces[j].y) / 2f
                list.add(LockFocusPoint(mx, shiftedFocusY(my, sw, sh, targetAspect, idealY)).clamped())
            }
        }
        list.add(LockFocusPoint.CENTER)
        return list
    }

    private fun scoreGroupCrop(
        crop: RectBox,
        sw: Float,
        sh: Float,
        faces: List<LockFaceHint>,
        forNotification: Boolean,
    ): Float {
        var score = 0f
        val cw = crop.width.coerceAtLeast(1f)
        val ch = crop.height.coerceAtLeast(1f)
        val minDim = minOf(sw, sh)
        for (face in faces) {
            val importance = face.confidence * (0.5f + face.radiusFraction * 4f)
            val fx = face.x * sw
            val fy = face.y * sh
            val r = (face.radiusFraction * minDim).coerceAtLeast(minDim * 0.05f)
            val fullyInside =
                fx - r >= crop.left &&
                    fx + r <= crop.right &&
                    fy - r >= crop.top &&
                    fy + r <= crop.bottom
            val centerInside = fx in crop.left..crop.right && fy in crop.top..crop.bottom
            score +=
                when {
                    fullyInside -> importance * 2.0f
                    centerInside -> importance * 0.9f
                    else -> 0f
                }
            if (centerInside) {
                val relX = (fx - crop.left) / cw
                val relY = (fy - crop.top) / ch
                score += uiClearanceBonus(relX, relY, forNotification) * importance
            }
        }
        // Slight preference for centering when face retention scores tie.
        val centerBias = 1f - abs((crop.centerX / sw) - 0.5f) * 0.05f
        return score + centerBias * 0.01f
    }

    private fun uiClearanceBonus(
        relX: Float,
        relY: Float,
        forNotification: Boolean,
    ): Float =
        if (forNotification) {
            var bonus = if (relY in 0.12f..NOTIF_CONTROLS_BOTTOM) 0.25f else -0.15f
            if (relX in NOTIF_TITLE_MAX_X..NOTIF_PLAY_MIN_X) bonus += 0.12f
            bonus
        } else {
            if (relY in LOCK_CLOCK_SAFE_TOP..0.72f) 0.20f else -0.10f
        }

    private fun shiftedFocusY(
        subjectY: Float,
        sw: Int,
        sh: Int,
        targetAspect: Float,
        idealRelY: Float,
    ): Float {
        val srcW = sw.coerceAtLeast(1).toFloat()
        val srcH = sh.coerceAtLeast(1).toFloat()
        val cropH = if (srcW / srcH > targetAspect) srcH else (srcW / targetAspect).coerceAtMost(srcH)
        return ((subjectY * srcH + (0.5f - idealRelY) * cropH) / srcH).coerceIn(0f, 1f)
    }
}
