@file:Suppress("ForbiddenImport", "MagicNumber", "ReturnCount")

package com.clibeats.presentation.lockscreen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil.imageLoader
import coil.request.ImageRequest
import com.clibeats.data.artwork.OnlineMotionArtwork
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.data.scan.AnimatedArtworkIndex
import com.clibeats.domain.model.Track
import com.clibeats.domain.repository.PlaybackRepository
import com.clibeats.playback.lockscreen.ArtworkIntelligence
import com.clibeats.playback.lockscreen.FullBleedFramePlan
import com.clibeats.playback.lockscreen.LockArtworkRenderer
import com.clibeats.playback.lockscreen.LockFocusPoint
import com.clibeats.playback.lockscreen.LockFramingGeometry
import com.clibeats.playback.lockscreen.LockSubjectHint
import com.clibeats.playback.lockscreen.LockWallpaperState
import com.clibeats.playback.lockscreen.LockWallpaperStore
import com.clibeats.util.ARTWORK_FULL_PX
import com.clibeats.util.artworkUrlFor
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.roundToInt

@AndroidEntryPoint
class ArtworkWallpaper : WallpaperService() {
    @Inject lateinit var playback: PlaybackRepository

    @Inject lateinit var preferences: AppPreferences

    @Inject lateinit var motion: OnlineMotionArtwork

    @Inject lateinit var local: AnimatedArtworkIndex

    @Inject lateinit var lockStore: LockWallpaperStore

    @Inject lateinit var artworkIntelligence: ArtworkIntelligence

    override fun onCreateEngine(): Engine = CoverEngine()

    private data class CoverRequest(
        val track: Track?,
        val playing: Boolean,
        val animate: Boolean,
        val localAnimatedUri: String?,
        val fillAutoSubject: Boolean,
        val fillFocus: LockFocusPoint,
        val hasRestoreImage: Boolean,
        val restoreRevision: Long,
        val restoreFocus: LockFocusPoint,
        val pauseGraceSeconds: Int,
    )

    @Suppress("TooManyFunctions", "LargeClass") // Wallpaper lifecycle and Drawable.Callback share the same surface.
    private inner class CoverEngine : Engine(), Drawable.Callback {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val handler = Handler(Looper.getMainLooper())
        private var observation: Job? = null
        private var video: ExoPlayer? = null
        private var animatedDrawable: Drawable? = null
        private var stillBitmap: Bitmap? = null
        private var stillPlan: FullBleedFramePlan? = null
        private var showingRestore: Boolean = false
        private var restoreFocus: LockFocusPoint = LockFocusPoint.CENTER
        private var ready = false
        private var surfaceW = 1080
        private var surfaceH = 2400
        private var renderer: HardwareRenderer? = null

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            ready = true
            if (width > 0 && height > 0) {
                surfaceW = width
                surfaceH = height
            }
            observe(isVisible)
        }

        override fun onVisibilityChanged(visible: Boolean) = observe(visible)

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            ready = false
            observe(false)
        }

        override fun onDestroy() {
            observe(false)
            scope.cancel()
            super.onDestroy()
        }

        private fun observe(visible: Boolean) {
            observation?.cancel()
            clearResources()
            if (!visible || !ready) return
            observation =
                scope.launch {
                    combine(
                        playback.playbackState,
                        preferences.lockMotion,
                        local.covers,
                        lockStore.state,
                    ) { state, motionEnabled, files, lockState ->
                        buildRequest(state, motionEnabled, files, lockState)
                    }.distinctUntilChanged().collectLatest { request ->
                        clearResources()
                        show(request)
                    }
                }
        }

        private fun buildRequest(
            state: com.clibeats.domain.model.PlaybackState,
            motionEnabled: Boolean,
            files: Map<String, String>,
            lockState: LockWallpaperState,
        ): CoverRequest {
            val track = state.currentTrack
            val activePlaying = state.isPlaying || state.bufferingToPlay
            return CoverRequest(
                track = track,
                playing = activePlaying,
                animate = motionEnabled && state.isPlaying,
                localAnimatedUri = files[track?.id],
                fillAutoSubject = lockState.fillAutoSubject,
                fillFocus = lockState.fillFocus,
                hasRestoreImage = lockState.hasRestoreImage,
                restoreRevision = lockState.restoreRevision,
                restoreFocus = lockState.restoreFocus,
                pauseGraceSeconds = lockState.pauseGraceSeconds,
            )
        }

        private fun clearResources() {
            handler.removeCallbacksAndMessages(null)
            animatedDrawable?.callback = null
            (animatedDrawable as? android.graphics.drawable.Animatable)?.stop()
            animatedDrawable = null
            stillBitmap?.let { if (!it.isRecycled) it.recycle() }
            stillBitmap = null
            stillPlan = null
            showingRestore = false
            releaseRenderer()
            video?.release()
            video = null
        }

        private suspend fun show(request: CoverRequest) {
            val track = request.track
            val showArt = request.playing && track != null && !track.artworkUrl.isNullOrBlank()
            if (!showArt) {
                if (track != null && !request.playing && !isPreview) {
                    delay(request.pauseGraceSeconds.coerceAtLeast(1) * 1000L)
                }
                showRestoreOrBackdrop(request)
                return
            }

            val loaded = loadStillBitmap(track!!.artworkUrl)
            if (loaded == null) {
                showRestoreOrBackdrop(request)
                return
            }
            val hint =
                if (request.fillAutoSubject) {
                    artworkIntelligence.analyze(track.artworkUrl, loaded)
                } else {
                    LockSubjectHint()
                }
            stillBitmap = loaded
            stillPlan =
                LockFramingGeometry.planLockScreenFrame(
                    sourceWidth = loaded.width,
                    sourceHeight = loaded.height,
                    targetWidth = surfaceW,
                    targetHeight = surfaceH,
                    autoSubject = request.fillAutoSubject,
                    manualFocus = request.fillFocus,
                    subjectHint = hint,
                )
            showingRestore = false
            drawCurrent()
            startMotionIfEnabled(request, track)
        }

        private suspend fun startMotionIfEnabled(
            request: CoverRequest,
            track: Track,
        ) {
            if (!request.animate || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            if (request.localAnimatedUri != null) {
                val animated =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val source = ImageDecoder.createSource(contentResolver, Uri.parse(request.localAnimatedUri))
                            ImageDecoder.decodeDrawable(source)
                        }.getOrNull()
                    }
                if (animated is AnimatedImageDrawable) {
                    animatedDrawable = animated
                    animated.callback = this
                    animated.start()
                    drawCurrent()
                }
            } else if (track.providerId == "youtube_music") {
                motion.find(track)?.let(::playVideo)
            }
        }

        private suspend fun showRestoreOrBackdrop(request: CoverRequest) {
            val restoreBmp =
                if (request.hasRestoreImage) {
                    withContext(Dispatchers.IO) { lockStore.decodeRestoreBitmap() }
                } else {
                    null
                }
            if (restoreBmp != null) {
                stillBitmap = restoreBmp
                restoreFocus = request.restoreFocus
                showingRestore = true
                stillPlan = null
            } else if (isPreview && request.track?.artworkUrl != null) {
                val previewBmp = loadStillBitmap(request.track.artworkUrl)
                if (previewBmp != null) {
                    stillBitmap = previewBmp
                    stillPlan =
                        LockFramingGeometry.planLockScreenFrame(
                            sourceWidth = previewBmp.width,
                            sourceHeight = previewBmp.height,
                            targetWidth = surfaceW,
                            targetHeight = surfaceH,
                            autoSubject = request.fillAutoSubject,
                            manualFocus = request.fillFocus,
                        )
                    showingRestore = false
                }
            }
            drawCurrent()
        }

        private suspend fun loadStillBitmap(artworkUrl: String?): Bitmap? {
            val resolved = artworkUrlFor(artworkUrl, ARTWORK_FULL_PX) ?: return null
            val request =
                ImageRequest.Builder(this@ArtworkWallpaper)
                    .data(resolved)
                    .size(ARTWORK_FULL_PX)
                    .allowHardware(false)
                    .build()
            val drawable = imageLoader.execute(request).drawable ?: return null
            return withContext(Dispatchers.Default) {
                drawable.toBitmap().copy(Bitmap.Config.ARGB_8888, false)
            }
        }

        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        private fun playVideo(url: String) {
            releaseRenderer()
            val player = ExoPlayer.Builder(this@ArtworkWallpaper).build()
            video = player
            player.volume = 0f
            player.trackSelectionParameters =
                player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setMaxVideoSize(720, 720).build()
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            player.addListener(
                object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        handler.post {
                            if (video === player) {
                                player.release()
                                video = null
                                drawCurrent()
                            }
                        }
                    }
                },
            )
            player.setVideoSurface(surfaceHolder.surface)
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare()
            player.play()
        }

        override fun invalidateDrawable(who: Drawable) {
            if (who === animatedDrawable) drawCurrent()
        }

        override fun scheduleDrawable(
            who: Drawable,
            what: Runnable,
            time: Long,
        ) {
            handler.postAtTime(what, time)
        }

        override fun unscheduleDrawable(
            who: Drawable,
            what: Runnable,
        ) {
            handler.removeCallbacks(what)
        }

        private fun drawCurrent() {
            if (!ready || !surfaceHolder.surface.isValid || video != null) return
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                drawLegacy()
                return
            }
            val frame = surfaceHolder.surfaceFrame
            val node = RenderNode("Album art")
            node.setPosition(0, 0, frame.width(), frame.height())
            paint(node.beginRecording())
            node.endRecording()
            val active =
                renderer ?: HardwareRenderer().also {
                    it.setSurface(surfaceHolder.surface)
                    renderer = it
                }
            active.setContentRoot(node)
            active.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        }

        private fun releaseRenderer() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                renderer?.destroy()
                renderer = null
            }
        }

        private fun drawLegacy() {
            val canvas = surfaceHolder.lockCanvas() ?: return
            try {
                paint(canvas)
            } finally {
                surfaceHolder.unlockCanvasAndPost(canvas)
            }
        }

        private fun paint(canvas: Canvas) {
            val anim = animatedDrawable
            if (anim != null && !showingRestore) {
                paintFullBleedDrawable(canvas, anim, stillPlan?.focusUsed ?: LockFocusPoint.CENTER)
                return
            }
            val bmp = stillBitmap
            if (bmp == null || bmp.isRecycled) {
                canvas.drawColor(IDLE_BACKDROP_COLOR)
                return
            }
            if (showingRestore) {
                val crop =
                    LockFramingGeometry.computeRestoreCrop(
                        sourceWidth = bmp.width,
                        sourceHeight = bmp.height,
                        targetWidth = canvas.width,
                        targetHeight = canvas.height,
                        focus = restoreFocus,
                    )
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(
                    bmp,
                    Rect(
                        crop.left.roundToInt().coerceIn(0, bmp.width - 1),
                        crop.top.roundToInt().coerceIn(0, bmp.height - 1),
                        crop.right.roundToInt().coerceIn(1, bmp.width),
                        crop.bottom.roundToInt().coerceIn(1, bmp.height),
                    ),
                    RectF(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat()),
                    paint,
                )
                return
            }
            val plan =
                stillPlan ?: LockFramingGeometry.planLockScreenFrame(
                    sourceWidth = bmp.width,
                    sourceHeight = bmp.height,
                    targetWidth = canvas.width,
                    targetHeight = canvas.height,
                )
            LockArtworkRenderer.paintCover(canvas, bmp, plan)
        }

        private fun paintFullBleedDrawable(
            canvas: Canvas,
            drawable: Drawable,
            focus: LockFocusPoint,
        ) {
            canvas.drawColor(Color.BLACK)
            val width = drawable.intrinsicWidth.coerceAtLeast(1)
            val height = drawable.intrinsicHeight.coerceAtLeast(1)
            val scale = max(canvas.width.toFloat() / width, canvas.height.toFloat() / height)
            val scaledW = width * scale
            val scaledH = height * scale
            val dx = ((canvas.width / 2f) - focus.x * scaledW).coerceIn(canvas.width - scaledW, 0f)
            val dy = ((canvas.height / 2f) - focus.y * scaledH).coerceIn(canvas.height - scaledH, 0f)
            canvas.save()
            canvas.translate(dx, dy)
            canvas.scale(scale, scale)
            drawable.setBounds(0, 0, width, height)
            drawable.draw(canvas)
            canvas.restore()
        }
    }

    private companion object {
        const val IDLE_BACKDROP_COLOR = 0xff101518.toInt()
    }
}
