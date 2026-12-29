@file:Suppress("MagicNumber")

package com.clibeats.presentation.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whether this phone can play animated covers (Android 9+ decodes GIF / animated WebP natively). */
internal val canPlayAnimatedArtwork: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

/**
 * Shares a single decoded [Drawable] / [AnimatedImageDrawable] across multiple [View] surfaces
 * (e.g. sharp foreground cover + blurred full-screen background) so both paint the exact same frame
 * on every vsync with zero drift and half the decoding work.
 */
internal class SyncedAnimatedDrawable(
    val drawable: Drawable,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val attached = linkedSetOf<View>()
    private val callback =
        object : Drawable.Callback {
            override fun invalidateDrawable(who: Drawable) {
                attached.forEach { it.invalidate() }
            }

            override fun scheduleDrawable(
                who: Drawable,
                what: Runnable,
                `when`: Long,
            ) {
                mainHandler.postAtTime(what, `when`)
            }

            override fun unscheduleDrawable(
                who: Drawable,
                what: Runnable,
            ) {
                mainHandler.removeCallbacks(what)
            }
        }

    init {
        drawable.callback = callback
    }

    fun attach(view: View) {
        attached.add(view)
        view.invalidate()
    }

    fun detach(view: View) {
        attached.remove(view)
    }

    fun setRunning(running: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val animated = drawable as? AnimatedImageDrawable ?: return
        if (running) animated.start() else animated.stop()
    }
}

/** Decodes [uri] once and keeps its animation clock running while [playing], resumed, and motion is allowed. */
@Composable
internal fun rememberSyncedAnimatedDrawable(
    uri: String?,
    playing: Boolean,
): SyncedAnimatedDrawable? {
    if (uri == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
    val context = LocalContext.current
    var holder by remember(uri) { mutableStateOf<SyncedAnimatedDrawable?>(null) }
    LaunchedEffect(uri) {
        holder =
            withContext(Dispatchers.IO) {
                runCatching {
                    ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri)))
                }.getOrNull()?.let(::SyncedAnimatedDrawable)
            }
    }
    val motionAllowed =
        remember {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> resumed = true
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> resumed = false
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val current = holder
    DisposableEffect(current, playing, motionAllowed, resumed) {
        current?.setRunning(playing && motionAllowed && resumed)
        onDispose { current?.setRunning(false) }
    }
    return current
}

/**
 * Renders [holder] center-cropped, with optional GPU [RenderEffect] blur (Android 12+) and edge-safe [scale].
 */
@Suppress("FunctionNaming", "ktlint:standard:function-naming")
@Composable
internal fun SyncedAnimatedArtworkView(
    holder: SyncedAnimatedDrawable,
    modifier: Modifier = Modifier,
    blurRadius: Dp = 0.dp,
    scale: Float = 1f,
) {
    val blurPx = with(LocalDensity.current) { blurRadius.toPx() }
    AndroidView(
        factory = { context -> SyncedDrawableView(context) },
        update = { view ->
            view.bind(holder)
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
        onRelease = { view -> view.unbind() },
        modifier = modifier,
    )
}

/** Standalone animated cover composable for single-surface callers. */
@Suppress("FunctionNaming", "ktlint:standard:function-naming")
@Composable
internal fun AnimatedArtwork(
    uri: String,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val holder = rememberSyncedAnimatedDrawable(uri, playing) ?: return
    SyncedAnimatedArtworkView(holder = holder, modifier = modifier)
}

private class SyncedDrawableView(
    context: Context,
) : View(context) {
    private var holder: SyncedAnimatedDrawable? = null

    fun bind(next: SyncedAnimatedDrawable) {
        if (holder === next) return
        holder?.detach(this)
        holder = next
        if (isAttachedToWindow) next.attach(this)
        invalidate()
    }

    fun unbind() {
        holder?.detach(this)
        holder = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        holder?.attach(this)
    }

    override fun onDetachedFromWindow() {
        holder?.detach(this)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val drawable = holder?.drawable ?: return
        val iw = drawable.intrinsicWidth
        val ih = drawable.intrinsicHeight
        val drawableReady = iw > 0 && ih > 0
        val viewReady = width > 0 && height > 0
        if (!drawableReady || !viewReady) return
        val fillScale = maxOf(width.toFloat() / iw, height.toFloat() / ih)
        val dx = (width - iw * fillScale) * 0.5f
        val dy = (height - ih * fillScale) * 0.5f
        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(fillScale, fillScale)
        drawable.setBounds(0, 0, iw, ih)
        drawable.draw(canvas)
        canvas.restore()
    }
}
