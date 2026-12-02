@file:Suppress("ForbiddenImport")

package com.clibeats.data.cache

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager
import com.clibeats.data.scan.localArtworkDir
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Everything CLIBeats takes on the phone, split the way Settings → Storage & cache shows it. [total] is the
 * number Android shows in App info → Storage (the app plus all its data and cache).
 */
data class AppStorage(
    /** Same as Android's App info total. */
    val total: Long,
    // ── can be cleared ──
    val songCache: Long,
    val coverCache: Long,
    /** Covers taken from local music files (rebuilt by the next scan). */
    val localCovers: Long,
    val lyrics: Long,
    /** Leftovers of exports, shares and update checks. */
    val tempFiles: Long,
    // ── kept ──
    val downloads: Long,
    /** Library database (playlists, likes, history), settings, backups, playlist covers, imported fonts. */
    val library: Long,
    /** The installed app, its compiled code, and files Android keeps for it. */
    val appAndSystem: Long,
) {
    val clearable: Long get() = songCache + coverCache + localCovers + lyrics + tempFiles
}

/** Measures [AppStorage]. Folder sizes are walked on disk; the total comes from Android itself. */
@Singleton
class AppStorageInspector
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        /** [lyricsBytes] is what saved lyrics take inside the database (counted there, not twice). */
        suspend fun measure(lyricsBytes: Long): AppStorage =
            withContext(Dispatchers.IO) {
                val cacheDir = context.cacheDir
                val songCache = sizeOf(File(cacheDir, SONG_CACHE_DIR))
                val coverCache = sizeOf(File(cacheDir, COVER_CACHE_DIR))
                val tempFiles = cacheChildren().sumOf(::sizeOf) + sizeOf(context.externalCacheDir)
                // Android's own compiled-code cache: counted with the app, cleared only by Android.
                val codeCache = sizeOf(context.codeCacheDir)
                val localCovers = sizeOf(localArtworkDir(context))
                val downloads =
                    sizeOf(File(context.filesDir, DOWNLOADS_DIR)) + sizeOf(File(context.filesDir, DOWNLOAD_COVERS_DIR))
                val dataDir = context.filesDir.parentFile
                val measuredData =
                    sizeOf(dataDir) + sizeOf(context.getExternalFilesDir(null)) + sizeOf(context.externalCacheDir)
                val libraryAndLyrics =
                    measuredData - songCache - coverCache - tempFiles - localCovers - downloads - codeCache
                val lyrics = lyricsBytes.coerceIn(0L, libraryAndLyrics.coerceAtLeast(0L))
                val library = (libraryAndLyrics - lyrics).coerceAtLeast(0L)
                val stats = androidStats()
                // What Android counts that we can't see (its own copies, files outside our folders).
                val unseen = stats?.let { (it.second - measuredData).coerceAtLeast(0L) } ?: 0L
                val appAndSystem = (stats?.first ?: 0L) + unseen + codeCache
                AppStorage(
                    total =
                        stats?.let { it.first + maxOf(it.second, measuredData) }
                            ?: (measuredData + appAndSystem),
                    songCache = songCache,
                    coverCache = coverCache,
                    localCovers = localCovers,
                    lyrics = lyrics,
                    tempFiles = tempFiles,
                    downloads = downloads,
                    library = library,
                    appAndSystem = appAndSystem,
                )
            }

        /** Deletes temporary leftovers (never the song or cover caches, which have their own Clear). */
        suspend fun clearTempFiles() =
            withContext(Dispatchers.IO) {
                cacheChildren().forEach { it.deleteRecursively() }
                context.externalCacheDir?.listFiles()?.forEach { it.deleteRecursively() }
            }

        /** Deletes the covers taken from local files; the next scan reads them from the files again. */
        suspend fun clearLocalCovers() =
            withContext(Dispatchers.IO) {
                localArtworkDir(context).deleteRecursively()
                Unit
            }

        private fun cacheChildren(): List<File> =
            context.cacheDir.listFiles()?.filterNot { it.name == SONG_CACHE_DIR || it.name == COVER_CACHE_DIR }
                .orEmpty()

        /** (app bytes, data bytes incl. cache) as Android reports them; null if it won't say. */
        private fun androidStats(): Pair<Long, Long>? =
            runCatching {
                val manager = context.getSystemService(StorageStatsManager::class.java)
                val stats =
                    manager.queryStatsForPackage(
                        StorageManager.UUID_DEFAULT,
                        context.packageName,
                        Process.myUserHandle(),
                    )
                stats.appBytes to stats.dataBytes
            }.getOrNull()

        private companion object {
            const val SONG_CACHE_DIR = "song_cache"
            const val COVER_CACHE_DIR = "image_cache"
            const val DOWNLOADS_DIR = "downloads"
            const val DOWNLOAD_COVERS_DIR = "download_covers"
        }
    }

/** Bytes in [file], counting everything inside a folder; 0 for null or missing. */
@Suppress("ReturnCount")
internal fun sizeOf(file: File?): Long {
    if (file == null || !file.exists()) return 0L
    if (file.isFile) return file.length()
    return file.walkTopDown().onFail { _, _ -> }.filter { it.isFile }.sumOf { it.length() }
}
