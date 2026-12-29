@file:Suppress("MagicNumber", "TooManyFunctions", "ReturnCount", "LargeClass")

package com.clibeats.playback.lockscreen

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/** Abstract state persistence for [LockWallpaperEngine] so tests can run purely on the JVM. */
interface LockWallpaperStateStore {
    val state: StateFlow<LockWallpaperState>

    fun current(): LockWallpaperState

    fun update(transform: (LockWallpaperState) -> LockWallpaperState): LockWallpaperState
}

/** Prepared off-thread wallpaper payload ready to commit to FLAG_LOCK. */
interface PreparedLockWallpaper {
    fun release()
}

/** Platform bridge for reading lock ID, preparing bitmaps, and writing strictly to FLAG_LOCK. */
interface LockWallpaperPlatform {
    fun currentLockWallpaperId(): Int

    fun isLiveWallpaperActiveOnLock(): Boolean

    suspend fun prepareArtwork(
        artworkUrl: String,
        state: LockWallpaperState,
    ): PreparedLockWallpaper?

    suspend fun prepareRestore(state: LockWallpaperState): PreparedLockWallpaper?

    /** Writes strictly to WallpaperManager.FLAG_LOCK. Returns the new wallpaper ID (>0), or 0 on failure. */
    suspend fun writeLockWallpaper(prepared: PreparedLockWallpaper): Int

    fun onWriteFailed(isRestore: Boolean) = Unit
}

/** Desired lock-screen action derived from playback, settings, and suppression state. */
internal sealed interface LockDesired {
    data object Idle : LockDesired

    data object Hold : LockDesired

    data class ShowArtwork(
        val artKey: String,
        val url: String,
    ) : LockDesired

    data class Restore(
        val immediate: Boolean,
        val reason: String,
    ) : LockDesired
}

/**
 * Deterministic, serialized lock-screen wallpaper engine.
 * - Uses a single [Mutex]-guarded writer off the main thread.
 * - Tracks generation numbers to cancel stale loads and reject stale writes.
 * - Rechecks lock wallpaper ownership immediately before every write and relinquishes on external changes.
 * - Reconciles after blocking writes if desired state changed while the write was in flight.
 * - Never calls WallpaperManager.clear(FLAG_LOCK); always restores from the user's private restore image.
 */
class LockWallpaperEngine(
    private val store: LockWallpaperStateStore,
    private val platform: LockWallpaperPlatform,
    private val ioDispatcher: CoroutineDispatcher,
    private val settleDelayMs: Long = DEFAULT_SETTLE_MS,
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val writeMutex = Mutex()
    private val generation = AtomicLong(0L)
    private val playback = MutableStateFlow(LockPlaybackSnapshot())
    private val suppressedUntilDeliberatePlay = MutableStateFlow(false)
    private val revision = MutableStateFlow(0L)

    @Volatile private var latestDesired: LockDesired = LockDesired.Idle
    private var watcherJob: Job? = null

    val state: StateFlow<LockWallpaperState> = store.state
    val isSuppressed: StateFlow<Boolean> = suppressedUntilDeliberatePlay.asStateFlow()

    /** Starts observing playback and preference state. Safe to call multiple times. */
    fun start() {
        if (watcherJob?.isActive == true) return
        watcherJob =
            scope.launch {
                combine(
                    playback,
                    store.state,
                    suppressedUntilDeliberatePlay,
                    revision,
                ) { snap, st, suppressed, _ ->
                    computeDesired(snap, st, suppressed)
                }.distinctUntilChanged().collectLatest { desired ->
                    latestDesired = desired
                    val gen = generation.incrementAndGet()
                    handleDesired(desired, gen)
                }
            }
    }

    fun onPlaybackChanged(snapshot: LockPlaybackSnapshot) {
        playback.value = snapshot
    }

    /** Called on deliberate user play/skip/queue selection; lifts Recents suppression. */
    fun onDeliberatePlay() {
        if (suppressedUntilDeliberatePlay.compareAndSet(true, false)) {
            revision.value++
        }
    }

    /** Called when user reopens the app activity; lifts Recents suppression and reconciles recovery. */
    fun onAppReopened() {
        val lifted = suppressedUntilDeliberatePlay.compareAndSet(true, false)
        scope.launch {
            reconcileOwnershipAndRecovery()
            if (lifted) revision.value++
        }
    }

    /** Reconciles pending recovery (e.g. after process death) on app/service startup. */
    suspend fun reconcileOwnershipAndRecovery() {
        val st = store.current()
        if (platform.isLiveWallpaperActiveOnLock()) return
        val currentId = platform.currentLockWallpaperId()

        // Detect external wallpaper change while app was inactive or dead.
        if (st.appliedKind == LockAppliedKind.ARTWORK && st.ownedWallpaperId != 0 && currentId != st.ownedWallpaperId) {
            relinquishOwnership()
            return
        }
        if (isExternallyChangedWhileIdle(st, currentId)) {
            relinquishOwnership()
            return
        }

        val snap = playback.value
        val playbackIdle = !snap.isPlaying && !snap.bufferingToPlay && !snap.transientInterruption
        val shouldRecoverNow = st.pendingRecovery && (!st.isReadyForStaticCovers || playbackIdle)
        if (shouldRecoverNow) {
            executeRestore(reason = "startup_recovery")
        }
    }

    private fun isExternallyChangedWhileIdle(
        st: LockWallpaperState,
        currentId: Int,
    ): Boolean =
        st.enabled &&
            st.appliedKind != LockAppliedKind.ARTWORK &&
            st.baselineWallpaperId != 0 &&
            currentId != st.baselineWallpaperId

    /** Enables static lock covers after verifying a restore image is saved. */
    suspend fun setEnabled(enabled: Boolean): Boolean {
        if (!enabled) {
            suppressedUntilDeliberatePlay.value = false
            store.update { it.copy(enabled = false, externallyReplaced = false) }
            generation.incrementAndGet()
            executeRestore(reason = "user_disabled")
            revision.value++
            return false
        }
        val st = store.current()
        if (!st.hasRestoreImage || platform.isLiveWallpaperActiveOnLock()) {
            return false
        }
        val currentId = platform.currentLockWallpaperId()
        suppressedUntilDeliberatePlay.value = false
        store.update { current ->
            val keepingOwned =
                current.appliedKind == LockAppliedKind.ARTWORK &&
                    current.ownedWallpaperId != 0 &&
                    current.ownedWallpaperId == currentId
            current.copy(
                enabled = true,
                baselineWallpaperId = currentId,
                ownedWallpaperId = if (keepingOwned) currentId else 0,
                lastArtKey = if (keepingOwned) current.lastArtKey else null,
                legacyNeedsRestoreSetup = false,
                externallyReplaced = false,
            )
        }
        revision.value++
        return true
    }

    /**
     * Called when the user finishes picking or updating their restore image.
     * If a legacy install had album art stuck on Lock while nothing is playing, restores the new image once.
     */
    suspend fun onRestoreImageSaved(restoreLegacyIfIdle: Boolean = true) {
        val st = store.current()
        val snap = playback.value
        val legacyHadOwnedArt =
            restoreLegacyIfIdle &&
                st.hasRestoreImage &&
                !st.enabled &&
                st.ownedWallpaperId != 0 &&
                !snap.isPlaying &&
                !snap.bufferingToPlay
        if (legacyHadOwnedArt) {
            executeRestore(reason = "legacy_setup_cleanup")
        } else {
            revision.value++
        }
    }

    /** Restores before forgetting the restore image if CLIBeats currently owns Lock. */
    suspend fun restoreBeforeForgetting() {
        suppressedUntilDeliberatePlay.value = false
        store.update { it.copy(enabled = false) }
        generation.incrementAndGet()
        executeRestore(reason = "forget_restore_image")
    }

    /**
     * Handles Recents swipe removal.
     * - If audio continues playing: restores once and suppresses reapplication until deliberate play or reopen.
     * - If not playing: restores immediately so the lock screen returns to the user's wallpaper.
     */
    suspend fun onTaskRemoved(
        stillPlaying: Boolean,
        timeoutMs: Long = DEFAULT_TASK_REMOVED_TIMEOUT_MS,
    ) {
        if (stillPlaying) {
            suppressedUntilDeliberatePlay.value = true
        }
        generation.incrementAndGet()
        latestDesired = LockDesired.Restore(immediate = true, reason = "task_removed")
        withTimeoutOrNull(timeoutMs) {
            executeRestore(reason = "task_removed")
        }
    }

    /** Forces a re-evaluation (e.g. after framing mode or focal point changed in Settings). */
    fun notifyConfigChanged() {
        store.update { it.copy(lastArtKey = null) }
        revision.value++
    }

    internal fun computeDesired(
        snap: LockPlaybackSnapshot,
        st: LockWallpaperState,
        suppressed: Boolean,
    ): LockDesired {
        if (platform.isLiveWallpaperActiveOnLock()) return LockDesired.Idle
        val hasOwnedArtwork = st.appliedKind == LockAppliedKind.ARTWORK || st.pendingRecovery

        if (!st.isReadyForStaticCovers) {
            return restoreOrIdle(
                shouldRestore = hasOwnedArtwork && st.hasRestoreImage,
                immediate = true,
                reason = "disabled_or_unready",
            )
        }
        if (suppressed) {
            return restoreOrIdle(hasOwnedArtwork, immediate = true, reason = "suppressed_recents")
        }
        return computeActiveDesired(snap, st, hasOwnedArtwork)
    }

    private fun computeActiveDesired(
        snap: LockPlaybackSnapshot,
        st: LockWallpaperState,
        hasOwnedArtwork: Boolean,
    ): LockDesired =
        when {
            snap.isPlaying || snap.bufferingToPlay -> {
                val url = snap.artworkUrl?.takeIf { it.isNotBlank() }
                if (url != null) {
                    LockDesired.ShowArtwork(artKey = buildArtKey(url, st), url = url)
                } else {
                    restoreOrIdle(hasOwnedArtwork, immediate = true, reason = "missing_artwork")
                }
            }
            snap.transientInterruption && snap.hasActiveTrack && !snap.isEndedOrStopped -> LockDesired.Hold
            snap.isEndedOrStopped || !snap.hasActiveTrack ->
                restoreOrIdle(hasOwnedArtwork, immediate = true, reason = "stopped_or_ended")
            else -> restoreOrIdle(hasOwnedArtwork, immediate = false, reason = "paused_grace")
        }

    private fun restoreOrIdle(
        shouldRestore: Boolean,
        immediate: Boolean,
        reason: String,
    ): LockDesired =
        if (shouldRestore) {
            LockDesired.Restore(immediate = immediate, reason = reason)
        } else {
            LockDesired.Idle
        }

    private suspend fun handleDesired(
        desired: LockDesired,
        gen: Long,
    ) {
        when (desired) {
            LockDesired.Idle, LockDesired.Hold -> Unit
            is LockDesired.ShowArtwork -> handleShowArtwork(desired, gen)
            is LockDesired.Restore -> {
                if (!desired.immediate) {
                    val graceMs = store.current().pauseGraceSeconds.coerceAtLeast(1) * 1000L
                    delay(graceMs)
                }
                if (generation.get() != gen) return
                executeRestore(reason = desired.reason)
            }
        }
    }

    private suspend fun handleShowArtwork(
        desired: LockDesired.ShowArtwork,
        gen: Long,
    ) {
        val initial = store.current()
        if (initial.appliedKind == LockAppliedKind.ARTWORK && initial.lastArtKey == desired.artKey) {
            // Even when deduplicated, verify the user didn't replace the lock wallpaper externally.
            val currentId = platform.currentLockWallpaperId()
            if (initial.ownedWallpaperId != 0 && currentId != initial.ownedWallpaperId) {
                relinquishOwnership()
            }
            return
        }

        if (settleDelayMs > 0L) delay(settleDelayMs)
        if (generation.get() != gen) return

        val stateBeforeLoad = store.current()
        if (!stateBeforeLoad.isReadyForStaticCovers || suppressedUntilDeliberatePlay.value) return

        val prepared =
            try {
                platform.prepareArtwork(desired.url, stateBeforeLoad)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

        if (prepared == null) {
            if (generation.get() == gen) {
                executeRestore(reason = "artwork_load_failed")
            }
            return
        }

        try {
            commitArtwork(desired.artKey, gen, prepared)
        } finally {
            prepared.release()
        }
    }

    private suspend fun commitArtwork(
        artKey: String,
        gen: Long,
        prepared: PreparedLockWallpaper,
    ) {
        val needsPostWriteRestore =
            writeMutex.withLock {
                if (!canCommitArtwork(artKey, gen)) return@withLock false
                val newId = writeAndRecordArtwork(artKey, prepared)
                val afterDesired = latestDesired
                newId > 0 && afterDesired is LockDesired.Restore && afterDesired.immediate
            }
        if (needsPostWriteRestore) {
            executeRestore(reason = "post_write_reconcile")
        }
    }

    private fun canCommitArtwork(
        artKey: String,
        gen: Long,
    ): Boolean {
        if (generation.get() != gen || platform.isLiveWallpaperActiveOnLock()) return false
        val st = store.current()
        if (!st.isReadyForStaticCovers || suppressedUntilDeliberatePlay.value) return false
        if (st.appliedKind == LockAppliedKind.ARTWORK && st.lastArtKey == artKey) return false
        val currentId = platform.currentLockWallpaperId()
        val expectedId = expectedLockId(st)
        if (expectedId != 0 && currentId != expectedId) {
            relinquishOwnership()
            return false
        }
        return true
    }

    private fun expectedLockId(st: LockWallpaperState): Int =
        when {
            st.appliedKind == LockAppliedKind.ARTWORK && st.ownedWallpaperId != 0 -> st.ownedWallpaperId
            st.baselineWallpaperId != 0 -> st.baselineWallpaperId
            else -> 0
        }

    private suspend fun writeAndRecordArtwork(
        artKey: String,
        prepared: PreparedLockWallpaper,
    ): Int =
        withContext(NonCancellable) {
            val written = runCatching { platform.writeLockWallpaper(prepared) }.getOrDefault(0)
            if (written > 0) {
                store.update { latest ->
                    latest.copy(
                        ownedWallpaperId = written,
                        baselineWallpaperId = written,
                        appliedKind = LockAppliedKind.ARTWORK,
                        lastArtKey = artKey,
                        pendingRecovery = true,
                        externallyReplaced = false,
                    )
                }
            } else {
                platform.onWriteFailed(isRestore = false)
            }
            written
        }

    private suspend fun executeRestore(reason: String) {
        writeMutex.withLock {
            if (platform.isLiveWallpaperActiveOnLock()) return@withLock
            val st = store.current()
            val needsRestore = st.appliedKind == LockAppliedKind.ARTWORK || st.pendingRecovery
            if (!needsRestore) return@withLock

            if (!st.hasRestoreImage) {
                // Never call WallpaperManager.clear(FLAG_LOCK); relinquish safely instead.
                store.update {
                    it.copy(
                        ownedWallpaperId = 0,
                        appliedKind = LockAppliedKind.NONE,
                        lastArtKey = null,
                        pendingRecovery = false,
                    )
                }
                return@withLock
            }

            val currentId = platform.currentLockWallpaperId()
            if (st.ownedWallpaperId == 0 || currentId != st.ownedWallpaperId) {
                relinquishOwnership()
                return@withLock
            }

            val prepared =
                withContext(NonCancellable) {
                    runCatching { platform.prepareRestore(st) }.getOrNull()
                }
            if (prepared == null) {
                platform.onWriteFailed(isRestore = true)
                return@withLock
            }

            try {
                withContext(NonCancellable) {
                    val restoredId = runCatching { platform.writeLockWallpaper(prepared) }.getOrDefault(0)
                    if (restoredId > 0) {
                        store.update { latest ->
                            latest.copy(
                                ownedWallpaperId = 0,
                                baselineWallpaperId = restoredId,
                                appliedKind = LockAppliedKind.RESTORE,
                                lastArtKey = null,
                                pendingRecovery = false,
                                externallyReplaced = false,
                            )
                        }
                    } else {
                        platform.onWriteFailed(isRestore = true)
                    }
                }
            } finally {
                prepared.release()
            }
        }
        // Keep reason parameter live for future diagnostics without unused warnings.
        if (reason.isEmpty()) return
    }

    private fun relinquishOwnership() {
        store.update { current ->
            current.copy(
                enabled = false,
                ownedWallpaperId = 0,
                baselineWallpaperId = 0,
                appliedKind = LockAppliedKind.NONE,
                lastArtKey = null,
                pendingRecovery = false,
                externallyReplaced = true,
            )
        }
    }

    private fun buildArtKey(
        url: String,
        st: LockWallpaperState,
    ): String =
        buildString {
            append(url)
            append('|').append(st.fillAutoSubject)
            append('|').append(st.fillFocus.x)
            append('|').append(st.fillFocus.y)
        }

    companion object {
        const val DEFAULT_SETTLE_MS = 1200L
        const val DEFAULT_TASK_REMOVED_TIMEOUT_MS = 2500L
    }
}
