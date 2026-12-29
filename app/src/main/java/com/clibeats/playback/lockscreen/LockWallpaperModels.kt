package com.clibeats.playback.lockscreen

/** What CLIBeats last successfully wrote to [android.app.WallpaperManager.FLAG_LOCK]. */
enum class LockAppliedKind {
    NONE,
    ARTWORK,
    RESTORE,
    ;

    companion object {
        fun fromStored(name: String?): LockAppliedKind = entries.firstOrNull { it.name == name } ?: NONE
    }
}

/** Normalized focal coordinate in 0..1 image space (0.5, 0.5 = center). */
data class LockFocusPoint(
    val x: Float = DEFAULT_FOCUS,
    val y: Float = DEFAULT_FOCUS,
) {
    fun clamped(): LockFocusPoint = LockFocusPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))

    companion object {
        const val DEFAULT_FOCUS = 0.5f
        val CENTER = LockFocusPoint(DEFAULT_FOCUS, DEFAULT_FOCUS)
    }
}

/** Lightweight normalized face geometry used to pick the best full-bleed crop for groups or solo portraits. */
data class LockFaceHint(
    val x: Float,
    val y: Float,
    val radiusFraction: Float,
    val confidence: Float,
)

/** Lightweight on-device framing hints extracted once per unique cover and shared across surfaces. */
data class LockSubjectHint(
    val faceCount: Int = 0,
    val primaryFaceX: Float = LockFocusPoint.DEFAULT_FOCUS,
    val primaryFaceY: Float = LockFocusPoint.DEFAULT_FOCUS,
    val primaryFaceRadiusFraction: Float = 0f,
    val primaryFaceConfidence: Float = 0f,
    val faces: List<LockFaceHint> = emptyList(),
    val facesBounds: RectBox? = null,
    val salientX: Float = LockFocusPoint.DEFAULT_FOCUS,
    val salientY: Float = LockFocusPoint.DEFAULT_FOCUS,
    val salientConfidence: Float = 0f,
)

/** Device-local persisted state for lock-screen album art ownership and restoration. */
data class LockWallpaperState(
    val enabled: Boolean = false,
    val hasRestoreImage: Boolean = false,
    val restoreRevision: Long = 0L,
    val restoreFocus: LockFocusPoint = LockFocusPoint.CENTER,
    val fillAutoSubject: Boolean = true,
    val fillFocus: LockFocusPoint = LockFocusPoint.CENTER,
    val pauseGraceSeconds: Int = DEFAULT_PAUSE_GRACE_SEC,
    val ownedWallpaperId: Int = 0,
    val baselineWallpaperId: Int = 0,
    val appliedKind: LockAppliedKind = LockAppliedKind.NONE,
    val lastArtKey: String? = null,
    val pendingRecovery: Boolean = false,
    val legacyNeedsRestoreSetup: Boolean = false,
    val externallyReplaced: Boolean = false,
) {
    val isReadyForStaticCovers: Boolean get() = enabled && hasRestoreImage && !legacyNeedsRestoreSetup

    companion object {
        const val DEFAULT_PAUSE_GRACE_SEC = 8
    }
}

/** Observed status of [com.clibeats.presentation.lockscreen.ArtworkWallpaper] on this device. */
enum class LiveWallpaperStatus {
    ACTIVE_LOCK_ONLY,
    ACTIVE_HOME_AND_LOCK,
    ACTIVE_HOME_ONLY,
    INACTIVE,
    UNSUPPORTED,
}

/** Device-checked wallpaper capability report for Settings and mutual exclusion. */
data class LockWallpaperCapability(
    val supported: Boolean,
    val setWallpaperAllowed: Boolean,
    val livePickerAvailable: Boolean,
    val liveStatus: LiveWallpaperStatus,
    val supportsPerScreenLiveQuery: Boolean,
) {
    /** True whenever our live wallpaper service is actively rendering on the lock screen. */
    val isOurLiveActiveOnLock: Boolean
        get() =
            liveStatus == LiveWallpaperStatus.ACTIVE_LOCK_ONLY ||
                liveStatus == LiveWallpaperStatus.ACTIVE_HOME_AND_LOCK
}

/** Snapshot of playback state needed to decide whether to show cover art or restore wallpaper. */
data class LockPlaybackSnapshot(
    val trackId: String? = null,
    val artworkUrl: String? = null,
    val isPlaying: Boolean = false,
    val bufferingToPlay: Boolean = false,
    val transientInterruption: Boolean = false,
    val isEndedOrStopped: Boolean = true,
    val hasActiveTrack: Boolean = false,
)
