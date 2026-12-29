@file:Suppress("ReturnCount")

package com.clibeats.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import coil.ImageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.clibeats.R
import com.clibeats.playback.lockscreen.ArtworkIntelligence
import com.clibeats.playback.lockscreen.LockArtworkRenderer
import com.clibeats.util.ARTWORK_FULL_PX
import com.clibeats.util.ARTWORK_THUMB_PX
import com.clibeats.util.artworkUrlFor
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Artwork for the native Android media notification card and MediaSession consumers, through the
 * app's Coil image cache.
 *
 * On Android 13+ (API 33+), SystemUI crops notification artwork into a wide landscape (~2:1) card.
 * This loader delivers the original cover immediately with zero delay, then asynchronously runs the
 * shared [ArtworkIntelligence] analysis once per unique cover (cancelling obsolete jobs on rapid
 * skips) and swaps in a cleanly framed landscape composition via [onBetterArtwork].
 */
@OptIn(UnstableApi::class)
class ArtworkBitmapLoader(
    private val context: Context,
    private val imageLoader: ImageLoader,
    private val artworkIntelligence: ArtworkIntelligence? = null,
    /** Upgraded cover (higher resolution or smart-framed) landed after an initial bitmap was returned. */
    private val onBetterArtwork: (source: String, tag: String) -> Unit,
) : BitmapLoader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val logo: Bitmap by lazy {
        ContextCompat.getDrawable(context, R.mipmap.ic_launcher)!!.toBitmap(LOGO_PX, LOGO_PX)
    }

    override fun supportsMimeType(mimeType: String): Boolean = true

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        BitmapFactory.decodeByteArray(data, 0, data.size)?.let { Futures.immediateFuture(it) }
            ?: Futures.immediateFuture(logo)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = load(uri.toString())

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
        val source = metadata.extras?.getString(ARTWORK_SOURCE_KEY) ?: metadata.artworkUri?.toString()
        metadata.artworkData?.let { return loadEmbedded(source, it) }
        return source?.let(::load)
    }

    @Volatile private var lastSource: String? = null

    @Volatile private var lastResult: ListenableFuture<Bitmap>? = null

    @Volatile private var framingJob: Job? = null

    private fun loadEmbedded(
        source: String?,
        data: ByteArray,
    ): ListenableFuture<Bitmap> {
        val key = source ?: "embedded:${data.size}:${data.contentHashCode()}"
        synchronized(this) {
            val cached = lastResult
            if (key == lastSource && cached != null && !cached.isCancelled) return cached
            framingJob?.cancel()
            framingJob = null
            val result = SettableFuture.create<Bitmap>()
            lastSource = key
            lastResult = result
            scope.launch(Dispatchers.Default) {
                val decoded = BitmapFactory.decodeByteArray(data, 0, data.size)
                if (decoded != null) {
                    deliverOrFrame(key, decoded, result)
                } else {
                    result.set(logo)
                }
            }
            return result
        }
    }

    private fun load(source: String): ListenableFuture<Bitmap> {
        synchronized(this) {
            val cached = lastResult
            if (source == lastSource && cached != null && !cached.isCancelled) return cached
            framingJob?.cancel()
            framingJob = null
            val fresh = loadFresh(source)
            lastSource = source
            lastResult = fresh
            return fresh
        }
    }

    private fun loadFresh(source: String): ListenableFuture<Bitmap> {
        val result = SettableFuture.create<Bitmap>()
        scope.launch {
            val full = artworkUrlFor(source, ARTWORK_FULL_PX) ?: source
            val smaller =
                listOfNotNull(artworkUrlFor(source, MEDIUM_PX), artworkUrlFor(source, ARTWORK_THUMB_PX))
                    .distinct()
                    .filter { it != full }

            val cachedFull = fetch(full, cacheOnly = true)
            if (cachedFull != null) {
                deliverOrFrame(source, cachedFull, result)
                return@launch
            }
            val cachedSmaller = smaller.firstNotNullOfOrNull { fetch(it, cacheOnly = true) }
            if (cachedSmaller != null) {
                val sharp = withTimeoutOrNull(HIRES_WAIT_MS) { fetch(full, cacheOnly = false) }
                val immediate = sharp ?: cachedSmaller
                deliverOrFrame(source, immediate, result)
                if (sharp == null) {
                    val late = fetch(full, cacheOnly = false)
                    if (late != null) {
                        upgradeWithHighRes(source, late)
                    }
                }
                return@launch
            }
            val downloaded =
                withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                    fetch(full, cacheOnly = false) ?: smaller.firstNotNullOfOrNull { fetch(it, cacheOnly = false) }
                }
            if (downloaded != null) {
                deliverOrFrame(source, downloaded, result)
            } else {
                result.set(logo)
                synchronized(this@ArtworkBitmapLoader) {
                    if (lastSource == source) lastResult = null
                }
            }
        }
        return result
    }

    private suspend fun deliverOrFrame(
        source: String,
        original: Bitmap,
        result: SettableFuture<Bitmap>,
    ) {
        val intel = artworkIntelligence
        if (intel == null || !shouldFrameForLandscapeCard()) {
            result.set(original)
            return
        }
        // Fast path: if this cover was already analyzed (e.g. by lock-screen or earlier play), frame immediately.
        val cachedHint = intel.cached(source)
        if (cachedHint != null) {
            val framed =
                withContext(Dispatchers.Default) {
                    runCatching { LockArtworkRenderer.renderNotificationArtwork(original, cachedHint).bitmap }
                        .getOrNull()
                }
            result.set(framed ?: original)
            return
        }
        // Zero-delay path: show the normal artwork immediately and frame asynchronously off-thread.
        result.set(original)
        scheduleAsyncFraming(source, original, intel)
    }

    private suspend fun upgradeWithHighRes(
        source: String,
        highRes: Bitmap,
    ) {
        val intel = artworkIntelligence
        if (intel == null || !shouldFrameForLandscapeCard()) {
            synchronized(this) {
                if (lastSource == source) lastResult = Futures.immediateFuture(highRes)
            }
            onBetterArtwork(source, TAG_SHARP)
            return
        }
        val framed =
            runCatching {
                val hint = intel.analyze(source, highRes)
                withContext(Dispatchers.Default) {
                    LockArtworkRenderer.renderNotificationArtwork(highRes, hint).bitmap
                }
            }.getOrNull() ?: highRes
        synchronized(this) {
            if (lastSource != source) return
            lastResult = Futures.immediateFuture(framed)
        }
        onBetterArtwork(source, TAG_FRAMED)
    }

    private fun scheduleAsyncFraming(
        source: String,
        original: Bitmap,
        intel: ArtworkIntelligence,
    ) {
        framingJob?.cancel()
        framingJob =
            scope.launch(Dispatchers.Default) {
                val framed =
                    runCatching {
                        val hint = intel.analyze(source, original)
                        LockArtworkRenderer.renderNotificationArtwork(original, hint).bitmap
                    }.getOrNull() ?: return@launch
                val stillCurrent =
                    synchronized(this@ArtworkBitmapLoader) {
                        if (lastSource != source) {
                            false
                        } else {
                            lastResult = Futures.immediateFuture(framed)
                            true
                        }
                    }
                if (stillCurrent) {
                    onBetterArtwork(source, TAG_FRAMED)
                } else if (!framed.isRecycled) {
                    framed.recycle()
                }
            }
    }

    private fun shouldFrameForLandscapeCard(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** Loads [url] through Coil as a software bitmap (notifications can't use hardware bitmaps). */
    private suspend fun fetch(
        url: String,
        cacheOnly: Boolean,
    ): Bitmap? {
        val request =
            ImageRequest
                .Builder(context)
                .data(url)
                .size(NOTIFICATION_PX)
                .allowHardware(false)
                .apply { if (cacheOnly) networkCachePolicy(CachePolicy.DISABLED) }
                .build()
        val result = runCatching { imageLoader.execute(request) }.getOrNull() as? SuccessResult ?: return null
        return (result.drawable as? BitmapDrawable)?.bitmap
    }

    companion object {
        /** MediaMetadata extra holding the track's original artwork URL (sizes are derived from it). */
        const val ARTWORK_SOURCE_KEY = "com.clibeats.ARTWORK_SOURCE"
        const val TAG_SHARP = "hq"
        const val TAG_FRAMED = "framed"
        private const val MEDIUM_PX = 480
        private const val NOTIFICATION_PX = 720
        private const val LOGO_PX = 256
        private const val DOWNLOAD_TIMEOUT_MS = 8_000L
        private const val HIRES_WAIT_MS = 4_000L
    }
}
