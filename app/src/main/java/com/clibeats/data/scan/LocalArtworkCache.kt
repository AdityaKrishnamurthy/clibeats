package com.clibeats.data.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Keeps covers extracted from local files across app runs, without including them in Android Auto Backup.
 * Covers are stored at most [MAX_COVER_SIDE] pixels wide (JPEG): embedded pictures are often several MB each,
 * far more than a phone screen shows.
 */
internal class LocalArtworkCache(private val context: Context) {
    private fun directory(): File = localArtworkDir(context)

    fun hasUsableArtwork(url: String?): Boolean = url == null || cachedFile(url)?.isFile == true

    private fun cachedFile(url: String?): File? =
        url?.let(Uri::parse)?.takeIf { it.scheme == "file" }?.path?.let(::File)
            ?.takeIf { it.parentFile == directory() }

    fun delete(url: String?) {
        runCatching { cachedFile(url)?.delete() }
    }

    fun save(
        id: String,
        bytes: ByteArray,
    ): String? =
        runCatching {
            // Identical covers reuse the same file. An edit gets a new URL for the image cache.
            val songKey = UUID.nameUUIDFromBytes(id.toByteArray())
            val coverKey = UUID.nameUUIDFromBytes(bytes)
            val file = File(directory(), "$songKey-$coverKey.img")
            if (!file.isFile) {
                file.parentFile?.mkdirs()
                try {
                    file.writeBytes(shrinkCover(bytes))
                } catch (e: IOException) {
                    file.delete()
                    throw e
                }
            }
            Uri.fromFile(file).toString()
        }.getOrNull()

    /** Deletes cover files no song points to any more (left behind by edited or removed songs). */
    fun deleteUnused(usedUrls: Collection<String?>) {
        val used = usedUrls.mapNotNullTo(HashSet()) { url -> cachedFile(url)?.name }
        directory().listFiles()?.forEach { file -> if (file.name !in used) file.delete() }
    }

    /**
     * Shrinks covers saved full size by older versions, in place (same file, same URL). Covers already small
     * enough are left alone, so after the first time this only looks at file sizes.
     */
    fun shrinkSaved() {
        directory().listFiles()?.forEach { file ->
            if (file.length() <= SMALL_ENOUGH_BYTES) return@forEach
            runCatching {
                val smaller = shrinkCover(file.readBytes())
                if (smaller.size < file.length()) {
                    val temp = File(file.parentFile, file.name + ".tmp")
                    temp.writeBytes(smaller)
                    if (!temp.renameTo(file)) {
                        file.delete()
                        temp.renameTo(file)
                    }
                }
            }
        }
    }
}

/** Where covers of local songs are kept. */
internal fun localArtworkDir(context: Context): File = File(context.noBackupFilesDir, ARTWORK_DIR)

/**
 * [bytes] (an image) as a JPEG at most [MAX_COVER_SIDE] px on its longer side. Small images, and anything that
 * can't be decoded, are returned unchanged.
 */
@Suppress("ReturnCount")
internal fun shrinkCover(bytes: ByteArray): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    if (longest <= 0 || (longest <= MAX_COVER_SIDE && bytes.size <= SMALL_ENOUGH_BYTES)) return bytes
    var sample = 1
    while (longest / (sample * 2) >= MAX_COVER_SIDE) sample *= 2
    val decoded =
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return bytes
    val scale = MAX_COVER_SIDE.toFloat() / maxOf(decoded.width, decoded.height)
    val sized =
        if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            decoded
        }
    val out = ByteArrayOutputStream()
    sized.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
    if (sized !== decoded) sized.recycle()
    decoded.recycle()
    val result = out.toByteArray()
    return if (result.isNotEmpty() && result.size < bytes.size) result else bytes
}

internal const val ARTWORK_DIR = "local_artwork"
private const val MAX_COVER_SIDE = 1000
private const val JPEG_QUALITY = 88
private const val SMALL_ENOUGH_BYTES = 300L * 1024
