@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.player

import android.provider.Settings
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/** A muted loop, with the still cover visible while the video is loading or unavailable. */
@Suppress("FunctionNaming", "ktlint:standard:function-naming")
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun OnlineAnimatedArtwork(
    url: String,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val motionAllowed =
        remember {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }
    if (!motionAllowed || !lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) return

    var ready by remember(url) { mutableStateOf(false) }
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
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    ready = true
                }

                override fun onPlayerError(error: PlaybackException) {
                    ready = false
                }
            }
        player.addListener(listener)
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        onDispose { player.release() }
    }
    LaunchedEffect(player, playing) { player.playWhenReady = playing }
    AndroidView(
        factory = { TextureView(it).apply { isOpaque = false } },
        update = { player.setVideoTextureView(it) },
        modifier = modifier.alpha(if (ready) 1f else 0f),
    )
}

private const val MAX_ARTWORK_VIDEO_SIZE = 720
