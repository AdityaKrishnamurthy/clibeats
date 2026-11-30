@file:Suppress("ForbiddenImport")

package com.clibeats.data.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import coil.intercept.Interceptor
import coil.request.ImageResult
import com.clibeats.domain.model.Track
import com.clibeats.util.ARTWORK_FULL_PX
import com.clibeats.util.ARTWORK_THUMB_PX
import com.clibeats.util.artworkBaseKey
import com.clibeats.util.artworkUrlFor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Covers of downloaded songs, kept with the downloads (not in the cover-art cache), so clearing that cache or it
 * filling up never leaves a downloaded song without its picture offline. Songs sharing a cover (an album) share
 * one file. Every image request for such a cover is answered from here ([interceptor]).
 */
@Singleton
class DownloadCovers
    @Inject
    constructor(
        @ApplicationContext context: Context,
        private val okHttpClient: OkHttpClient,
    ) {
        private val dir: File by lazy { File(context.filesDir, "download_covers").apply { mkdirs() } }

        /** Names of the covers on disk, read once. */
        private val saved: MutableSet<String> by lazy {
            ConcurrentHashMap.newKeySet<String>().apply {
                dir.listFiles()?.filter { it.isFile && !it.name.endsWith(TEMP) }?.forEach { add(it.name) }
            }
        }

        private fun nameFor(url: String): String? {
            val key = artworkBaseKey(url) ?: return null
            val digest = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
            return digest.joinToString("") { "%02x".format(it) }
        }

        /** The kept cover for [url] (any size of it), if there is one. */
        fun fileFor(url: String): File? {
            val name = nameFor(url) ?: return null
            return if (name in saved) File(dir, name) else null
        }

        /** Keeps [track]'s cover with its download (fetched once; nothing happens when it's already kept). */
        @Suppress("ReturnCount")
        suspend fun keep(track: Track) {
            val url = track.artworkUrl?.takeIf { it.startsWith("http") } ?: return
            val name = nameFor(url) ?: return
            if (name in saved) return
            withContext(Dispatchers.IO) {
                val candidates =
                    listOfNotNull(artworkUrlFor(url, ARTWORK_FULL_PX), artworkUrlFor(url, ARTWORK_THUMB_PX), url)
                        .distinct()
                for (candidate in candidates) {
                    if (fetchTo(candidate, name)) {
                        saved.add(name)
                        break
                    }
                }
            }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun fetchTo(
            url: String,
            name: String,
        ): Boolean =
            runCatching {
                val temp = File(dir, name + TEMP)
                val rawBytes =
                    okHttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                        val body = response.body
                        if (!response.isSuccessful || body == null) return@runCatching false
                        body.bytes()
                    }
                if (rawBytes.isEmpty()) return@runCatching false
                val bytesToStore = transcodeToBaselineJpeg(rawBytes) ?: rawBytes
                temp.writeBytes(bytesToStore)
                temp.length() > 0 && temp.renameTo(File(dir, name))
            }.getOrDefault(false)

        /** Removes covers no downloaded song uses any more ([stillDownloaded]: what's left). */
        suspend fun keepOnly(stillDownloaded: List<Track>) =
            withContext(Dispatchers.IO) {
                val used = stillDownloaded.mapNotNull { it.artworkUrl?.let(::nameFor) }.toSet()
                saved.toList().filter { it !in used }.forEach { name ->
                    File(dir, name).delete()
                    saved.remove(name)
                }
            }

        /** Total size of the kept covers. */
        fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

        /** Answers image requests for a kept cover from its file (works offline, survives cache clears). */
        val interceptor: Interceptor =
            object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    val data = chain.request.data as? String
                    val file = data?.takeIf { it.startsWith("http") && saved.isNotEmpty() }?.let(::fileFor)
                    return if (file != null) {
                        chain.proceed(chain.request.newBuilder().data(file).build())
                    } else {
                        chain.proceed(chain.request)
                    }
                }
            }

        companion object {
            private const val TEMP = ".tmp"
            private const val COVER_TARGET_PX = 600
            private const val COVER_JPEG_QUALITY = 90
            private const val COVER_JPEG_QUALITY_STEP = 10

            /**
             * Decodes any Android-supported image ([rawBytes], including WebP, PNG, or progressive
             * JPEG), center-crops to a square up to 600x600 composited onto opaque black, and
             * encodes as baseline JPEG so external players (`MediaStore`, Harmonoid) read `covr`
             * reliably. Returns `null` if decoding fails or Bitmap runtime is unavailable.
             */
            @Suppress("TooGenericExceptionCaught", "ReturnCount")
            fun transcodeToBaselineJpeg(
                rawBytes: ByteArray,
                maxBytes: Int = Int.MAX_VALUE,
            ): ByteArray? {
                if (rawBytes.isEmpty()) return null
                return runCatching {
                    val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
                    encodeSquareJpeg(decoded, maxBytes)
                }.getOrNull()
            }

            private fun encodeSquareJpeg(
                decoded: Bitmap,
                maxBytes: Int,
            ): ByteArray? {
                val side = minOf(decoded.width, decoded.height)
                if (side <= 0) {
                    decoded.recycle()
                    return null
                }
                val cropped =
                    Bitmap.createBitmap(
                        decoded,
                        (decoded.width - side) / 2,
                        (decoded.height - side) / 2,
                        side,
                        side,
                    )
                val targetSize = minOf(side, COVER_TARGET_PX)
                val scaled = Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true)
                val opaque = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
                Canvas(opaque).apply {
                    drawColor(Color.BLACK)
                    drawBitmap(scaled, 0f, 0f, null)
                }
                val out = ByteArrayOutputStream()
                var quality = COVER_JPEG_QUALITY
                var ok: Boolean
                do {
                    out.reset()
                    ok = opaque.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    quality -= COVER_JPEG_QUALITY_STEP
                } while (ok && out.size() > maxBytes && quality > 0)
                opaque.recycle()
                if (scaled !== cropped) scaled.recycle()
                if (cropped !== decoded) cropped.recycle()
                decoded.recycle()
                return out.toByteArray().takeIf { ok && it.isNotEmpty() }
            }
        }
    }
