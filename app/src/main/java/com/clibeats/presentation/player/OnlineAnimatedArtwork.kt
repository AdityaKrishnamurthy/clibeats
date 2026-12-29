@file:Suppress("ForbiddenImport", "MagicNumber")

package com.clibeats.presentation.player

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer

/**
 * A muted looping motion cover, with the still cover visible while the video is loading or unavailable.
 *
 * Supports optional GPU [blurRadius] (Android 12+) for direct background playback, and an optional
 * [onFrameMirrored] callback that mirrors downscaled frames via two pre-allocated ping-pong bitmaps
 * so a blurred background stays 100% frame-synced using a single ExoPlayer and zero per-frame allocations.
 */
@Suppress("FunctionNaming", "ktlint:standard:function-naming", "LongMethod", "LongParameterList")
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun OnlineAnimatedArtwork(
    url: String,
    playing: Boolean,
    modifier: Modifier = Modifier,
    blurRadius: Dp = 0.dp,
    scale: Float = 1f,
    mirrorFrames: Boolean = false,
    onFrameMirrored: ((Bitmap?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val motionAllowed =
        remember {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }
    val onMirror by rememberUpdatedState(onFrameMirrored)
    val shouldMirror by rememberUpdatedState(mirrorFrames && onFrameMirrored != null)
    val blurPx = with(LocalDensity.current) { blurRadius.toPx() }

    if (!motionAllowed || !lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) {
        DisposableEffect(url) {
            onMirror?.invoke(null)
            onDispose {}
        }
        return
    }

    var ready by remember(url) { mutableStateOf(false) }
    var videoWidth by remember(url) { mutableStateOf(1) }
    var videoHeight by remember(url) { mutableStateOf(1) }
    val pingPong =
        remember(url) {
            arrayOf(
                Bitmap.createBitmap(MIRROR_SIZE_PX, MIRROR_SIZE_PX, Bitmap.Config.ARGB_8888),
                Bitmap.createBitmap(MIRROR_SIZE_PX, MIRROR_SIZE_PX, Bitmap.Config.ARGB_8888),
            )
        }
    val player =
        remember(url, context) {
            ExoPlayer.Builder(context).build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 0f
                trackSelectionParameters =
                    trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .setMaxVideoSize(MAX_ARTWORK_VIDEO_SIZE, MAX_ARTWORK_VIDEO_SIZE)
                        .build()
            }
        }
    // Media3's setVideoTextureView replaces the frame listener. Keep ownership of the
    // texture and only give the decoder its Surface, including after a pager reattach.
    val output = remember(player) { ArtworkSurface(player) }
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    ready = true
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        videoWidth = videoSize.width
                        videoHeight = videoSize.height
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    ready = false
                    onMirror?.invoke(null)
                }
            }
        player.addListener(listener)
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        onDispose {
            onMirror?.invoke(null)
            output.close()
            player.release()
        }
    }
    LaunchedEffect(player, playing) { player.playWhenReady = playing }
    LaunchedEffect(shouldMirror) { if (!shouldMirror) onMirror?.invoke(null) }

    key(player) {
        AndroidView(
            factory = { ctx ->
                var lastMirrorMs = 0L
                var bufferIndex = 0
                TextureView(ctx).apply {
                    isOpaque = false
                    surfaceTextureListener =
                        object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int,
                            ) {
                                output.attach(surface)
                                applyCenterCrop(this@apply, width, height, videoWidth, videoHeight)
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int,
                            ) {
                                applyCenterCrop(this@apply, width, height, videoWidth, videoHeight)
                            }

                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                output.detach()
                                return true
                            }

                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                                val now = SystemClock.uptimeMillis()
                                if (shouldMirror && now - lastMirrorMs >= MIRROR_INTERVAL_MS) {
                                    lastMirrorMs = now
                                    val target = pingPong[bufferIndex]
                                    if (!target.isRecycled) {
                                        bufferIndex = 1 - bufferIndex
                                        runCatching { getBitmap(target) }.getOrNull()?.let { onMirror?.invoke(it) }
                                    }
                                }
                            }
                        }
                }
            },
            update = { view ->
                applyCenterCrop(view, view.width, view.height, videoWidth, videoHeight)
                view.scaleX = scale
                view.scaleY = scale
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    view.setRenderEffect(
                        if (blurPx > 0f) {
                            RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                        } else {
                            null
                        },
                    )
                }
            },
            modifier = modifier.alpha(if (ready) 1f else 0f),
        )
    }
}

private class ArtworkSurface(private val player: ExoPlayer) {
    private var current: Surface? = null
    private var closed = false

    fun attach(texture: SurfaceTexture) {
        if (closed) return
        detach()
        current = Surface(texture)
        player.setVideoSurface(current)
    }

    fun detach() {
        val surface = current ?: return
        player.clearVideoSurface(surface)
        surface.release()
        current = null
    }

    fun close() {
        closed = true
        detach()
    }
}

private fun applyCenterCrop(
    view: TextureView,
    viewWidth: Int,
    viewHeight: Int,
    videoWidth: Int,
    videoHeight: Int,
) {
    if (viewWidth <= 0 || viewHeight <= 0) return
    if (videoWidth <= 0 || videoHeight <= 0) return
    val viewAspect = viewWidth.toFloat() / viewHeight
    val videoAspect = videoWidth.toFloat() / videoHeight
    val scaleX: Float
    val scaleY: Float
    if (videoAspect > viewAspect) {
        scaleX = videoAspect / viewAspect
        scaleY = 1f
    } else {
        scaleX = 1f
        scaleY = viewAspect / videoAspect
    }
    val matrix = Matrix()
    matrix.setScale(scaleX, scaleY, viewWidth * 0.5f, viewHeight * 0.5f)
    view.setTransform(matrix)
}

private const val MAX_ARTWORK_VIDEO_SIZE = 720
private const val MIRROR_SIZE_PX = 160
private const val MIRROR_INTERVAL_MS = 66L
