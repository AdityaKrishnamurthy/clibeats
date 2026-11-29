// ForbiddenImport: data-layer self-imports are legitimate
@file:Suppress(
    "ForbiddenImport",
    "TooGenericExceptionCaught",
    "ReturnCount",
    "LongParameterList",
    "TooManyFunctions",
    "LargeClass",
)
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.clibeats.data.download

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import coil.ImageLoader
import com.clibeats.data.cache.MediaCaches
import com.clibeats.data.local.dao.SongDao
import com.clibeats.data.lyrics.LrcFormatter
import com.clibeats.data.lyrics.online.OnlineLyricsRepository
import com.clibeats.data.lyrics.online.OnlineLyricsResult
import com.clibeats.domain.model.Track
import com.clibeats.util.ARTWORK_FULL_PX
import com.clibeats.util.ARTWORK_THUMB_PX
import com.clibeats.util.artworkUrlFor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

data class MoveFromCacheResult(
    val movedCount: Int,
    val failedCount: Int,
    val skippedIncompleteCount: Int = 0,
    val folderLabel: String,
)

data class ExportSpec(
    val extension: String,
    val mimeType: String,
)

/**
 * Compiles track metadata (title, artist, album, cover art, and lyrics) directly into exported
 * audio files from CLIBeats' private downloads storage or Media3 streaming cache before writing to
 * a user-selected SAF directory, removing internal copies only after verifying the written bytes.
 */
@Singleton
class DownloadExporter
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val store: DownloadStore,
        private val songDao: SongDao,
        private val mediaCaches: dagger.Lazy<MediaCaches>? = null,
        private val onlineLyrics: dagger.Lazy<OnlineLyricsRepository>? = null,
        private val downloadCovers: DownloadCovers? = null,
        private val imageLoader: dagger.Lazy<ImageLoader>? = null,
        private val okHttpClient: OkHttpClient? = null,
    ) {
        suspend fun moveDownloads(
            treeUri: Uri,
            songIds: Set<String>? = null,
            onTrackRemoved: suspend (String) -> Unit,
        ): MoveFromCacheResult =
            withContext(Dispatchers.IO) {
                val items = store.exportableDownloads(songIds)
                if (items.isEmpty()) {
                    return@withContext MoveFromCacheResult(0, 0, 0, labelFor(treeUri))
                }
                val parentDocUri = parentDocumentUri(treeUri)
                val existingNames = listChildNames(parentDocUri).toMutableSet()
                var moved = 0
                var failed = 0
                for (item in items) {
                    coroutineContext.ensureActive()
                    val spec = resolveExportSpec(item.file, item.mimeType)
                    val baseName = sanitizeBaseName(item.title, item.artist)
                    val targetName = uniqueFileName(baseName, spec.extension, existingNames)
                    val ok = exportDownloadWithMetadata(item, spec, parentDocUri, targetName)
                    if (ok) {
                        existingNames.add(targetName.lowercase())
                        onTrackRemoved(item.songId)
                        moved++
                    } else {
                        failed++
                    }
                }
                MoveFromCacheResult(movedCount = moved, failedCount = failed, folderLabel = labelFor(treeUri))
            }

        private suspend fun exportDownloadWithMetadata(
            item: ExportableDownload,
            spec: ExportSpec,
            parentDocUri: Uri,
            targetName: String,
        ): Boolean {
            val track =
                Track(
                    id = item.songId,
                    title = item.title,
                    artist = item.artist,
                    album = item.album,
                    durationMs = item.durationMs,
                    artworkUrl = item.artworkUrl,
                    streamUrl = null,
                    providerId = item.providerId,
                )
            val tempFile = File(context.cacheDir, "export_dl_${System.nanoTime()}.${spec.extension}")
            return try {
                item.file.copyTo(tempFile, overwrite = true)
                // Fragmented DASH MP4s (sidx/moof/mdat) break MP4 tag offsets; remux first.
                if (spec.extension == "m4a") {
                    val remuxed = File(context.cacheDir, "remux_${System.nanoTime()}.m4a")
                    if (Mp4FastStartRemuxer.remuxToStandardM4a(tempFile, remuxed)) {
                        remuxed.copyTo(tempFile, overwrite = true)
                    }
                    remuxed.delete()
                }
                compileMetadata(tempFile, track)
                val ok = copyFileToTree(tempFile, parentDocUri, spec.mimeType, targetName)
                // Sidecar .lrc so players that prefer sidecars pick up synced lyrics too.
                if (ok) {
                    val lrcText = resolveLyricsText(track)
                    if (!lrcText.isNullOrBlank()) {
                        val lrcName = targetName.substringBeforeLast('.') + ".lrc"
                        val lrcFile = File(context.cacheDir, lrcName)
                        lrcFile.writeText(lrcText, Charsets.UTF_8)
                        copyFileToTree(lrcFile, parentDocUri, "text/plain", lrcName)
                        lrcFile.delete()
                    }
                }
                ok
            } catch (_: Exception) {
                false
            } finally {
                tempFile.delete()
            }
        }

        suspend fun moveCachedSongs(treeUri: Uri): MoveFromCacheResult =
            withContext(Dispatchers.IO) {
                val caches = mediaCaches?.get() ?: return@withContext MoveFromCacheResult(0, 0, 0, labelFor(treeUri))
                val cache = caches.songCache
                val parentDocUri = parentDocumentUri(treeUri)
                val existingNames = listChildNames(parentDocUri).toMutableSet()
                var moved = 0
                var failed = 0
                var skipped = 0
                for (key in cache.keys.toList()) {
                    coroutineContext.ensureActive()
                    when (exportCachedEntry(cache, key, parentDocUri, existingNames, moved + 1)) {
                        CacheMoveOutcome.MOVED -> moved++
                        CacheMoveOutcome.FAILED -> failed++
                        CacheMoveOutcome.SKIPPED -> skipped++
                    }
                }
                if (moved > 0) caches.refreshUsage()
                MoveFromCacheResult(
                    movedCount = moved,
                    failedCount = failed,
                    skippedIncompleteCount = skipped,
                    folderLabel = labelFor(treeUri),
                )
            }

        private suspend fun exportCachedEntry(
            cache: androidx.media3.datasource.cache.SimpleCache,
            key: String,
            parentDocUri: Uri,
            existingNames: MutableSet<String>,
            fallbackIndex: Int,
        ): CacheMoveOutcome {
            val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
            if (length <= 0L || !cache.isCached(key, 0L, length)) return CacheMoveOutcome.SKIPPED
            val tempFile = File(context.cacheDir, "export_tmp_${System.nanoTime()}")
            return try {
                val format = copyCachedKeyToTemp(cache, key, length, tempFile) ?: return CacheMoveOutcome.SKIPPED
                val songId = runCatching { Uri.parse(key).getQueryParameter("id") }.getOrNull()
                val song = songId?.let { songDao.getById(it) }
                val title = song?.title?.ifBlank { null } ?: "Cached_Track_$fallbackIndex"
                val artist = song?.artist.orEmpty()
                val track =
                    Track(
                        id = song?.id ?: songId ?: key,
                        title = title,
                        artist = artist,
                        album = song?.album.orEmpty(),
                        durationMs = song?.durationMs ?: 0L,
                        artworkUrl = song?.artworkUrl,
                        streamUrl = null,
                        providerId = song?.providerId ?: "youtube_music",
                    )
                compileMetadata(tempFile, track)
                val spec = resolveExportSpec(tempFile, format.mimeType, fallbackFormat = format)
                val targetName = uniqueFileName(sanitizeBaseName(title, artist), spec.extension, existingNames)
                if (copyFileToTree(tempFile, parentDocUri, spec.mimeType, targetName)) {
                    existingNames.add(targetName.lowercase())
                    runCatching { cache.removeResource(key) }
                    CacheMoveOutcome.MOVED
                } else {
                    CacheMoveOutcome.FAILED
                }
            } finally {
                tempFile.delete()
            }
        }

        /**
         * Embeds title, artist, album, cover art and lyrics directly into a downloaded audio file
         * so that external players (VLC, etc.) show the full metadata instead of "Unknown Artist".
         * Returns true when at least one tag was written.
         */
        suspend fun embedMetadataIntoFile(
            targetFile: File,
            track: Track,
        ): Boolean {
            if (!targetFile.isFile || targetFile.length() <= 0L) return false
            return runCatching {
                Mp4FastStartRemuxer.remuxIfFragmented(targetFile)
                val meta = buildExportMetadata(track)
                if (!meta.hasAnyTag()) return false
                AudioTagWriter.write(targetFile, meta)
            }.getOrDefault(false)
        }

        private suspend fun compileMetadata(
            targetFile: File,
            track: Track,
        ) {
            Mp4FastStartRemuxer.remuxIfFragmented(targetFile)
            val meta = buildExportMetadata(track)
            AudioTagWriter.write(targetFile, meta)
        }

        private suspend fun buildExportMetadata(track: Track): AudioExportMetadata {
            val lrcText = resolveLyricsText(track)
            val coverBytes = resolveCoverBytes(track.artworkUrl)
            val album = AudioExportMetadata.normalizeAlbum(track.album, track.title)
            val albumArtist = AudioExportMetadata.primaryAlbumArtist(track.artist)
            return AudioExportMetadata(
                title = track.title,
                artist = track.artist,
                album = album,
                albumArtist = albumArtist,
                lyrics = lrcText,
                coverArt = coverBytes,
                coverMimeType = coverBytes?.let { AudioTagWriter.sniffImageMime(it, null) },
            )
        }

        private suspend fun resolveLyricsText(track: Track): String? {
            val repo = onlineLyrics?.get() ?: return null
            val cached = runCatching { repo.cached(track) }.getOrNull()
            val lyrics =
                cached ?: if (track.title.isNotBlank() && track.providerId != "local") {
                    withTimeoutOrNull(LYRICS_FETCH_TIMEOUT_MS) {
                        (repo.lyricsFor(track) as? OnlineLyricsResult.Found)?.lyrics
                    }
                } else {
                    null
                }
            return lyrics?.let { LrcFormatter.format(it, track.title, track.artist, track.album) }
        }

        @OptIn(coil.annotation.ExperimentalCoilApi::class)
        private suspend fun resolveCoverBytes(artworkUrl: String?): ByteArray? {
            val url = artworkUrl?.takeIf { it.isNotBlank() } ?: return null
            readLocalOrCachedCover(url)?.let { return it }
            if (!url.startsWith("http")) return null
            val client = okHttpClient ?: return null
            val fetchUrl = artworkUrlFor(url, ARTWORK_FULL_PX) ?: url
            val fetched =
                withTimeoutOrNull(COVER_FETCH_TIMEOUT_MS) {
                    runCatching {
                        client.newCall(Request.Builder().url(fetchUrl).build()).execute().use { resp ->
                            if (resp.isSuccessful) resp.body?.bytes()?.takeIf { it.isNotEmpty() } else null
                        }
                    }.getOrNull()
                }
            return fetched?.let(::normalizeCoverBytes)
        }

        @OptIn(coil.annotation.ExperimentalCoilApi::class)
        private fun readLocalOrCachedCover(url: String): ByteArray? {
            downloadCovers?.fileFor(url)?.takeIf { it.isFile && it.length() > 0L }?.let { file ->
                runCatching { file.readBytes() }.getOrNull()?.let { bytes ->
                    normalizeCoverBytes(bytes)?.let { return it }
                }
            }
            val diskCache = imageLoader?.get()?.diskCache ?: return null
            val keys = listOfNotNull(artworkUrlFor(url, ARTWORK_FULL_PX), artworkUrlFor(url, ARTWORK_THUMB_PX), url)
            for (candidateKey in keys.distinct()) {
                val cachedBytes =
                    runCatching {
                        diskCache.openSnapshot(candidateKey)?.use { snapshot ->
                            snapshot.data.toFile().takeIf { it.isFile && it.length() > 0L }?.readBytes()
                        }
                    }.getOrNull()
                if (cachedBytes != null) {
                    normalizeCoverBytes(cachedBytes)?.let { return it }
                }
            }
            return null
        }

        private fun normalizeCoverBytes(rawBytes: ByteArray): ByteArray? =
            DownloadCovers.transcodeToBaselineJpeg(rawBytes)
                ?: rawBytes.takeUnless { AudioTagWriter.isWebp(it) }

        private enum class CacheMoveOutcome { MOVED, FAILED, SKIPPED }

        private suspend fun copyCachedKeyToTemp(
            cache: androidx.media3.datasource.cache.SimpleCache,
            key: String,
            expectedLength: Long,
            tempFile: File,
        ): DownloadFormat? {
            val source = CacheDataSource(cache, null)
            val head = ByteArray(SNIFF_BYTES)
            return try {
                source.open(DataSpec.Builder().setUri(key).setKey(key).build())
                val (written, headSize) = streamCacheToFile(source, tempFile, head)
                if (written != expectedLength || written <= 0L) {
                    tempFile.delete()
                    null
                } else {
                    DownloadFormat.sniff(head, headSize)
                }
            } catch (_: Exception) {
                tempFile.delete()
                null
            } finally {
                runCatching { source.close() }
            }
        }

        private suspend fun streamCacheToFile(
            source: CacheDataSource,
            tempFile: File,
            head: ByteArray,
        ): Pair<Long, Int> {
            val buffer = ByteArray(BUFFER_SIZE)
            var headSize = 0
            var written = 0L
            tempFile.outputStream().use { out ->
                while (true) {
                    coroutineContext.ensureActive()
                    val read = source.read(buffer, 0, buffer.size)
                    if (read == C.RESULT_END_OF_INPUT) break
                    if (headSize < SNIFF_BYTES) {
                        val n = minOf(read, SNIFF_BYTES - headSize)
                        System.arraycopy(buffer, 0, head, headSize, n)
                        headSize += n
                    }
                    out.write(buffer, 0, read)
                    written += read
                }
            }
            return written to headSize
        }

        private fun copyFileToTree(
            sourceFile: File,
            parentDocUri: Uri,
            mimeType: String,
            displayName: String,
        ): Boolean {
            val resolver = context.contentResolver
            val expectedBytes = sourceFile.length()
            if (expectedBytes <= 0L) return false
            val createdUri =
                runCatching {
                    DocumentsContract.createDocument(resolver, parentDocUri, mimeType, displayName)
                }.getOrNull() ?: return false
            return try {
                val out =
                    resolver.openOutputStream(createdUri, "w")
                        ?: throw IOException("Cannot open output stream for $createdUri")
                val written = streamFileToOutput(sourceFile, out)
                if (written != expectedBytes) throw IOException("Byte count mismatch: $written != $expectedBytes")
                scanExportedDocument(parentDocUri, displayName, mimeType)
                true
            } catch (_: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
                false
            }
        }

        private fun scanExportedDocument(
            parentDocUri: Uri,
            displayName: String,
            mimeType: String,
        ) {
            runCatching {
                val docId = DocumentsContract.getDocumentId(parentDocUri)
                if (!docId.startsWith("primary:")) return
                val relDir = docId.removePrefix("primary:").trim('/')
                val baseDir = Environment.getExternalStorageDirectory() ?: return
                val exportedFile =
                    if (relDir.isEmpty()) {
                        File(baseDir, displayName)
                    } else {
                        File(File(baseDir, relDir), displayName)
                    }
                if (exportedFile.isFile) {
                    MediaScannerConnection.scanFile(
                        context,
                        arrayOf(exportedFile.absolutePath),
                        arrayOf(mimeType),
                        null,
                    )
                }
            }
        }

        private fun streamFileToOutput(
            sourceFile: File,
            output: java.io.OutputStream,
        ): Long =
            output.use { out ->
                FileInputStream(sourceFile).use { input ->
                    val written = input.copyTo(out, BUFFER_SIZE)
                    out.flush()
                    written
                }
            }

        private fun parentDocumentUri(treeUri: Uri): Uri {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        }

        private fun listChildNames(parentDocUri: Uri): Set<String> {
            val names = HashSet<String>()
            val childrenUri =
                DocumentsContract.buildChildDocumentsUriUsingTree(
                    parentDocUri,
                    DocumentsContract.getDocumentId(parentDocUri),
                )
            val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { names.add(it.lowercase()) }
                    }
                }
            }
            return names
        }

        private fun labelFor(treeUri: Uri): String =
            runCatching { DocumentsContract.getTreeDocumentId(treeUri).substringAfter(':').ifBlank { "/" } }
                .getOrDefault("selected folder")

        companion object {
            private const val BUFFER_SIZE = 64 * 1024
            private const val SNIFF_BYTES = 12
            private const val MAX_BASE_NAME = 120
            private const val LYRICS_FETCH_TIMEOUT_MS = 4_000L
            private const val COVER_FETCH_TIMEOUT_MS = 3_000L
            private val INVALID_FILENAME_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+")

            internal fun sanitizeBaseName(
                title: String,
                artist: String,
            ): String {
                val raw =
                    if (artist.isNotBlank() && !artist.equals("Unknown Artist", ignoreCase = true)) {
                        "${title.trim()} - ${artist.trim()}"
                    } else {
                        title.trim()
                    }
                val cleaned =
                    raw
                        .replace(INVALID_FILENAME_CHARS, "_")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .trim('.', ' ')
                        .take(MAX_BASE_NAME)
                        .trimEnd('.', ' ')
                return cleaned.ifBlank { "CLIBeats_Track" }
            }

            internal fun uniqueFileName(
                baseName: String,
                extension: String,
                existingNamesLowercase: Set<String>,
            ): String {
                val ext = extension.lowercase().trimStart('.')
                val primary = "$baseName.$ext"
                if (primary.lowercase() !in existingNamesLowercase) return primary
                var suffix = 2
                while (true) {
                    val candidate = "$baseName ($suffix).$ext"
                    if (candidate.lowercase() !in existingNamesLowercase) return candidate
                    suffix++
                }
            }

            internal fun resolveExportSpec(
                file: File,
                storedMimeType: String?,
                fallbackFormat: DownloadFormat? = null,
            ): ExportSpec {
                val resolved =
                    fallbackFormat
                        ?: storedMimeType?.takeIf { it.isNotBlank() }?.let { DownloadFormat.from(it, file.name) }
                        ?: sniffOrFromFile(file)
                val ext =
                    when (resolved.extension) {
                        // YouTube's Opus streams are WebM/Matroska containers. Audio-only Matroska is .mka:
                        // music players and Android's media scanner treat it as audio, unlike .webm (video)
                        // and .weba (not recognised by most players, which made exports look like "no audio").
                        "webm" -> "mka"
                        else -> resolved.extension
                    }
                val mime =
                    if (ext == "mka") "audio/x-matroska" else resolved.mimeType
                return ExportSpec(extension = ext, mimeType = mime)
            }

            private fun sniffOrFromFile(file: File): DownloadFormat {
                val sniffed =
                    runCatching {
                        FileInputStream(file).use { input ->
                            val head = ByteArray(SNIFF_BYTES)
                            val read = input.read(head)
                            if (read > 0) DownloadFormat.sniff(head, read) else null
                        }
                    }.getOrNull()
                return sniffed ?: DownloadFormat.from(null, file.name)
            }
        }
    }
