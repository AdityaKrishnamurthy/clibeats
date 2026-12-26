package com.clibeats.data.update

import android.app.DownloadManager
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Removes leftover `CLIBeats-*.apk` files from Android's Downloads folder and DownloadManager.
 *
 * Keeps at most one active update APK while downloading/waiting to install, and leaves zero
 * update APKs behind once the update has been installed.
 */
internal class UpdateApkCleaner(
    private val context: Context,
    private val downloadManager: DownloadManager?,
) {
    /**
     * Purges leftover CLIBeats update APKs from DownloadManager and the Downloads folder.
     *
     * When [removeAll] is false (app launch / post-update), only APKs whose version is already
     * installed (<= [installedVersion]) and non-active DownloadManager entries are removed.
     * When [removeAll] is true (before starting a fresh download), all previous CLIBeats update
     * APKs owned by the app are removed so duplicates never accumulate.
     */
    fun purge(
        installedVersion: String,
        removeAll: Boolean = false,
    ) {
        purgeDownloadManagerEntries(installedVersion, removeAll)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            purgeMediaStoreDownloads(installedVersion, removeAll)
        } else {
            purgeLegacyExternalDownloads(installedVersion, removeAll)
        }
    }

    private fun purgeDownloadManagerEntries(
        installedVersion: String,
        removeAll: Boolean,
    ) {
        val manager = downloadManager ?: return
        runCatching {
            val idsToRemove = mutableListOf<Long>()
            manager.query(DownloadManager.Query())?.use { cursor ->
                val idCol = cursor.getColumnIndex(DownloadManager.COLUMN_ID)
                val statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val titleCol = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val localUriCol = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                if (idCol < 0 || statusCol < 0) return@use
                while (cursor.moveToNext()) {
                    val status = cursor.getInt(statusCol)
                    if (!removeAll && isActiveDownload(status)) continue
                    val title = if (titleCol >= 0) cursor.getString(titleCol) else null
                    val localUri = if (localUriCol >= 0) cursor.getString(localUriCol) else null
                    if (shouldRemoveDownloadRow(title, localUri, installedVersion, removeAll)) {
                        idsToRemove += cursor.getLong(idCol)
                    }
                }
            }
            idsToRemove.forEach { id -> runCatching { manager.remove(id) } }
        }
    }

    private fun shouldRemoveDownloadRow(
        title: String?,
        localUri: String?,
        installedVersion: String,
        removeAll: Boolean,
    ): Boolean {
        val fileName = localUri?.let { runCatching { Uri.parse(it).lastPathSegment }.getOrNull() }
        val version =
            fileName?.let(::versionFromApkName)
                ?: title?.let(::versionFromDownloadTitle)
                ?: return false
        return removeAll || UpdateRules.isLeftoverDownload(version, installedVersion)
    }

    private fun isActiveDownload(status: Int): Boolean =
        status == DownloadManager.STATUS_PENDING ||
            status == DownloadManager.STATUS_RUNNING ||
            status == DownloadManager.STATUS_PAUSED

    private fun purgeMediaStoreDownloads(
        installedVersion: String,
        removeAll: Boolean,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = context.contentResolver ?: return
        runCatching {
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val projection =
                arrayOf(
                    MediaStore.Downloads._ID,
                    MediaStore.Downloads.DISPLAY_NAME,
                )
            val selection = "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
            val selectionArgs = arrayOf(MEDIASTORE_APK_PATTERN)
            val urisToDelete = mutableListOf<Uri>()
            resolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
                if (idCol < 0 || nameCol < 0) return@use
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol) ?: continue
                    if (shouldPurgeApkFile(name, installedVersion, removeAll)) {
                        urisToDelete += ContentUris.withAppendedId(collection, cursor.getLong(idCol))
                    }
                }
            }
            urisToDelete.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
        }
    }

    private fun purgeLegacyExternalDownloads(
        installedVersion: String,
        removeAll: Boolean,
    ) {
        runCatching {
            val dir: File = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return
            dir.listFiles()?.forEach { file ->
                if (file.isFile && shouldPurgeApkFile(file.name, installedVersion, removeAll)) {
                    file.delete()
                }
            }
        }
    }

    internal companion object {
        const val MEDIASTORE_APK_PATTERN = "CLIBeats%.apk"
        private val APK_NAME_REGEX =
            Regex("""^clibeats[-_]v?(\d+(?:\.\d+)*)(?:[._\-\s(].*)?\.apk$""", RegexOption.IGNORE_CASE)
        private val DOWNLOAD_TITLE_REGEX =
            Regex("""^clibeats\s+v?(\d+(?:\.\d+)*)(?:\b.*)?$""", RegexOption.IGNORE_CASE)

        fun versionFromApkName(fileName: String): String? {
            val match = APK_NAME_REGEX.matchEntire(fileName.trim())
            return match?.groupValues?.getOrNull(1)
        }

        fun versionFromDownloadTitle(title: String): String? {
            val match = DOWNLOAD_TITLE_REGEX.matchEntire(title.trim())
            return match?.groupValues?.getOrNull(1)
        }

        fun shouldPurgeApkFile(
            fileName: String,
            installedVersion: String,
            removeAll: Boolean = false,
        ): Boolean {
            val version = versionFromApkName(fileName) ?: return false
            return removeAll || UpdateRules.isLeftoverDownload(version, installedVersion)
        }
    }
}
