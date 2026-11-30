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
import android.webkit.MimeTypeMap
import coil.ImageLoader
import com.clibeats.data.lyrics.LrcFormatter
import com.clibeats.data.lyrics.online.OnlineLyricsRepository
import com.clibeats.data.lyrics.online.OnlineLyricsResult
import com.clibeats.domain.model.Lyrics
import com.clibeats.domain.model.Track
import com.clibeats.util.ARTWORK_FULL_PX
import com.clibeats.util.ARTWORK_THUMB_PX
import com.clibeats.util.DiagnosticLogger
import com.clibeats.util.artworkUrlFor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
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

data class ExportResult(
    val exportedCount: Int,
    val failedCount: Int,
    val folderLabel: String,
    val redownloadedCount: Int = 0,
)

/** Copies downloaded songs to a folder as tagged Ogg Opus files, with LRC sidecars for synced lyrics. */
@Singleton
class DownloadExporter
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val store: DownloadStore,
        private val onlineLyrics: dagger.Lazy<OnlineLyricsRepository>? = null,
        private val downloadCovers: DownloadCovers? = null,
        private val imageLoader: dagger.Lazy<ImageLoader>? = null,
        private val okHttpClient: OkHttpClient? = null,
    ) {
        suspend fun exportDownloads(
            treeUri: Uri,
            songIds: Set<String>?,
            onProgress: (String?) -> Unit,
            redownload: suspend (ExportableDownload) -> ExportableDownload?,
        ): ExportResult =
            withContext(Dispatchers.IO) {
                val items = store.exportableDownloads(songIds).filter { it.providerId != "local" }
                val sources = items.associateWith { OpusExport.sourceFormat(it.file) }
                val upgradeCount = sources.values.count { it == null }
                val parentDocUri = parentDocumentUri(treeUri)
                val existingNames = listChildNames(parentDocUri).toMutableSet()
                var exported = 0
                var redownloaded = 0
                var attempted = 0
                for ((original, format) in sources) {
                    coroutineContext.ensureActive()
                    val item =
                        if (format == null) {
                            attempted++
                            onProgress("Re-downloading $attempted of $upgradeCount in Opus…")
                            val replacement = redownload(original)
                            onProgress(null)
                            if (replacement == null) continue
                            redownloaded++
                            replacement
                        } else {
                            original
                        }
                    if (exportSong(item, parentDocUri, existingNames)) exported++
                }
                ExportResult(exported, items.size - exported, labelFor(treeUri), redownloaded)
            }

        @Suppress("ThrowsCount")
        private suspend fun exportSong(
            item: ExportableDownload,
            parentDocUri: Uri,
            existingNames: MutableSet<String>,
        ): Boolean {
            var temp: File? = null
            return try {
                val opus = OpusExport.toOgg(item.file.readBytes()) ?: throw IOException("Could not remux Opus")
                val (metadata, lrc) = buildExportMetadata(item.toTrack())
                val tagged =
                    AudioTagWriter.writeBytes(opus, "export.opus", metadata)
                        ?: throw IOException("Could not write OpusTags")
                temp = File.createTempFile("export_", ".opus", context.cacheDir)
                temp.writeBytes(tagged)
                coroutineContext.ensureActive()
                val baseName = sanitizeBaseName(metadata.title, metadata.artist)
                val targetName = uniqueFileName(baseName, existingNames, withLyrics = lrc != null)
                writeExport(temp, lrc, parentDocUri, targetName, existingNames)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DiagnosticLogger.logError("DownloadExporter", "EXPORT_FAILED", "${item.songId}: ${e.message}")
                false
            } finally {
                temp?.delete()
            }
        }

        private fun writeExport(
            file: File,
            lrc: String?,
            parentDocUri: Uri,
            targetName: String,
            existingNames: MutableSet<String>,
        ) {
            val audioUri = copyFileToTree(file, parentDocUri, targetName)
            val lrcName = targetName.substringBeforeLast('.') + ".lrc"
            if (lrc != null) {
                try {
                    val sidecar = File.createTempFile("export_", ".lrc", context.cacheDir)
                    try {
                        sidecar.writeText(lrc, Charsets.UTF_8)
                        copyFileToTree(sidecar, parentDocUri, lrcName)
                    } finally {
                        sidecar.delete()
                    }
                } catch (e: Exception) {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, audioUri) }
                    throw e
                }
                existingNames.add(lrcName.lowercase())
            }
            existingNames.add(targetName.lowercase())
            scanExportedDocument(parentDocUri, targetName, "audio/ogg")
        }

        private suspend fun buildExportMetadata(track: Track): Pair<AudioExportMetadata, String?> {
            val (title, artist) = cleanCredits(track.title, track.artist)
            val album = AudioExportMetadata.normalizeAlbum(track.album, title)
            val (lyrics, lrc) = formatExportLyrics(resolveLyrics(track))
            val coverBytes = resolveCoverBytes(track.artworkUrl)
            val metadata =
                AudioExportMetadata(
                    title = title,
                    artist = artist,
                    album = album,
                    albumArtist = AudioTagWriter.cleanValue(artist.substringBefore(',')),
                    lyrics = lrc ?: lyrics,
                    coverArt = coverBytes,
                    coverMimeType = coverBytes?.let { "image/jpeg" },
                    unsyncedLyrics = lyrics,
                )
            return metadata to lrc
        }

        private suspend fun resolveLyrics(track: Track): Lyrics? {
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
            return lyrics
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
            DownloadCovers.transcodeToBaselineJpeg(rawBytes, maxBytes = MAX_COVER_BYTES)

        @Suppress("ThrowsCount")
        private fun copyFileToTree(
            sourceFile: File,
            parentDocUri: Uri,
            displayName: String,
        ): Uri {
            val resolver = context.contentResolver
            val mimeType = exportMimeType(displayName, MimeTypeMap.getSingleton()::getMimeTypeFromExtension)
            val expectedBytes = sourceFile.length()
            var uri =
                DocumentsContract.createDocument(resolver, parentDocUri, mimeType, displayName)
                    ?: throw IOException("Cannot create $displayName")
            try {
                if (documentName(uri) != displayName) {
                    uri = DocumentsContract.renameDocument(resolver, uri, displayName)
                        ?: throw IOException("Cannot rename document to $displayName")
                    if (documentName(uri) != displayName) throw IOException("Provider changed the name $displayName")
                }
                val out = resolver.openOutputStream(uri, "w") ?: throw IOException("Cannot open $displayName")
                val written = streamFileToOutput(sourceFile, out)
                if (written != expectedBytes) throw IOException("Exported byte count mismatch for $displayName")
                return uri
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                throw e
            }
        }

        private fun documentName(uri: Uri): String? {
            val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            return context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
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
            private const val MAX_COVER_BYTES = 300_000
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
                existingNamesLowercase: Set<String>,
                withLyrics: Boolean,
            ): String {
                var candidate = baseName
                var suffix = 2
                while (
                    "$candidate.opus".lowercase() in existingNamesLowercase ||
                    (withLyrics && "$candidate.lrc".lowercase() in existingNamesLowercase)
                ) {
                    candidate = "$baseName ($suffix)"
                    suffix++
                }
                return "$candidate.opus"
            }

            internal fun exportMimeType(
                name: String,
                lookup: (String) -> String?,
            ): String =
                name.substringAfterLast('.', "").lowercase()
                    .takeUnless { it == "lrc" }?.let(lookup) ?: "application/octet-stream"

            private const val NOISE_LABELS =
                "official (?:music )?video|official audio|lyric video|" +
                    "lyrics|visualizer|audio"
            private val TITLE_NOISE =
                Regex(
                    """\s*(?:\((?:$NOISE_LABELS)\)|\[(?:$NOISE_LABELS)\])\s*$""",
                    RegexOption.IGNORE_CASE,
                )
            private val TOPIC_SUFFIX = Regex("""\s+-\s+Topic$""", RegexOption.IGNORE_CASE)
            private val ARTIST_SEPARATOR =
                Regex("""\s*[,;]\s*|\s+(?:&|×|feat\.?|ft\.?|featuring)\s+""", RegexOption.IGNORE_CASE)

            internal fun cleanCredits(
                title: String,
                artist: String,
            ): Pair<String, String> {
                var cleanTitle = title.trim()
                while (TITLE_NOISE.containsMatchIn(cleanTitle)) cleanTitle = cleanTitle.replace(TITLE_NOISE, "")
                val cleanArtist =
                    artist.split(ARTIST_SEPARATOR).map { it.trim().replace(TOPIC_SUFFIX, "").trim() }
                        .filter(String::isNotEmpty).joinToString(", ")
                return cleanTitle.trim().ifEmpty { title.trim() } to cleanArtist
            }

            internal fun formatExportLyrics(lyrics: Lyrics?): Pair<String?, String?> =
                when (lyrics) {
                    is Lyrics.Synced -> {
                        val plain = lyrics.lines.joinToString("\n") { it.text }.trim().takeIf(String::isNotEmpty)
                        val lrc =
                            plain?.let {
                                val lines = lyrics.lines.map { it.copy(words = emptyList()) }
                                LrcFormatter.format(lyrics.copy(lines = lines))
                            }
                        plain to lrc
                    }
                    is Lyrics.Plain -> lyrics.text.trim().takeIf(String::isNotEmpty) to null
                    null -> null to null
                }
        }
    }

internal fun ExportableDownload.toTrack(): Track =
    Track(
        id = songId,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        artworkUrl = artworkUrl,
        streamUrl = null,
        providerId = providerId,
    )
