@file:Suppress("ForbiddenImport", "MagicNumber", "TooManyFunctions")

package com.clibeats.playback.lockscreen

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import com.clibeats.playback.PlayerAdapter
import com.clibeats.util.ARTWORK_FULL_PX
import com.clibeats.util.artworkUrlFor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Application-scoped singleton coordinating Android's [WallpaperManager], Coil artwork loading,
 * portrait composition, private restore-image storage, and playback/lifecycle hooks.
 */
@Singleton
class LockWallpaperController
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val store: LockWallpaperStore,
        private val playerAdapter: PlayerAdapter,
        private val artworkIntelligence: ArtworkIntelligence,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var observeJob: Job? = null

        private val stateStoreAdapter =
            object : LockWallpaperStateStore {
                override val state: StateFlow<LockWallpaperState> = store.state

                override fun current(): LockWallpaperState = store.current()

                override fun update(transform: (LockWallpaperState) -> LockWallpaperState): LockWallpaperState {
                    return store.update(transform)
                }
            }

        private val platform =
            object : LockWallpaperPlatform {
                override fun currentLockWallpaperId(): Int =
                    runCatching {
                        WallpaperManager.getInstance(context).getWallpaperId(WallpaperManager.FLAG_LOCK)
                    }.getOrDefault(0)

                override fun isLiveWallpaperActiveOnLock(): Boolean {
                    return LockWallpaperCapabilities.isOurLiveWallpaperActiveOnLock(context)
                }

                override suspend fun prepareArtwork(
                    artworkUrl: String,
                    state: LockWallpaperState,
                ): PreparedLockWallpaper? =
                    withContext(Dispatchers.IO) {
                        val request =
                            ImageRequest.Builder(context)
                                .data(artworkUrlFor(artworkUrl, ARTWORK_FULL_PX))
                                .size(ARTWORK_FULL_PX)
                                .allowHardware(false)
                                .build()
                        val drawable = context.imageLoader.execute(request).drawable ?: return@withContext null
                        val source = drawable.toBitmap()
                        val (targetW, targetH) = displayPortraitSize()
                        val hint =
                            if (state.fillAutoSubject) {
                                artworkIntelligence.analyze(artworkUrl, source)
                            } else {
                                LockSubjectHint()
                            }
                        val rendered =
                            LockArtworkRenderer.renderArtwork(
                                source = source,
                                targetWidth = targetW,
                                targetHeight = targetH,
                                autoSubject = state.fillAutoSubject,
                                manualFocus = state.fillFocus,
                                subjectHint = hint,
                            )
                        BitmapPayload(rendered.bitmap)
                    }

                override suspend fun prepareRestore(state: LockWallpaperState): PreparedLockWallpaper? =
                    withContext(Dispatchers.IO) {
                        val source = store.decodeRestoreBitmap() ?: return@withContext null
                        try {
                            val (targetW, targetH) = displayPortraitSize()
                            val rendered =
                                LockArtworkRenderer.renderRestore(
                                    source = source,
                                    targetWidth = targetW,
                                    targetHeight = targetH,
                                    focus = state.restoreFocus,
                                )
                            BitmapPayload(rendered)
                        } finally {
                            source.recycle()
                        }
                    }

                override suspend fun writeLockWallpaper(prepared: PreparedLockWallpaper): Int =
                    withContext(Dispatchers.IO) {
                        val payload = prepared as? BitmapPayload ?: return@withContext 0
                        val bmp = payload.bitmap
                        val manager = WallpaperManager.getInstance(context)
                        val cropHint = Rect(0, 0, bmp.width, bmp.height)
                        runCatching {
                            manager.setBitmap(bmp, cropHint, false, WallpaperManager.FLAG_LOCK)
                        }.getOrDefault(0)
                    }

                override fun onWriteFailed(isRestore: Boolean) {
                    val message =
                        if (isRestore) {
                            "Could not restore lock screen wallpaper"
                        } else {
                            "Could not set lock screen wallpaper"
                        }
                    scope.launch {
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                }
            }

        private val engine = LockWallpaperEngine(stateStoreAdapter, platform, Dispatchers.IO)

        val state: StateFlow<LockWallpaperState> = store.state

        /** Starts observing playback state and reconciles any pending recovery from prior process death. */
        fun start() {
            engine.start()
            if (observeJob?.isActive == true) return
            observeJob =
                scope.launch {
                    launch {
                        playerAdapter.lockPlaybackSnapshot.collect { engine.onPlaybackChanged(it) }
                    }
                    launch {
                        playerAdapter.deliberatePlayEvents.collect { engine.onDeliberatePlay() }
                    }
                    launch(Dispatchers.IO) {
                        engine.reconcileOwnershipAndRecovery()
                    }
                }
        }

        fun onAppReopened() {
            start()
            engine.onAppReopened()
        }

        suspend fun onTaskRemoved(
            stillPlaying: Boolean,
            timeoutMs: Long = LockWallpaperEngine.DEFAULT_TASK_REMOVED_TIMEOUT_MS,
        ) {
            engine.onTaskRemoved(stillPlaying = stillPlaying, timeoutMs = timeoutMs)
        }

        fun onServiceDestroyed(stillPlaying: Boolean) {
            if (!stillPlaying) {
                scope.launch(Dispatchers.IO) {
                    engine.reconcileOwnershipAndRecovery()
                }
            }
        }

        fun inspectCapabilities(): LockWallpaperCapability = LockWallpaperCapabilities.inspect(context)

        suspend fun saveRestoreImage(uri: Uri): Result<LockWallpaperState> {
            val result = store.saveRestoreImage(uri)
            if (result.isSuccess) {
                engine.onRestoreImageSaved(restoreLegacyIfIdle = true)
            }
            return result
        }

        suspend fun forgetRestoreImage(): LockWallpaperState {
            engine.restoreBeforeForgetting()
            return store.forgetRestoreImage()
        }

        suspend fun setEnabled(enabled: Boolean): Boolean {
            start()
            return engine.setEnabled(enabled)
        }

        fun setRestoreFocus(focus: LockFocusPoint) {
            store.update { it.copy(restoreFocus = focus.clamped(), restoreRevision = it.restoreRevision + 1L) }
        }

        fun setFillAutoSubject(auto: Boolean) {
            store.update { it.copy(fillAutoSubject = auto) }
            engine.notifyConfigChanged()
        }

        fun setFillFocus(focus: LockFocusPoint) {
            store.update { it.copy(fillFocus = focus.clamped()) }
            engine.notifyConfigChanged()
        }

        fun decodeRestorePreview(maxSidePx: Int = 720): Bitmap? = store.decodeRestoreBitmap(maxSidePx)

        /** Real portrait dimensions of the device display (never hardcoded to one phone). */
        fun displayPortraitSize(): Pair<Int, Int> {
            val wm = context.getSystemService(WindowManager::class.java)
            val rawW: Int
            val rawH: Int
            if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.maximumWindowMetrics.bounds
                rawW = bounds.width()
                rawH = bounds.height()
            } else {
                val metrics: DisplayMetrics = context.resources.displayMetrics
                rawW = metrics.widthPixels
                rawH = metrics.heightPixels
            }
            if (rawW <= 0 || rawH <= 0) return DEFAULT_WIDTH_PX to DEFAULT_HEIGHT_PX
            return minOf(rawW, rawH) to maxOf(rawW, rawH)
        }

        private class BitmapPayload(val bitmap: Bitmap) : PreparedLockWallpaper {
            override fun release() {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }

        private companion object {
            const val DEFAULT_WIDTH_PX = 1080
            const val DEFAULT_HEIGHT_PX = 2400
        }
    }
