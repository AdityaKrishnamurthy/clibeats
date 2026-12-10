@file:Suppress(
    "ForbiddenImport",
    "TooGenericExceptionCaught",
    "NestedBlockDepth",
    "SwallowedException",
    "LongMethod",
    "CyclomaticComplexMethod",
)

package com.clibeats.data.scan

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import com.clibeats.data.local.dao.PlaylistDao
import com.clibeats.data.local.dao.SongDao
import com.clibeats.data.local.entity.PlaylistEntity
import com.clibeats.data.local.entity.SongEntity
import com.clibeats.data.lyrics.LocalLyricsRepository
import com.clibeats.domain.provider.ProviderId
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ScanStatus {
    data object Idle : ScanStatus

    data class Scanning(val processed: Int, val total: Int) : ScanStatus

    data class Done(val trackCount: Int) : ScanStatus

    data class Failed(val message: String) : ScanStatus
}

/**
 * Scans a user-picked SAF folder (no storage permission needed) for audio files and stores
 * them as `local` songs. Titles/artists/albums come from the file's tags, not its name.
 */
@Suppress("LargeClass")
@Singleton
class LocalMusicScanner
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val songDao: SongDao,
        private val playlistDao: PlaylistDao,
        private val localLyrics: LocalLyricsRepository,
        /** Animated covers found next to songs; null in tests that don't need them. */
        private val animatedArtwork: AnimatedArtworkIndex? = null,
    ) {
        private val _status = MutableStateFlow<ScanStatus>(ScanStatus.Idle)
        val status: StateFlow<ScanStatus> = _status.asStateFlow()
        private val mutex = Mutex()
        private val artworkCache = LocalArtworkCache(context)

        private data class AudioDoc(
            val documentId: String,
            val name: String,
            val lastModified: Long,
            // Normalized path inside the picked tree, e.g. "rock/queen/song.flac".
            val relativePath: String,
        )

        private data class Listing(
            val audio: List<AudioDoc>,
            val playlists: List<AudioDoc>,
            /** GIF / WebP files that may be a song's animated cover. */
            val images: List<AudioDoc> = emptyList(),
        )

        /** A failed tree must never be treated as an empty tree: that would delete its songs. */
        private sealed interface ListResult {
            data class Ok(val listing: Listing) : ListResult

            data object Failed : ListResult
        }

        /**
         * Scans every chosen music folder in one pass and returns the number of local tracks.
         * One pass matters: "remove songs that are gone" must see all folders, or scanning one
         * folder would delete the others' songs.
         *
         * [force] (the Rescan button) re-reads every file's tags and cover, so edits show up even when
         * the tag editor didn't change the file's date. Otherwise unchanged files are skipped.
         */
        suspend fun scan(
            treeUris: List<Uri>,
            force: Boolean = false,
        ): Int =
            withContext(Dispatchers.IO) {
                mutex.withLock {
                    try {
                        _status.value = ScanStatus.Scanning(0, 0)
                        // A revoked/unreadable tree is a failure, not an empty folder: deleting its
                        // songs (and cascading to playlists) is exactly the data loss this guards.
                        val results =
                            treeUris.map { tree ->
                                tree to
                                    runCatching { listDocuments(tree) }.fold(
                                        onSuccess = { ListResult.Ok(it) },
                                        onFailure = { ListResult.Failed },
                                    )
                            }
                        val listings =
                            results.mapNotNull { (tree, result) ->
                                (result as? ListResult.Ok)?.let { tree to it.listing }
                            }
                        val anyTreeFailed = results.any { (_, result) -> result is ListResult.Failed }
                        val existing = songDao.getLocalSongs().associateBy { it.id }
                        // A successful empty listing means files were removed. A failed listing
                        // (unmounted SD card or revoked permission) cannot establish that.
                        if (treeUris.isNotEmpty() && listings.isEmpty()) {
                            _status.value =
                                ScanStatus.Failed(
                                    "Couldn't read any music folder. Your library was left unchanged.",
                                )
                            return@withLock existing.size
                        }
                        // Nested/overlapping folder picks list the same file twice; keep one.
                        val pairs =
                            listings
                                .flatMap { (tree, listing) -> listing.audio.map { tree to it } }
                                .distinctBy { it.second.documentId }
                        // Pass 1: publish discovered audio files immediately so the library updates at once.
                        val placeholders =
                            pairs.mapNotNull { (treeUri, doc) ->
                                val id = ProviderId.composite(LOCAL, doc.documentId)
                                if (existing[id] != null) return@mapNotNull null
                                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, doc.documentId)
                                fallbackEntity(doc, id, uri).copy(cachedAt = RETRY_NEXT_SCAN)
                            }
                        placeholders.chunked(DB_CHUNK).forEach { songDao.insertAllIfAbsent(it) }

                        // Pass 2: read tags & embedded artwork in parallel on a bounded IO dispatcher.
                        val done = AtomicInteger(0)

                        @OptIn(ExperimentalCoroutinesApi::class)
                        val metadataDispatcher = Dispatchers.IO.limitedParallelism(PARALLEL_READS)
                        val found: List<SongEntity> =
                            coroutineScope {
                                pairs.map { (treeUri, doc) ->
                                    async(metadataDispatcher) {
                                        currentCoroutineContext().ensureActive()
                                        val id = ProviderId.composite(LOCAL, doc.documentId)
                                        val previous = existing[id]
                                        val unchanged =
                                            !force &&
                                                previous?.cachedAt == doc.lastModified &&
                                                doc.lastModified != 0L &&
                                                artworkCache.hasUsableArtwork(previous.artworkUrl)
                                        val entity =
                                            if (previous != null && unchanged) {
                                                previous
                                            } else {
                                                readTags(treeUri, doc, id, previous)
                                            }
                                        val n = done.incrementAndGet()
                                        if (n % PROGRESS_EVERY == 0 || n == pairs.size) {
                                            _status.value = ScanStatus.Scanning(n, pairs.size)
                                        }
                                        entity
                                    }
                                }.awaitAll()
                            }
                        val changed = found.filter { it != existing[it.id] }
                        changed.chunked(DB_CHUNK).forEach { batch ->
                            songDao.upsertAll(batch)
                            batch.forEach { song ->
                                val oldArtwork = existing[song.id]?.artworkUrl
                                if (oldArtwork != song.artworkUrl) artworkCache.delete(oldArtwork)
                            }
                        }
                        if (!anyTreeFailed) {
                            val foundIds = found.mapTo(HashSet()) { it.id }
                            // Also drops stale rows for playlist files the old scanner stored as tracks.
                            val toDelete = existing.keys.filterNot { it in foundIds }
                            toDelete.chunked(DB_CHUNK).forEach { batch ->
                                songDao.deleteByIds(batch)
                                batch.forEach { id -> artworkCache.delete(existing[id]?.artworkUrl) }
                            }
                            // Every song now points at the new cover folder; drop the pre-2.3 copies.
                            runCatching { File(context.filesDir, ARTWORK_DIR).deleteRecursively() }
                            // Covers of edited or removed songs that were left behind.
                            runCatching { artworkCache.deleteUnused(found.map { it.artworkUrl }) }
                        }
                        // Covers saved full size by older versions shrink once (same files, same URLs).
                        runCatching { artworkCache.shrinkSaved() }
                        val keepPlaylistIds = HashSet<String>()
                        listings.forEach { (treeUri, listing) ->
                            val pathToId =
                                listing.audio.associate { doc ->
                                    doc.relativePath to ProviderId.composite(LOCAL, doc.documentId)
                                }
                            keepPlaylistIds += syncLocalPlaylists(treeUri, listing, pathToId)
                        }
                        if (!anyTreeFailed) {
                            playlistDao.getLocalFilePlaylistIds()
                                .filterNot { it in keepPlaylistIds }
                                .forEach { playlistDao.deleteById(it) }
                        }
                        val covers =
                            listings.map { (tree, listing) ->
                                CoverScan(tree, listing.audio.map(::scanned), listing.images.map(::scanned))
                            }
                        runCatching { animatedArtwork?.update(covers, complete = !anyTreeFailed) }
                        localLyrics.onScanCompleted()
                        _status.value = ScanStatus.Done(found.size)
                        found.size
                    } catch (e: Exception) {
                        _status.value = ScanStatus.Failed(e.message ?: "Scan failed")
                        throw e
                    }
                }
            }

        private fun scanned(doc: AudioDoc) = doc.relativePath to doc.documentId

        private fun listDocuments(treeUri: Uri): Listing {
            val result = mutableListOf<AudioDoc>()
            val playlists = mutableListOf<AudioDoc>()
            val images = mutableListOf<AudioDoc>()
            // (documentId, normalized directory path inside the tree)
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val pending = ArrayDeque<Pair<String, String>>().apply { add(rootId to "") }
            val projection =
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                )
            while (pending.isNotEmpty()) {
                val (parentId, parentPath) = pending.removeLast()
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
                val cursor =
                    context.contentResolver.query(childrenUri, projection, null, null, null)
                        ?: throw IOException("Could not list music folder")
                cursor.use { c ->
                    if (c.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) {
                        throw IOException("Folder is still loading")
                    }
                    var hasChildren = false
                    while (c.moveToNext()) {
                        hasChildren = true
                        val docId = c.getString(COL_ID) ?: continue
                        val name = c.getString(COL_NAME).orEmpty()
                        val mime = c.getString(COL_MIME).orEmpty()
                        val path = PlaylistFileParser.normalize(if (parentPath.isEmpty()) name else "$parentPath/$name")
                        val modified = if (c.isNull(COL_MODIFIED)) 0L else c.getLong(COL_MODIFIED)
                        when {
                            mime == DocumentsContract.Document.MIME_TYPE_DIR -> pending.add(docId to path)
                            // Checked before isAudio: M3U mime types start with "audio/".
                            PlaylistFileParser.isPlaylistFile(mime, name) ->
                                playlists += AudioDoc(docId, name, modified, path)
                            isAudio(mime, name) -> result += AudioDoc(docId, name, modified, path)
                            name.substringAfterLast('.', "").lowercase() in ANIMATED_COVER_EXTENSIONS ->
                                images += AudioDoc(docId, name, modified, path)
                        }
                    }
                    if (parentId == rootId && !hasChildren) verifyRootExists(treeUri, rootId)
                }
            }
            return Listing(result, playlists, images)
        }

        private fun verifyRootExists(
            treeUri: Uri,
            rootId: String,
        ) {
            val root = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            val columns = arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val exists =
                context.contentResolver.query(root, columns, null, null, null)?.use { cursor ->
                    cursor.moveToFirst() && cursor.getString(0) == DocumentsContract.Document.MIME_TYPE_DIR
                }
            if (exists != true) throw IOException("Music folder is unavailable")
        }

        /** Mirrors one folder's M3U/M3U8/PLS files as read-only `localpl:` playlists; returns their ids. */
        private suspend fun syncLocalPlaylists(
            treeUri: Uri,
            listing: Listing,
            pathToId: Map<String, String>,
        ): Set<String> {
            val nameToIds = pathToId.entries.groupBy({ it.key.substringAfterLast('/') }, { it.value })
            val keepIds = HashSet<String>()
            listing.playlists.forEach { doc ->
                val content =
                    runCatching {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, doc.documentId)
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    }.getOrNull() ?: return@forEach
                val dir = doc.relativePath.substringBeforeLast('/', "")
                val songIds =
                    PlaylistFileParser.parseEntries(doc.name, content)
                        .mapNotNull { PlaylistFileParser.resolve(it, dir, pathToId, nameToIds) }
                        .distinct()
                val id = LOCAL_PLAYLIST_PREFIX + doc.documentId
                val now = System.currentTimeMillis()
                playlistDao.replaceLocalPlaylist(
                    PlaylistEntity(
                        id = id,
                        name = doc.name.substringBeforeLast('.'),
                        description = doc.relativePath,
                        artworkUrl = null,
                        trackCount = songIds.size,
                        isOwned = false,
                        providerId = LOCAL,
                        createdAt = doc.lastModified.takeIf { it > 0 } ?: now,
                        updatedAt = now,
                    ),
                    songIds,
                )
                keepIds += id
            }
            return keepIds
        }

        /**
         * Reads [doc]'s tags and cover. If the file can't be read at all (e.g. the folder's permission
         * was just removed), the song keeps its [previous] details and is marked to be read again on the
         * next scan, instead of being saved as a bare filename with no cover.
         */
        private fun readTags(
            treeUri: Uri,
            doc: AudioDoc,
            id: String,
            previous: SongEntity?,
        ): SongEntity {
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, doc.documentId)
            val retriever = MediaMetadataRetriever()
            var title: String? = null
            var artist: String? = null
            var album: String? = null
            var durationMs = 0L
            var artworkPath: String? = null
            try {
                retriever.setDataSource(context, uri)
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                artist =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                durationMs =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                var picture = retriever.embeddedPicture
                val needFallback =
                    doc.name.substringAfterLast('.', "").lowercase() in WEBM_EXTENSIONS &&
                        (title.isNullOrBlank() || artist.isNullOrBlank() || album.isNullOrBlank() || picture == null)
                if (needFallback) {
                    val webm = readWebmFallbackTags(uri)
                    title = title?.takeIf { it.isNotBlank() } ?: webm?.title
                    artist = artist?.takeIf { it.isNotBlank() } ?: webm?.artist
                    album = album?.takeIf { it.isNotBlank() } ?: webm?.album
                    if (picture == null) picture = webm?.coverArt
                }
                artworkPath =
                    picture?.let { artworkCache.save(id, it) ?: throw IOException("Could not save local artwork") }
            } catch (e: Exception) {
                // Unreadable: keep what we had (or filename fallbacks), and retry on the next scan.
                return (previous ?: fallbackEntity(doc, id, uri)).copy(cachedAt = RETRY_NEXT_SCAN)
            } finally {
                runCatching { retriever.release() }
            }
            return SongEntity(
                id = id,
                title = title?.takeIf { it.isNotBlank() } ?: doc.name.substringBeforeLast('.'),
                artist = artist?.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST,
                album = album?.takeIf { it.isNotBlank() } ?: UNKNOWN_ALBUM,
                durationMs = durationMs,
                artworkUrl = artworkPath,
                streamUrl = uri.toString(),
                providerId = LOCAL,
                cachedAt = doc.lastModified,
            )
        }

        private fun readWebmFallbackTags(uri: Uri): com.clibeats.data.download.WebmTagData? =
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    java.io.FileInputStream(pfd.fileDescriptor).use { input ->
                        com.clibeats.data.download.WebmTagWriter.readTags(
                            com.clibeats.data.lyrics.ChannelSource(input.channel),
                        )
                    }
                }
            }.getOrNull()

        private fun fallbackEntity(
            doc: AudioDoc,
            id: String,
            uri: Uri,
        ) = SongEntity(
            id = id,
            title = doc.name.substringBeforeLast('.'),
            artist = UNKNOWN_ARTIST,
            album = UNKNOWN_ALBUM,
            durationMs = 0L,
            artworkUrl = null,
            streamUrl = uri.toString(),
            providerId = LOCAL,
            cachedAt = doc.lastModified,
        )

        companion object {
            const val LOCAL = "local"
            const val LOCAL_PLAYLIST_PREFIX = "localpl:"
            private const val UNKNOWN_ARTIST = "Unknown Artist"
            private const val UNKNOWN_ALBUM = "Unknown Album"
            private const val PROGRESS_EVERY = 10

            /** Files read at the same time. More barely helps: storage, not CPU, is the limit. */
            private const val PARALLEL_READS = 4

            /** cached_at for a file whose tags couldn't be read: never matches a real date, so it's retried. */
            private const val RETRY_NEXT_SCAN = 0L
            private const val COL_ID = 0
            private const val COL_NAME = 1
            private const val COL_MIME = 2
            private const val COL_MODIFIED = 3
            private const val DB_CHUNK = 500
            private val AUDIO_EXTENSIONS =
                setOf("flac", "mp3", "wav", "m4a", "aac", "ogg", "oga", "opus", "alac", "weba", "mka")
            private val WEBM_EXTENSIONS = setOf("weba", "webm", "mka")

            /** ExoPlayer has no AIFF reader: listing these would only add songs that fail to play. */
            private val UNPLAYABLE_EXTENSIONS = setOf("aiff", "aif", "aifc")

            fun isAudio(
                mime: String,
                name: String,
            ): Boolean {
                val extension = name.substringAfterLast('.', "").lowercase()
                val unplayable = extension == "lrc" || extension in UNPLAYABLE_EXTENSIONS || mime.contains("aiff")
                return !unplayable && (mime.startsWith("audio/") || extension in AUDIO_EXTENSIONS)
            }
        }
    }
