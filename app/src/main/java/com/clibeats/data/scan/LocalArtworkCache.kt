package com.clibeats.data.scan

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.UUID

/** Keeps extracted covers across app runs without including them in Android Auto Backup. */
internal class LocalArtworkCache(private val context: Context) {
    private fun directory(): File = File(context.noBackupFilesDir, ARTWORK_DIR)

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
                    file.writeBytes(bytes)
                } catch (e: IOException) {
                    file.delete()
                    throw e
                }
            }
            Uri.fromFile(file).toString()
        }.getOrNull()
}

internal const val ARTWORK_DIR = "local_artwork"
