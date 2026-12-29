@file:Suppress("MagicNumber", "LargeClass")

package com.clibeats.playback.lockscreen

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LockWallpaperEngineTest {
    @Test
    fun `same track resume restores after pause grace and reapplies on resume`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95)
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            // Play track A
            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1201L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg")
            assertThat(store.current().appliedKind).isEqualTo(LockAppliedKind.ARTWORK)
            assertThat(store.current().ownedWallpaperId).isEqualTo(96)

            // Pause longer than 8s grace -> restores and clears lastArtKey
            engine.onPlaybackChanged(paused("t1", "https://art/a.jpg"))
            advanceTimeBy(7_900L)
            assertThat(platform.writes).hasSize(1)
            advanceTimeBy(200L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg", "RESTORE").inOrder()
            assertThat(store.current().appliedKind).isEqualTo(LockAppliedKind.RESTORE)
            assertThat(store.current().lastArtKey).isNull()
            assertThat(store.current().ownedWallpaperId).isEqualTo(0)
            assertThat(store.current().baselineWallpaperId).isEqualTo(97)

            // Resume the SAME track A -> must reapply artwork
            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1201L)
            advanceUntilIdle()
            assertThat(platform.writes)
                .containsExactly("ART:https://art/a.jpg", "RESTORE", "ART:https://art/a.jpg")
                .inOrder()
            assertThat(store.current().appliedKind).isEqualTo(LockAppliedKind.ARTWORK)
        }

    @Test
    fun `quick pause and resume within grace period avoids redundant writes`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95)
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(platform.writes).hasSize(1)

            engine.onPlaybackChanged(paused("t1", "https://art/a.jpg"))
            advanceTimeBy(3000L)
            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(5000L)
            advanceUntilIdle()

            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg")
        }

    @Test
    fun `transient buffering and transient audio focus loss do not restore`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95)
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg")

            // Transient audio focus loss lasts beyond normal pause grace -> must keep artwork
            engine.onPlaybackChanged(
                LockPlaybackSnapshot(
                    trackId = "t1",
                    artworkUrl = "https://art/a.jpg",
                    isPlaying = false,
                    bufferingToPlay = false,
                    transientInterruption = true,
                    isEndedOrStopped = false,
                    hasActiveTrack = true,
                ),
            )
            advanceTimeBy(20_000L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg")

            // Buffering to play next track -> keeps playing semantics
            engine.onPlaybackChanged(
                LockPlaybackSnapshot(
                    trackId = "t2",
                    artworkUrl = "https://art/b.jpg",
                    isPlaying = false,
                    bufferingToPlay = true,
                    transientInterruption = false,
                    isEndedOrStopped = false,
                    hasActiveTrack = true,
                ),
            )
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg", "ART:https://art/b.jpg").inOrder()
        }

    @Test
    fun `explicit stop and queue end restore immediately without waiting for pause grace`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95)
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()

            // Queue ended -> immediate restore (no 8s wait)
            engine.onPlaybackChanged(
                LockPlaybackSnapshot(
                    trackId = "t1",
                    artworkUrl = "https://art/a.jpg",
                    isPlaying = false,
                    isEndedOrStopped = true,
                    hasActiveTrack = true,
                ),
            )
            advanceTimeBy(100L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg", "RESTORE").inOrder()
        }

    @Test
    fun `ownership relinquishes when user manually changes lock wallpaper before artwork or restore`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95)
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(store.current().ownedWallpaperId).isEqualTo(96)

            // User picks their own wallpaper externally in Android Settings (ID jumps to 200)
            platform.currentId = 200

            // Stop playback -> must NOT overwrite user's wallpaper 200
            engine.onPlaybackChanged(LockPlaybackSnapshot(isEndedOrStopped = true, hasActiveTrack = false))
            advanceUntilIdle()

            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg")
            assertThat(platform.currentId).isEqualTo(200)
            assertThat(store.current().enabled).isFalse()
            assertThat(store.current().externallyReplaced).isTrue()
            assertThat(store.current().ownedWallpaperId).isEqualTo(0)
        }

    @Test
    fun `rapid skips cancel stale image loads and apply only the final settled track`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95, prepareDelayMs = 500L)
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/1.jpg"))
            advanceTimeBy(1300L) // enters prepare for t1 (500ms)
            // Skip mid-load to t2, then rapidly to t3
            engine.onPlaybackChanged(playing("t2", "https://art/2.jpg"))
            advanceTimeBy(400L)
            engine.onPlaybackChanged(playing("t3", "https://art/3.jpg"))
            advanceTimeBy(2000L)
            advanceUntilIdle()

            assertThat(platform.cancelledLoads).contains("https://art/1.jpg")
            assertThat(platform.writes).containsExactly("ART:https://art/3.jpg")
        }

    @Test
    fun `blocking artwork write reconciles immediately when stop arrives mid-write`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val writeGate = CompletableDeferred<Unit>()
            val writeStarted = CompletableDeferred<Unit>()
            val platform =
                FakePlatform(
                    currentId = 95,
                    onWriteHook = { label ->
                        if (label.startsWith("ART:")) {
                            writeStarted.complete(Unit)
                            writeGate.await()
                        }
                    },
                )
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1250L)
            writeStarted.await()

            // Stop arrives while setBitmap binder IPC is blocked
            engine.onPlaybackChanged(LockPlaybackSnapshot(isEndedOrStopped = true, hasActiveTrack = false))
            advanceTimeBy(50L)

            // Unblock the in-flight artwork write -> engine must reconcile and restore right away
            writeGate.complete(Unit)
            advanceUntilIdle()

            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg", "RESTORE").inOrder()
            assertThat(store.current().appliedKind).isEqualTo(LockAppliedKind.RESTORE)
            assertThat(store.current().pendingRecovery).isFalse()
        }

    @Test
    fun `missing artwork url or failed image decode falls back to restore image`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95, failUrls = setOf("https://art/broken.jpg"))
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg")

            // Next song has null artwork -> restores immediately
            engine.onPlaybackChanged(playing("t2", null))
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg", "RESTORE").inOrder()

            // Play valid song again
            engine.onPlaybackChanged(playing("t3", "https://art/c.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(platform.writes)
                .containsExactly("ART:https://art/a.jpg", "RESTORE", "ART:https://art/c.jpg")
                .inOrder()

            // Next song fails to load -> falls back to restore
            engine.onPlaybackChanged(playing("t4", "https://art/broken.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(platform.writes)
                .containsExactly("ART:https://art/a.jpg", "RESTORE", "ART:https://art/c.jpg", "RESTORE")
                .inOrder()
        }

    @Test
    fun `recents close while playing restores once and suppresses until deliberate play or reopen`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95)
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg")

            // Swiped away from Recents while audio continues playing
            engine.onTaskRemoved(stillPlaying = true)
            advanceTimeBy(5000L)
            advanceUntilIdle()

            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg", "RESTORE").inOrder()
            assertThat(engine.isSuppressed.value).isTrue()

            // Auto-advancing to next track while suppressed must NOT reapply artwork
            engine.onPlaybackChanged(playing("t2", "https://art/b.jpg"))
            advanceTimeBy(3000L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg", "RESTORE").inOrder()

            // Deliberate play lifts suppression and applies current track
            engine.onDeliberatePlay()
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(engine.isSuppressed.value).isFalse()
            assertThat(platform.writes)
                .containsExactly("ART:https://art/a.jpg", "RESTORE", "ART:https://art/b.jpg")
                .inOrder()
        }

    @Test
    fun `startup recovery restores pending artwork after process death and skips if externally replaced`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            // Case 1: process died while artwork (ID 101) was still on lock screen
            val store1 =
                FakeStore(
                    initialReadyState(baselineId = 101).copy(
                        ownedWallpaperId = 101,
                        appliedKind = LockAppliedKind.ARTWORK,
                        lastArtKey = "https://art/a.jpg",
                        pendingRecovery = true,
                    ),
                )
            val platform1 = FakePlatform(currentId = 101)
            val engine1 = LockWallpaperEngine(store1, platform1, dispatcher)
            engine1.reconcileOwnershipAndRecovery()
            assertThat(platform1.writes).containsExactly("RESTORE")
            assertThat(store1.current().pendingRecovery).isFalse()
            assertThat(store1.current().lastArtKey).isNull()

            // Case 2: user replaced wallpaper manually (ID 300) while process was dead -> relinquish, no overwrite
            val store2 =
                FakeStore(
                    initialReadyState(baselineId = 101).copy(
                        ownedWallpaperId = 101,
                        appliedKind = LockAppliedKind.ARTWORK,
                        pendingRecovery = true,
                    ),
                )
            val platform2 = FakePlatform(currentId = 300)
            val engine2 = LockWallpaperEngine(store2, platform2, dispatcher)
            engine2.reconcileOwnershipAndRecovery()
            assertThat(platform2.writes).isEmpty()
            assertThat(platform2.currentId).isEqualTo(300)
            assertThat(store2.current().externallyReplaced).isTrue()
            assertThat(store2.current().enabled).isFalse()
        }

    @Test
    fun `disabling feature restores immediately and live wallpaper stays mutually exclusive`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95)
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg")

            // Disable -> restores immediately
            engine.setEnabled(false)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg", "RESTORE").inOrder()

            // Live wallpaper active on Lock -> enabling static is refused and no static writes occur
            platform.liveOnLock = true
            val enabled = engine.setEnabled(true)
            assertThat(enabled).isFalse()
            engine.onPlaybackChanged(playing("t2", "https://art/b.jpg"))
            advanceTimeBy(2000L)
            advanceUntilIdle()
            assertThat(platform.writes).containsExactly("ART:https://art/a.jpg", "RESTORE").inOrder()
        }

    @Test
    fun `app reopen lifts recents suppression`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val store = FakeStore(initialReadyState(baselineId = 95))
            val platform = FakePlatform(currentId = 95)
            val engine = LockWallpaperEngine(store, platform, dispatcher, settleDelayMs = 1200L)
            engine.start()

            engine.onPlaybackChanged(playing("t1", "https://art/a.jpg"))
            advanceTimeBy(1300L)
            advanceUntilIdle()

            engine.onTaskRemoved(stillPlaying = true)
            advanceUntilIdle()
            assertThat(engine.isSuppressed.value).isTrue()

            val reopenJob = launch { engine.onAppReopened() }
            reopenJob.join()
            advanceTimeBy(1300L)
            advanceUntilIdle()

            assertThat(engine.isSuppressed.value).isFalse()
            assertThat(platform.writes)
                .containsExactly("ART:https://art/a.jpg", "RESTORE", "ART:https://art/a.jpg")
                .inOrder()
        }

    private fun initialReadyState(baselineId: Int) =
        LockWallpaperState(
            enabled = true,
            hasRestoreImage = true,
            baselineWallpaperId = baselineId,
        )

    private fun playing(
        id: String,
        url: String?,
    ) = LockPlaybackSnapshot(
        trackId = id,
        artworkUrl = url,
        isPlaying = true,
        bufferingToPlay = false,
        transientInterruption = false,
        isEndedOrStopped = false,
        hasActiveTrack = true,
    )

    private fun paused(
        id: String,
        url: String?,
    ) = LockPlaybackSnapshot(
        trackId = id,
        artworkUrl = url,
        isPlaying = false,
        bufferingToPlay = false,
        transientInterruption = false,
        isEndedOrStopped = false,
        hasActiveTrack = true,
    )

    private class FakeStore(initial: LockWallpaperState) : LockWallpaperStateStore {
        private val _state = MutableStateFlow(initial)
        override val state: StateFlow<LockWallpaperState> = _state.asStateFlow()

        override fun current(): LockWallpaperState = _state.value

        override fun update(transform: (LockWallpaperState) -> LockWallpaperState): LockWallpaperState {
            val next = transform(_state.value)
            _state.value = next
            return next
        }
    }

    private class FakePayload(val label: String) : PreparedLockWallpaper {
        var released = false

        override fun release() {
            released = true
        }
    }

    private class FakePlatform(
        var currentId: Int = 95,
        var liveOnLock: Boolean = false,
        private val prepareDelayMs: Long = 0L,
        private val failUrls: Set<String> = emptySet(),
        private val onWriteHook: (suspend (String) -> Unit)? = null,
    ) : LockWallpaperPlatform {
        val writes = mutableListOf<String>()
        val cancelledLoads = mutableListOf<String>()

        override fun currentLockWallpaperId(): Int = currentId

        override fun isLiveWallpaperActiveOnLock(): Boolean = liveOnLock

        override suspend fun prepareArtwork(
            artworkUrl: String,
            state: LockWallpaperState,
        ): PreparedLockWallpaper? {
            if (artworkUrl in failUrls) return null
            if (prepareDelayMs > 0L) {
                try {
                    delay(prepareDelayMs)
                } catch (e: CancellationException) {
                    cancelledLoads.add(artworkUrl)
                    throw e
                }
            }
            return FakePayload("ART:$artworkUrl")
        }

        override suspend fun prepareRestore(state: LockWallpaperState): PreparedLockWallpaper = FakePayload("RESTORE")

        override suspend fun writeLockWallpaper(prepared: PreparedLockWallpaper): Int {
            val label = (prepared as FakePayload).label
            onWriteHook?.invoke(label)
            writes.add(label)
            currentId += 1
            return currentId
        }
    }
}
