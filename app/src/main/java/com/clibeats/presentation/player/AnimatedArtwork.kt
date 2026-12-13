package com.clibeats.presentation.player

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whether this phone can play animated covers (Android 9+ decodes GIF / animated WebP natively). */
internal val canPlayAnimatedArtwork: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

/**
 * A song's animated cover (GIF or animated WebP), drawn over its still cover. It plays only while [playing]
 * and stays on its first frame when the phone's animations are turned off. Nothing is drawn until the file
 * has decoded, so the still cover shows through meanwhile (and if the file can't be read).
 */
@Suppress("FunctionNaming", "ktlint:standard:function-naming")
@Composable
internal fun AnimatedArtwork(
    uri: String,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
    val context = LocalContext.current
    var drawable by remember(uri) { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(uri) {
        drawable =
            withContext(Dispatchers.IO) {
                runCatching {
                    ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, Uri.parse(uri)))
                }.getOrNull()
            }
    }
    val motionAllowed =
        remember {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }
    val image = drawable ?: return
    DisposableEffect(image, playing, motionAllowed) {
        val animated = image as? AnimatedImageDrawable
        if (animated != null) {
            if (playing && motionAllowed) animated.start() else animated.stop()
        }
        onDispose { animated?.stop() }
    }
    AndroidView(
        factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
        update = { it.setImageDrawable(image) },
        modifier = modifier,
    )
}
