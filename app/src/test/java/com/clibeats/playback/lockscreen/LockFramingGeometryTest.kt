@file:Suppress("MagicNumber")

package com.clibeats.playback.lockscreen

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LockFramingGeometryTest {
    @Test
    fun `lock screen full-bleed shifts crop left, right, and center around detected face without stretching`() {
        val leftFace =
            LockSubjectHint(
                faceCount = 1,
                primaryFaceX = 0.18f,
                primaryFaceY = 0.42f,
                primaryFaceRadiusFraction = 0.08f,
                primaryFaceConfidence = 0.85f,
            )
        val leftPlan = LockFramingGeometry.planLockScreenFrame(1080, 1080, 1080, 2400, subjectHint = leftFace)
        assertThat(leftPlan.sourceCrop.width / leftPlan.sourceCrop.height).isWithin(0.002f).of(1080f / 2400f)
        assertThat(leftPlan.sourceCrop.left).isWithin(0.5f).of(0f)

        val rightFace = leftFace.copy(primaryFaceX = 0.84f)
        val rightPlan = LockFramingGeometry.planLockScreenFrame(1080, 1080, 1080, 2400, subjectHint = rightFace)
        assertThat(rightPlan.sourceCrop.width / rightPlan.sourceCrop.height).isWithin(0.002f).of(1080f / 2400f)
        assertThat(rightPlan.sourceCrop.right).isWithin(0.5f).of(1080f)

        val centerFace = leftFace.copy(primaryFaceX = 0.50f)
        val centerPlan = LockFramingGeometry.planLockScreenFrame(1080, 1080, 1080, 2400, subjectHint = centerFace)
        assertThat(centerPlan.sourceCrop.centerX).isWithin(0.5f).of(540f)
        assertThat(centerPlan.sourceCrop.width / centerPlan.sourceCrop.height).isWithin(0.002f).of(1080f / 2400f)
    }

    @Test
    fun `lock screen full-bleed retains maximum important faces for multi-face group covers`() {
        // Two important faces clustered on the right half + one distant low-confidence face on far left
        val groupHint =
            LockSubjectHint(
                faceCount = 3,
                faces =
                    listOf(
                        LockFaceHint(x = 0.10f, y = 0.45f, radiusFraction = 0.05f, confidence = 0.45f),
                        LockFaceHint(x = 0.68f, y = 0.42f, radiusFraction = 0.08f, confidence = 0.90f),
                        LockFaceHint(x = 0.82f, y = 0.44f, radiusFraction = 0.08f, confidence = 0.88f),
                    ),
            )
        val plan = LockFramingGeometry.planLockScreenFrame(1080, 1080, 1080, 2400, subjectHint = groupHint)

        // Full-bleed aspect ratio preserved (never falls back to square inset!)
        assertThat(plan.sourceCrop.width / plan.sourceCrop.height).isWithin(0.002f).of(1080f / 2400f)
        // Both main right-side faces stay inside the chosen full-bleed portrait crop
        assertThat(0.68f * 1080f).isAtLeast(plan.sourceCrop.left)
        assertThat(0.82f * 1080f).isAtMost(plan.sourceCrop.right)
    }

    @Test
    fun `lock screen uses saliency when no faces exist and normal center crop on low confidence`() {
        val salientRight = LockSubjectHint(faceCount = 0, salientX = 0.80f, salientY = 0.50f, salientConfidence = 0.65f)
        val salientPlan = LockFramingGeometry.planLockScreenFrame(1080, 1080, 1080, 2400, subjectHint = salientRight)
        assertThat(salientPlan.sourceCrop.centerX).isGreaterThan(700f)

        val lowConfidence =
            LockSubjectHint(
                faceCount = 1,
                primaryFaceX = 0.12f,
                primaryFaceConfidence = 0.20f,
                salientX = 0.85f,
                salientConfidence = 0.15f,
            )
        val fallbackCenter =
            LockFramingGeometry.planLockScreenFrame(
                sourceWidth = 1080,
                sourceHeight = 1080,
                targetWidth = 1080,
                targetHeight = 2400,
                subjectHint = lowConfidence,
            )
        assertThat(fallbackCenter.focusUsed).isEqualTo(LockFocusPoint.CENTER)
        assertThat(fallbackCenter.sourceCrop.centerX).isWithin(0.5f).of(540f)
    }

    @Test
    fun `manual focal point and restore crop stay full-bleed within bounds without stretching`() {
        val leftManual =
            LockFramingGeometry.planLockScreenFrame(
                sourceWidth = 1920,
                sourceHeight = 1080,
                targetWidth = 1080,
                targetHeight = 2400,
                autoSubject = false,
                manualFocus = LockFocusPoint(x = 0.0f, y = 0.5f),
            )
        assertThat(leftManual.sourceCrop.left).isWithin(0.01f).of(0f)
        assertThat(leftManual.sourceCrop.width / leftManual.sourceCrop.height).isWithin(0.002f).of(1080f / 2400f)

        val rightRestore = LockFramingGeometry.computeRestoreCrop(2000, 1000, 1080, 2400, LockFocusPoint(1f, 0.5f))
        assertThat(rightRestore.right).isWithin(0.01f).of(2000f)
        assertThat(rightRestore.width / rightRestore.height).isWithin(0.002f).of(1080f / 2400f)

        val tallRestore = LockFramingGeometry.computeRestoreCrop(1080, 3200, 1080, 2400, LockFocusPoint(0.5f, 1f))
        assertThat(tallRestore.bottom).isWithin(0.01f).of(3200f)
        assertThat(tallRestore.top).isWithin(0.01f).of(800f)
    }

    @Test
    fun `notification framing always produces full-bleed landscape crop keeping subjects clear of bottom controls`() {
        // Upper face on a square cover -> 2:1 full-bleed crop positioned so face sits above bottom controls
        val upperFace =
            LockSubjectHint(
                faceCount = 1,
                primaryFaceX = 0.56f,
                primaryFaceY = 0.25f,
                primaryFaceRadiusFraction = 0.08f,
                primaryFaceConfidence = 0.85f,
            )
        val upperPlan = LockFramingGeometry.planNotificationFrame(1080, 1080, 960, 480, upperFace)
        assertThat(upperPlan.sourceCrop.width / upperPlan.sourceCrop.height).isWithin(0.01f).of(2f)
        val faceRelY = (0.25f * 1080f - upperPlan.sourceCrop.top) / upperPlan.sourceCrop.height
        assertThat(faceRelY).isAtLeast(0.15f)
        assertThat(faceRelY).isAtMost(0.65f)

        // Multiple faces on a square cover -> full-bleed 2:1 crop retaining the highest-importance cluster
        val groupHint =
            LockSubjectHint(
                faceCount = 3,
                faces =
                    listOf(
                        LockFaceHint(x = 0.35f, y = 0.28f, radiusFraction = 0.07f, confidence = 0.90f),
                        LockFaceHint(x = 0.65f, y = 0.30f, radiusFraction = 0.07f, confidence = 0.88f),
                        LockFaceHint(x = 0.50f, y = 0.88f, radiusFraction = 0.05f, confidence = 0.45f),
                    ),
            )
        val groupPlan = LockFramingGeometry.planNotificationFrame(1080, 1080, 960, 480, groupHint)
        assertThat(groupPlan.sourceCrop.width / groupPlan.sourceCrop.height).isWithin(0.01f).of(2f)
        assertThat(0.28f * 1080f).isAtLeast(groupPlan.sourceCrop.top)
        assertThat(0.30f * 1080f).isAtMost(groupPlan.sourceCrop.bottom)

        // Cover without faces + low saliency -> clean full-bleed center crop (never square inset!)
        val noFace = LockSubjectHint(faceCount = 0, salientConfidence = 0.1f)
        val noFacePlan = LockFramingGeometry.planNotificationFrame(1080, 1080, 960, 480, noFace)
        assertThat(noFacePlan.sourceCrop.width / noFacePlan.sourceCrop.height).isWithin(0.01f).of(2f)
        assertThat(noFacePlan.sourceCrop.centerY).isWithin(0.5f).of(540f)
    }

    @Test
    fun `shared artwork analysis cache deduplicates size variants and evicts bounded LRU entries`() {
        val intel = ArtworkIntelligence()
        val hint = LockSubjectHint(faceCount = 1, primaryFaceX = 0.6f, primaryFaceConfidence = 0.8f)
        intel.putForTest("https://lh3.googleusercontent.com/abc=w120-h120-l90-rj", hint)

        assertThat(intel.cached("https://lh3.googleusercontent.com/abc=w1080-h1080-l90-rj")).isEqualTo(hint)

        val lru = BoundedSubjectCache(maxEntries = 2)
        lru.put("a", LockSubjectHint(faceCount = 1))
        lru.put("b", LockSubjectHint(faceCount = 2))
        lru.get("a")
        lru.put("c", LockSubjectHint(faceCount = 3))

        assertThat(lru.size()).isEqualTo(2)
        assertThat(lru.get("a")?.faceCount).isEqualTo(1)
        assertThat(lru.get("b")).isNull()
        assertThat(lru.get("c")?.faceCount).isEqualTo(3)
    }
}
